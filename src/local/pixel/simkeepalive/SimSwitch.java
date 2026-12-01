package local.pixel.simkeepalive;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.telephony.TelephonyManager;

/** Shizuku instantiates this binder in its shell process. */
public final class SimSwitch extends Binder {
    private static final int SELECT = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final String DESCRIPTOR = "local.pixel.simkeepalive.SimSwitch";

    @Override
    protected synchronized boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (code != SELECT) {
            return super.onTransact(code, data, reply, flags);
        }
        data.enforceInterface(DESCRIPTOR);
        int original = data.readInt();
        int target = data.readInt();
        try {
            if (original < 0 || target < 0) {
                throw new IllegalArgumentException("无效的 SIM 组合");
            }
            if (defaultSim() != original) {
                throw new IllegalStateException("当前数据卡已变化，请重试");
            }
            selectDataSim(target);
            reply.writeNoException();
            reply.writeString(null);
        } catch (Exception exception) {
            Throwable cause = exception.getCause();
            reply.writeNoException();
            reply.writeString((cause == null ? exception : cause).toString());
        }
        return true;
    }

    private static Object callService(String service, String interfaceName, String method,
                                      Class<?>[] parameters, Object... arguments) throws Exception {
        Class<?> services = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) services.getMethod("getService", String.class)
                .invoke(null, service);
        Class<?> stub = Class.forName(interfaceName + "$Stub");
        Object api = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        return Class.forName(interfaceName).getMethod(method, parameters).invoke(api, arguments);
    }

    private static int defaultSim() throws Exception {
        return (int) callService("isub", "com.android.internal.telephony.ISub",
                "getDefaultDataSubId", new Class<?>[0]);
    }

    private static void selectDataSim(int id) throws Exception {
        if (defaultSim() != id) {
            callService("isub", "com.android.internal.telephony.ISub", "setDefaultDataSubId",
                    new Class<?>[]{int.class}, id);
        }
        // Android Settings performs both operations when the user selects a data SIM.
        callService("phone", "com.android.internal.telephony.ITelephony", "setDataEnabledForReason",
                new Class<?>[]{int.class, int.class, boolean.class, String.class},
                id, TelephonyManager.DATA_ENABLED_REASON_USER, true, "com.android.shell");
    }

    static void select(IBinder binder, int original, int target) throws Exception {
        if (binder == null) throw new IllegalStateException("Shizuku 切卡服务未连接");
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(original);
            data.writeInt(target);
            if (!binder.transact(SELECT, data, reply, 0)) {
                throw new IllegalStateException("Shizuku 切卡服务未响应");
            }
            reply.readException();
            String error = reply.readString();
            if (error != null) throw new IllegalStateException(error);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
