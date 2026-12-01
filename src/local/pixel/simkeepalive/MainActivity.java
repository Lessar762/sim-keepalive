package local.pixel.simkeepalive;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int PHONE = 1;
    private static final int VPN = 2;
    private static final int SHIZUKU = 3;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<SubscriptionInfo> sims = new ArrayList<>();
    private final Shizuku.UserServiceArgs serviceArgs = new Shizuku.UserServiceArgs(
            new ComponentName("local.pixel.simkeepalive", SimSwitch.class.getName()))
            .processNameSuffix("sim_switch").version(6).daemon(false);
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            KeepaliveService.switcher = binder;
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            KeepaliveService.switcher = null;
        }
    };
    private final Shizuku.OnBinderReceivedListener received = this::connectSwitcher;
    private final Shizuku.OnBinderDeadListener dead = () -> {
        requestedBinding = false;
        KeepaliveService.switcher = null;
    };
    private final Shizuku.OnRequestPermissionResultListener permission = (code, result) -> {
        if (code == SHIZUKU && result == PackageManager.PERMISSION_GRANTED) connectSwitcher();
    };
    private boolean requestedBinding;
    private Spinner picker;
    private Spinner endpointPicker;
    private Button authorize;
    private Button block;
    private Button switchData;
    private Button start;
    private Button restore;
    private TextView status;
    private int displayedDataId = -1;
    private boolean pendingBlock;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            boolean busy = KeepaliveService.busy;
            if (!busy && displayedDataId != SubscriptionManager.getDefaultDataSubscriptionId()) {
                loadSims();
            }
            boolean restoring = getSharedPreferences("session", MODE_PRIVATE).contains("original");
            boolean connected = KeepaliveService.switcher != null
                    && KeepaliveService.switcher.pingBinder();
            boolean manualBlock = KeepaliveService.manualBlock;
            authorize.setEnabled(!busy);
            start.setEnabled(!busy && !restoring && connected && sims.size() > 1);
            block.setEnabled(!pendingBlock);
            block.setText(manualBlock ? "关闭流量拦截" : "开启流量拦截");
            switchData.setEnabled(!busy && !restoring && connected && sims.size() == 2);
            picker.setEnabled(!busy && !restoring);
            endpointPicker.setEnabled(!busy && !restoring);
            restore.setVisibility(restoring && !busy ? View.VISIBLE : View.GONE);
            int original = getSharedPreferences("session", MODE_PRIVATE).getInt("original", -1);
            restore.setEnabled(connected || (original >= 0
                    && SubscriptionManager.getDefaultDataSubscriptionId() == original));
            authorize.setVisibility(connected ? View.GONE : View.VISIBLE);
            String message = KeepaliveService.status;
            status.setText(manualBlock && !message.startsWith("流量拦截已开启")
                    ? "流量拦截已开启\n" + message : message);
            handler.postDelayed(this, 350);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            pendingBlock = state.getBoolean("pendingBlock");
        }
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (22 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(content);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("SIM 保号");
        title.setTextSize(28);
        content.addView(title);
        TextView instructions = new TextView(this);
        instructions.setText("流量拦截可随时开启或关闭。");
        content.addView(instructions);
        authorize = button(content, "连接 Shizuku", this::authorize);
        block = button(content, "开启流量拦截", this::toggleBlock);
        switchData = button(content, "切换数据卡", () -> sendAction(KeepaliveService.SWITCH_DATA));
        button(content, "打开 SIM 设置", () ->
                startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)));
        picker = new Spinner(this);
        content.addView(picker);
        endpointPicker = new Spinner(this);
        ArrayAdapter<ProbeEndpoint> endpoints = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, ProbeEndpoint.values());
        endpoints.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        endpointPicker.setAdapter(endpoints);
        ProbeEndpoint lastEndpoint = ProbeEndpoint.fromName(
                getPreferences(MODE_PRIVATE).getString("endpoint", null));
        endpointPicker.setSelection(lastEndpoint.ordinal());
        content.addView(endpointPicker);
        start = button(content, "开始保号", this::prepareSession);
        restore = button(content, "重试恢复原数据卡", () -> launch(-1, true, null));
        status = new TextView(this);
        status.setTextSize(16);
        content.addView(status);
        Shizuku.addRequestPermissionResultListener(permission);
        Shizuku.addBinderDeadListener(dead);
        Shizuku.addBinderReceivedListenerSticky(received);
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, PHONE);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        loadSims();
        handler.post(refresh);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    @Override protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permission);
        Shizuku.removeBinderReceivedListener(received);
        Shizuku.removeBinderDeadListener(dead);
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("pendingBlock", pendingBlock);
        super.onSaveInstanceState(state);
    }

    private Button button(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        parent.addView(button);
        return button;
    }

    private void loadSims() {
        displayedDataId = SubscriptionManager.getDefaultDataSubscriptionId();
        int previous = picker.getSelectedItemPosition();
        int previousId = previous >= 0 && previous < sims.size()
                ? sims.get(previous).getSubscriptionId() : -1;
        sims.clear();
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            List<SubscriptionInfo> active =
                    getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoList();
            if (active != null) sims.addAll(active);
        }
        List<String> labels = new ArrayList<>();
        int selected = -1;
        for (int index = 0; index < sims.size(); index++) {
            SubscriptionInfo sim = sims.get(index);
            boolean primary = sim.getSubscriptionId() == displayedDataId;
            labels.add("SIM " + (sim.getSimSlotIndex() + 1) + " · " + sim.getDisplayName()
                    + (primary ? "（当前数据卡）" : ""));
            if (sim.getSubscriptionId() == previousId || (selected < 0 && !primary)) selected = index;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        picker.setAdapter(adapter);
        if (selected >= 0) picker.setSelection(selected);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == PHONE) loadSims();
    }

    private void authorize() {
        try {
            if (!Shizuku.pingBinder()) {
                KeepaliveService.status = "尚未收到 Shizuku 连接。请重新打开本应用后再试。";
            } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(SHIZUKU);
            } else {
                if (KeepaliveService.switcher == null || !KeepaliveService.switcher.pingBinder()) {
                    requestedBinding = false;
                }
                connectSwitcher();
            }
        } catch (RuntimeException error) {
            KeepaliveService.status = "连接失败：" + error.getMessage();
        }
    }

    private void connectSwitcher() {
        if (requestedBinding || (KeepaliveService.switcher != null
                && KeepaliveService.switcher.pingBinder())) return;
        try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                Shizuku.bindUserService(serviceArgs, connection);
                requestedBinding = true;
            }
        } catch (RuntimeException error) {
            KeepaliveService.status = "Shizuku 服务连接失败：" + error.getMessage();
        }
    }

    private void prepareSession() {
        if (KeepaliveService.busy) return;
        int choice = picker.getSelectedItemPosition();
        if (choice < 0 || choice >= sims.size()) return;
        int target = sims.get(choice).getSubscriptionId();
        ProbeEndpoint endpoint = (ProbeEndpoint) endpointPicker.getSelectedItem();
        getPreferences(MODE_PRIVATE).edit().putString("endpoint", endpoint.name()).apply();
        launch(target, false, endpoint.name());
    }

    private void toggleBlock() {
        if (pendingBlock) return;
        if (KeepaliveService.manualBlock) {
            sendAction(KeepaliveService.BLOCK_OFF);
            return;
        }
        if (hasOtherVpn()) return;
        Intent consent = VpnService.prepare(this);
        if (consent == null) {
            sendAction(KeepaliveService.BLOCK_ON);
        } else {
            pendingBlock = true;
            startActivityForResult(consent, VPN);
        }
    }

    private boolean hasOtherVpn() {
        ConnectivityManager connectivity = getSystemService(ConnectivityManager.class);
        Network network = connectivity.getActiveNetwork();
        NetworkCapabilities capabilities =
                network == null ? null : connectivity.getNetworkCapabilities(network);
        if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            KeepaliveService.status = "请先断开其他 VPN";
            return true;
        }
        return false;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == VPN) {
            pendingBlock = false;
            if (result == RESULT_OK) sendAction(KeepaliveService.BLOCK_ON);
        }
    }

    private void sendAction(String action) {
        startForegroundService(new Intent(this, KeepaliveService.class).setAction(action));
    }

    private void launch(int target, boolean restoreOnly, String endpoint) {
        startForegroundService(new Intent(this, KeepaliveService.class)
                .putExtra("target", target).putExtra("restore", restoreOnly)
                .putExtra("endpoint", endpoint));
    }
}
