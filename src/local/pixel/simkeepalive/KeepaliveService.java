package local.pixel.simkeepalive;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.InetAddresses;
import android.net.IpPrefix;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.TelephonyNetworkSpecifier;
import android.net.VpnService;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

public final class KeepaliveService extends VpnService {
    private static final String CHANNEL = "sim-session";
    static final String BLOCK_ON = "block_on";
    static final String BLOCK_OFF = "block_off";
    static final String SWITCH_DATA = "switch_data";
    static volatile String status = "等待开始";
    static volatile boolean busy;
    static volatile boolean manualBlock;
    static volatile IBinder switcher;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ParcelFileDescriptor tunnel;
    private volatile Socket probeSocket;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        boolean toggle = BLOCK_ON.equals(action) || BLOCK_OFF.equals(action);
        if (!toggle && busy) return START_NOT_STICKY;
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL, "保号任务", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("SIM 保号").setContentText("正在处理网络，点此查看进度")
                .setContentIntent(open).setOngoing(true).build());
        if (toggle) {
            setManualBlock(BLOCK_ON.equals(action));
            return START_NOT_STICKY;
        }
        busy = true;
        status = "正在准备";
        if (SWITCH_DATA.equals(action)) {
            new Thread(this::switchDataCard, "sim-switch").start();
        } else {
            new Thread(() -> runSession(intent), "sim-keepalive").start();
        }
        return START_NOT_STICKY;
    }

    private void setManualBlock(boolean enable) {
        try {
            if (enable) {
                if (tunnel == null) establishTunnel();
                manualBlock = true;
            } else {
                closeTunnel();
            }
            if (!busy) status = enable ? "流量拦截已开启" : "流量拦截已关闭";
        } catch (Exception error) {
            status = error.getMessage();
        } finally {
            stopIfIdle();
        }
    }

    private void switchDataCard() {
        try {
            if (getSharedPreferences("session", MODE_PRIVATE).contains("original")) {
                throw new IOException("请先恢复原数据卡");
            }
            int current = SubscriptionManager.getDefaultDataSubscriptionId();
            List<SubscriptionInfo> sims =
                    getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoList();
            if (sims == null || sims.size() != 2) throw new IOException("需要两张已启用的 SIM");
            SubscriptionInfo first = sims.get(0);
            SubscriptionInfo second = sims.get(1);
            SubscriptionInfo next;
            if (current == first.getSubscriptionId()) {
                next = second;
            } else if (current == second.getSubscriptionId()) {
                next = first;
            } else {
                throw new IOException("找不到当前数据卡");
            }
            int destination = next.getSubscriptionId();
            status = "切换数据卡…";
            SimSwitch.select(switcher, current, destination);
            awaitMobileData(destination);
            status = "当前数据卡：" + next.getDisplayName();
        } catch (Exception error) {
            status = "切卡未确认。\n" + error.getMessage();
        } finally {
            finishCommand();
        }
    }

    private void runSession(Intent intent) {
        SharedPreferences state = getSharedPreferences("session", MODE_PRIVATE);
        if (intent.getBooleanExtra("restore", false)) {
            restoreLegacySession(state);
            return;
        }
        try {
            if (state.contains("original")) throw new IOException("请先恢复上次的数据卡");
            int target = intent.getIntExtra("target", -1);
            int current = SubscriptionManager.getDefaultDataSubscriptionId();
            if (current < 0) throw new IOException("系统没有选定数据卡");
            SubscriptionManager subscriptions = getSystemService(SubscriptionManager.class);
            if (target < 0 || subscriptions.getActiveSubscriptionInfo(target) == null) {
                throw new IOException("所选保号卡已停用，请重新选择");
            }
            ConnectivityManager connectivity = getSystemService(ConnectivityManager.class);
            status = "切换数据卡…";
            SimSwitch.select(switcher, current, target);
            awaitMobileData(target);
            status = "发送请求…";
            sendProbe(connectivity, target, ProbeEndpoint.fromName(intent.getStringExtra("endpoint")));
            status = "请求完成，请查扣费记录。";
        } catch (Exception error) {
            status = "请求未完成。\n" + error.getMessage();
        } finally {
            finishCommand();
        }
    }

    private void restoreLegacySession(SharedPreferences state) {
        try {
            int original = state.getInt("original", -1);
            int target = state.getInt("target", -1);
            int current = SubscriptionManager.getDefaultDataSubscriptionId();
            if (original < 0) {
                status = "没有待恢复的数据卡";
                return;
            }
            if (target >= 0 && current == target && target != original) {
                SimSwitch.select(switcher, target, original);
            }
            awaitDataSim(original);
            if (!state.edit().remove("original").remove("target").commit()) {
                throw new IOException("无法清除恢复记录");
            }
            status = "原数据卡已恢复";
        } catch (Exception error) {
            status = "恢复未确认，请在系统设置切回原卡后重试。";
        } finally {
            finishCommand();
        }
    }

    private void finishCommand() {
        main.post(() -> {
            busy = false;
            stopIfIdle();
        });
    }

    private void stopIfIdle() {
        if (!busy && tunnel == null) {
            stopForeground(true);
            stopSelf();
        }
    }

    private void establishTunnel() throws Exception {
        ConnectivityManager connectivity = getSystemService(ConnectivityManager.class);
        Network active = connectivity.getActiveNetwork();
        NetworkCapabilities capabilities = active == null ? null : connectivity.getNetworkCapabilities(active);
        if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            throw new IOException("请先断开其他 VPN");
        }
        tunnel = new Builder().setSession("SIM 保号临时拦截")
                .addAddress("192.0.2.1", 32).addRoute("0.0.0.0", 0)
                .addAddress("2001:db8::1", 128).addRoute("::", 0)
                .addDnsServer("192.0.2.2").addDnsServer("2001:db8::2")
                .addDisallowedApplication(getPackageName()).establish();
        if (tunnel == null) throw new IOException("未能启动本地 VPN");
        // This tunnel has no forwarding path. The app alone is excluded.
    }

    private static void awaitDataSim(int id) throws IOException {
        long deadline = SystemClock.elapsedRealtime() + 15_000;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isDataSim(id)) return;
            SystemClock.sleep(150);
        }
        throw new IOException("等候系统确认数据卡超时");
    }

    private void awaitMobileData(int id) throws IOException {
        TelephonyManager phone =
                getSystemService(TelephonyManager.class).createForSubscriptionId(id);
        long deadline = SystemClock.elapsedRealtime() + 15_000;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isDataSim(id) && phone.isDataEnabled()) return;
            SystemClock.sleep(150);
        }
        if (isDataSim(id)) throw new IOException("已切卡，但系统未开启该卡的移动数据");
        throw new IOException("等候系统确认数据卡超时");
    }

    private static boolean isDataSim(int id) {
        return SubscriptionManager.getDefaultDataSubscriptionId() == id
                && SubscriptionManager.getActiveDataSubscriptionId() == id;
    }

    private static InetAddress probeAddress(ProbeEndpoint endpoint, LinkProperties links)
            throws IOException {
        InetAddress ipv4 = InetAddresses.parseNumericAddress(endpoint.ipv4);
        if (links == null) return ipv4;
        boolean ipv6 = false;
        for (android.net.RouteInfo route : links.getRoutes()) {
            if (!route.isDefaultRoute()) continue;
            InetAddress destination = route.getDestination().getAddress();
            if (destination instanceof Inet4Address) return ipv4;
            if (destination instanceof Inet6Address) ipv6 = true;
        }
        if (!ipv6) return ipv4;
        if (endpoint.ipv6 != null) return InetAddresses.parseNumericAddress(endpoint.ipv6);
        IpPrefix nat64 = links.getNat64Prefix();
        if (nat64 != null && nat64.getPrefixLength() == 96) {
            // Connect via NAT64, while TLS still checks the endpoint's IPv4 certificate.
            byte[] translated = nat64.getAddress().getAddress();
            System.arraycopy(ipv4.getAddress(), 0, translated, 12, 4);
            return InetAddress.getByAddress(translated);
        }
        throw new IOException("当前仅有 IPv6，请改选国外 IP 或域名模式");
    }

    private void sendProbe(ConnectivityManager connectivity, int target, ProbeEndpoint endpoint)
            throws Exception {
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(new TelephonyNetworkSpecifier.Builder()
                        .setSubscriptionId(target).build()).build();
        CountDownLatch ready = new CountDownLatch(1);
        AtomicReference<Network> selected = new AtomicReference<>();
        ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                selected.set(network);
                ready.countDown();
            }
            @Override public void onUnavailable() { ready.countDown(); }
            @Override public void onLost(Network network) {
                selected.updateAndGet(current -> network.equals(current) ? null : current);
            }
        };
        connectivity.requestNetwork(request, callback, 10_000);
        try {
            ready.await(11, TimeUnit.SECONDS);
            Network network = selected.get();
            if (network == null) throw new IOException("目标卡未连上蜂窝数据网络，请检查数据漫游");
            checkRoute(target, network, selected);
            InetAddress address;
            String host;
            if (endpoint.domain != null) {
                try {
                    address = network.getAllByName(endpoint.domain)[0];
                } catch (UnknownHostException error) {
                    throw new IOException("域名解析失败，请改用 IP 模式");
                }
                host = endpoint.domain;
            } else {
                address = probeAddress(endpoint, connectivity.getLinkProperties(network));
                host = endpoint.ipv6 != null && address instanceof Inet6Address
                        ? endpoint.ipv6 : endpoint.ipv4;
            }
            checkRoute(target, network, selected);
            try (Socket raw = network.getSocketFactory().createSocket()) {
                probeSocket = raw;
                checkRoute(target, network, selected);
                raw.connect(new InetSocketAddress(address, 443), 5_000);
                raw.setSoTimeout(5_000);
                SSLSocketFactory tls = (SSLSocketFactory) SSLSocketFactory.getDefault();
                try (SSLSocket socket = (SSLSocket) tls.createSocket(raw, host, 443, true)) {
                    SSLParameters parameters = socket.getSSLParameters();
                    parameters.setEndpointIdentificationAlgorithm("HTTPS");
                    socket.setSSLParameters(parameters);
                    socket.startHandshake();
                    checkRoute(target, network, selected);
                    String hostHeader = host.contains(":") ? "[" + host + "]" : host;
                    String http = "GET " + endpoint.path + " HTTP/1.1\r\nHost: " + hostHeader
                            + "\r\nAccept: " + (endpoint == ProbeEndpoint.CN_IP
                                    ? "application/dns-message" : "*/*")
                            + "\r\nConnection: close\r\n\r\n";
                    socket.getOutputStream().write(http.getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().flush();
                    StringBuilder line = new StringBuilder();
                    for (int i = 0; i < 128; i++) {
                        int value = socket.getInputStream().read();
                        if (value < 0 || value == '\n') break;
                        line.append((char) value);
                    }
                    if (!line.toString().matches("HTTP/1\\.[01] " + endpoint.expectedStatus
                            + "(?:[ \\r].*)?\\r?")) {
                        throw new IOException("测试地址未返回 HTTP " + endpoint.expectedStatus);
                    }
                }
            } finally {
                probeSocket = null;
            }
        } finally {
            connectivity.unregisterNetworkCallback(callback);
        }
    }

    private void checkRoute(int id, Network network, AtomicReference<Network> selected)
            throws IOException {
        if (!network.equals(selected.get())
                || SubscriptionManager.getDefaultDataSubscriptionId() != id
                || SubscriptionManager.getActiveDataSubscriptionId() != id) {
            throw new IOException("数据卡或蜂窝网络有变化，请求已中止");
        }
    }

    private void closeTunnel() {
        ParcelFileDescriptor current = tunnel;
        tunnel = null;
        manualBlock = false;
        if (current == null) return;
        try { current.close(); } catch (IOException ignored) {}
    }

    @Override public void onDestroy() {
        closeTunnel();
        Socket raw = probeSocket;
        if (raw != null) {
            try { raw.close(); } catch (IOException ignored) {}
        }
        super.onDestroy();
    }

    @Override public void onRevoke() {
        main.post(() -> {
            if (manualBlock && !busy) status = "系统已断开流量拦截";
            closeTunnel();
            stopIfIdle();
        });
    }
}
