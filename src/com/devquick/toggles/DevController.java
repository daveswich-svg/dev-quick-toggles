package com.devquick.toggles;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.provider.Settings;

import org.json.JSONObject;
import org.lsposed.hiddenapibypass.HiddenApiBypass;
import org.lsposed.hiddenapibypass.LSPass;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

public class DevController {

    public static class ShellResult {
        public final int exitCode;
        public final String output;
        public final String error;

        public ShellResult(int exitCode, String output, String error) {
            this.exitCode = exitCode;
            this.output = output;
            this.error = error;
        }

        public boolean isSuccess() {
            return exitCode == 0;
        }
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    static {
        try {
            LSPass.addHiddenApiExemptions("L");
        } catch (Throwable ignored) {
        }
        try {
            HiddenApiBypass.addHiddenApiExemptions("L");
        } catch (Throwable ignored) {
        }
    }

    public DevController(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isShizukuAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean isShizukuGranted() {
        try {
            return isShizukuAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean hasWriteSecureSettings() {
        return context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == PackageManager.PERMISSION_GRANTED;
    }

    public boolean hasWriteSettings() {
        return Settings.System.canWrite(context);
    }

    public boolean grantSelfWriteSecureViaShizuku() {
        String pkg = context.getPackageName();
        ShellResult res = runShizukuShell("pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS; "
                + "appops set " + pkg + " WRITE_SETTINGS allow; "
                + "pm grant " + pkg + " android.permission.BLUETOOTH_CONNECT; "
                + "appops set " + pkg + " BLUETOOTH_CONNECT allow");
        return hasWriteSecureSettings();
    }

    public void ensureShizukuAppPermissions() {
        if (!isShizukuGranted()) return;
        String pkg = context.getPackageName();
        StringBuilder cmd = new StringBuilder();
        if (!hasWriteSecureSettings()) {
            cmd.append("pm grant ").append(pkg).append(" android.permission.WRITE_SECURE_SETTINGS; ");
        }
        if (!hasWriteSettings()) {
            cmd.append("appops set ").append(pkg).append(" WRITE_SETTINGS allow; ");
        }
        if (Build.VERSION.SDK_INT >= 31
                && context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            cmd.append("pm grant ").append(pkg).append(" android.permission.BLUETOOTH_CONNECT; ");
            cmd.append("appops set ").append(pkg).append(" BLUETOOTH_CONNECT allow; ");
        }
        if (cmd.length() > 0) {
            runShizukuShell(cmd.toString());
        }
    }

    public ShellResult runShizukuShell(String command) {
        if (!isShizukuGranted()) {
            return new ShellResult(-1, "", "Shizuku 未运行或未授权");
        }
        IRemoteProcess process = null;
        try {
            IBinder binder = Shizuku.getBinder();
            if (binder == null) {
                return new ShellResult(-1, "", "Shizuku Binder 不可用");
            }
            IShizukuService service = IShizukuService.Stub.asInterface(binder);
            process = service.newProcess(new String[]{"sh", "-c", command}, null, null);
            String out = readStream(process.getInputStream());
            String err = readStream(process.getErrorStream());
            int code = process.waitFor();
            return new ShellResult(code, out.trim(), err.trim());
        } catch (Throwable t) {
            return new ShellResult(-1, "", t.getMessage() != null ? t.getMessage() : t.toString());
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readStream(ParcelFileDescriptor pfd) {
        if (pfd == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new ParcelFileDescriptor.AutoCloseInputStream(pfd), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    public String getSetting(String namespace, String key, String defValue) {
        ContentResolver cr = context.getContentResolver();
        try {
            String val = null;
            if ("global".equals(namespace)) {
                val = Settings.Global.getString(cr, key);
            } else if ("secure".equals(namespace)) {
                val = Settings.Secure.getString(cr, key);
            } else if ("system".equals(namespace)) {
                val = Settings.System.getString(cr, key);
            }
            return val != null ? val : defValue;
        } catch (Throwable t) {
            return defValue;
        }
    }

    public boolean getSettingBool(String namespace, String key) {
        String val = getSetting(namespace, key, "0");
        return "1".equals(val) || "true".equalsIgnoreCase(val);
    }

    public String putSetting(String namespace, String key, String value) {
        ContentResolver cr = context.getContentResolver();
        boolean wroteDirectly = false;
        try {
            if ("global".equals(namespace) && hasWriteSecureSettings()) {
                wroteDirectly = Settings.Global.putString(cr, key, value);
            } else if ("secure".equals(namespace) && hasWriteSecureSettings()) {
                wroteDirectly = Settings.Secure.putString(cr, key, value);
            } else if ("system".equals(namespace) && Settings.System.canWrite(context)) {
                wroteDirectly = Settings.System.putString(cr, key, value);
            }
        } catch (SecurityException ignored) {
            wroteDirectly = false;
        } catch (Throwable t) {
            wroteDirectly = false;
        }

        if (wroteDirectly) {
            return null;
        }

        if (isShizukuGranted()) {
            ShellResult res = runShizukuShell("settings put " + namespace + " " + key + " " + value);
            if (res.isSuccess()) {
                return null;
            }
            if ("system".equals(namespace)) {
                ShellResult ci = runShizukuShell(
                        "content insert --uri content://settings/system --bind name:s:" + key + " --bind value:s:" + value);
                if (ci.isSuccess()) {
                    return null;
                }
            }
            String err = !res.error.isEmpty() ? res.error : res.output;
            return err.isEmpty() ? "settings put 失败 (code=" + res.exitCode + ")" : err;
        }

        if ("system".equals(namespace)) {
            return "修改系统设置需要 Shizuku 授权或在系统里授予「修改系统设置」权限";
        }
        return "缺少 WRITE_SECURE_SETTINGS 权限且 Shizuku 未授权";
    }

    public String getProp(String key) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"getprop", key});
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line = br.readLine();
                return line != null ? line.trim() : "";
            }
        } catch (Throwable t) {
            return "";
        } finally {
            if (p != null) p.destroy();
        }
    }

    public String setPropAndPoke(String key, String value) {
        if (!isShizukuGranted()) {
            return "修改系统属性需要 Shizuku 授权";
        }
        // SYSPROPS_TRANSACTION = ('_'<<24)|('S'<<16)|('P'<<8)|'R' = 1599295570
        String cmd = "setprop " + key + " " + value + " && service call activity 1599295570 >/dev/null 2>&1";
        ShellResult res = runShizukuShell(cmd);
        if (res.isSuccess()) {
            return null;
        }
        String msg = !res.error.isEmpty() ? res.error : res.output;
        return msg.isEmpty() ? "setprop " + key + " 失败 (code=" + res.exitCode + ")" : msg;
    }

    public String restartBluetooth() {
        if (!isShizukuGranted()) {
            return "重启蓝牙需要 Shizuku 授权";
        }
        ShellResult res = runShizukuShell("svc bluetooth disable && sleep 1 && svc bluetooth enable");
        return res.isSuccess() ? null : (res.error.isEmpty() ? "重启蓝牙失败" : res.error);
    }

    public ShellResult getBluetoothCodecSummary() {
        return runShizukuShell("dumpsys bluetooth_manager | grep -i -E 'mCurrentCodecConfig|mSelectableConfigs|codecType|sampleRate|bitsPerSample|channelMode|name:' | head -n 25");
    }

    public float getAnimationScale() {
        try {
            String s = getSetting("global", "window_animation_scale", "1.0");
            return Float.parseFloat(s);
        } catch (Throwable t) {
            return 1.0f;
        }
    }

    public String setAllAnimationScales(String scaleStr) {
        String e1 = putSetting("global", "window_animation_scale", scaleStr);
        if (e1 != null) return e1;
        String e2 = putSetting("global", "transition_animation_scale", scaleStr);
        if (e2 != null) return e2;
        return putSetting("global", "animator_duration_scale", scaleStr);
    }

    public int[] getWmDensity() {
        // Returns [physicalDensity, overrideDensity (or 0 if none)]
        int[] result = new int[]{0, 0};
        if (!isShizukuGranted()) {
            result[0] = context.getResources().getDisplayMetrics().densityDpi;
            return result;
        }
        ShellResult res = runShizukuShell("wm density");
        if (res.isSuccess()) {
            Matcher pm = Pattern.compile("Physical density:\\s*(\\d+)").matcher(res.output);
            if (pm.find()) {
                result[0] = Integer.parseInt(pm.group(1));
            }
            Matcher om = Pattern.compile("Override density:\\s*(\\d+)").matcher(res.output);
            if (om.find()) {
                result[1] = Integer.parseInt(om.group(1));
            }
        }
        if (result[0] == 0) {
            result[0] = context.getResources().getDisplayMetrics().densityDpi;
        }
        return result;
    }

    public String setWmDensity(int dpi) {
        if (!isShizukuGranted()) {
            return "调整 DPI 需要 Shizuku 授权";
        }
        ShellResult res = runShizukuShell("wm density " + dpi);
        return res.isSuccess() ? null : (res.error.isEmpty() ? "wm density 失败" : res.error);
    }

    public String resetWmDensity() {
        if (!isShizukuGranted()) {
            return "重置 DPI 需要 Shizuku 授权";
        }
        ShellResult res = runShizukuShell("wm density reset");
        return res.isSuccess() ? null : (res.error.isEmpty() ? "wm density reset 失败" : res.error);
    }

    private volatile IBinder btServiceBinder;

    private synchronized IBinder getBtServiceBinder() {
        if (!isShizukuGranted()) return null;
        if (btServiceBinder != null && btServiceBinder.pingBinder()) {
            return btServiceBinder;
        }
        final AtomicReference<IBinder> ref = new AtomicReference<>();
        final CountDownLatch latch = new CountDownLatch(1);
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), BtCodecService.class.getName()))
                .daemon(false)
                .tag("btcodec_v5")
                .processNameSuffix("btcodec_v5")
                .version(14);
        try {
            Shizuku.bindUserService(args, new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    ref.set(service);
                    latch.countDown();
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    btServiceBinder = null;
                }
            });
            latch.await(1500, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
        btServiceBinder = ref.get();
        return btServiceBinder;
    }

    private volatile IBinder cachedA2dpBinder;
    private volatile String lastLocalA2dpError = "";

    private IBinder getLocalA2dpBinder() {
        if (cachedA2dpBinder != null && cachedA2dpBinder.pingBinder()) {
            return cachedA2dpBinder;
        }
        lastLocalA2dpError = "";
        if (Build.VERSION.SDK_INT >= 31
                && context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED
                && isShizukuGranted()) {
            String pkg = context.getPackageName();
            runShizukuShell("pm grant " + pkg + " android.permission.BLUETOOTH_CONNECT; appops set " + pkg + " BLUETOOTH_CONNECT allow");
        }
        BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            lastLocalA2dpError = "本机 BluetoothAdapter 为空";
            return null;
        }
        if (!adapter.isEnabled()) {
            lastLocalA2dpError = "蓝牙未开启";
            return null;
        }

        final AtomicReference<BluetoothProfile> ref = new AtomicReference<>();
        final AtomicReference<String> postErr = new AtomicReference<>();
        final AtomicBoolean callOk = new AtomicBoolean(true);
        final CountDownLatch latch = new CountDownLatch(1);

        final BluetoothProfile.ServiceListener listener = new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                ref.set(proxy);
                latch.countDown();
            }

            @Override
            public void onServiceDisconnected(int profile) {
                cachedA2dpBinder = null;
            }
        };

        if (Looper.myLooper() == Looper.getMainLooper()) {
            lastLocalA2dpError = "不能在主线程等待 A2DP";
            return null;
        }

        mainHandler.post(() -> {
            try {
                boolean ok = adapter.getProfileProxy(context, listener, BluetoothProfile.A2DP);
                callOk.set(ok);
                if (!ok) {
                    latch.countDown();
                }
            } catch (Throwable t) {
                postErr.set(t.getClass().getSimpleName() + ": " + t.getMessage());
                latch.countDown();
            }
        });

        try {
            latch.await(2500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }

        if (postErr.get() != null) {
            lastLocalA2dpError = "getProfileProxy异常(" + postErr.get() + ")";
            return null;
        }
        if (!callOk.get()) {
            lastLocalA2dpError = "getProfileProxy返回false(可能缺少BLUETOOTH_CONNECT权限)";
            return null;
        }
        BluetoothProfile proxy = ref.get();
        if (proxy == null) {
            lastLocalA2dpError = "等待A2DP服务绑定超时";
            return null;
        }
        IBinder extracted = extractA2dpBinder(proxy);
        if (extracted != null) {
            cachedA2dpBinder = extracted;
        } else if (lastLocalA2dpError.isEmpty()) {
            lastLocalA2dpError = "已绑定A2DP但提取Binder失败";
        }
        return extracted;
    }

    private IBinder extractA2dpBinder(BluetoothProfile proxy) {
        IBinder b = tryExtractFromObject(proxy);
        if (b != null) return b;

        StringBuilder diag = new StringBuilder();
        try {
            List<Field> fields = HiddenApiBypass.getInstanceFields(proxy.getClass());
            for (Field f : fields) {
                f.setAccessible(true);
                Object val = f.get(proxy);
                diag.append(f.getName()).append("=").append(val == null ? "null" : val.getClass().getSimpleName()).append("; ");
                if (val instanceof IInterface) {
                    return ((IInterface) val).asBinder();
                }
                if (val != null && !val.getClass().getName().startsWith("java.")
                        && !val.getClass().getName().startsWith("android.bluetooth.BluetoothAdapter")) {
                    IBinder nested = tryExtractFromObject(val);
                    if (nested != null) return nested;
                }
            }
        } catch (Throwable t) {
            diag.append("HiddenApiErr=").append(t.getMessage());
        }

        try {
            List<Field> fields = LSPass.getInstanceFields(proxy.getClass());
            for (Field f : fields) {
                f.setAccessible(true);
                Object val = f.get(proxy);
                if (val instanceof IInterface) {
                    return ((IInterface) val).asBinder();
                }
                if (val != null && !val.getClass().getName().startsWith("java.")) {
                    IBinder nested = tryExtractFromObject(val);
                    if (nested != null) return nested;
                }
            }
        } catch (Throwable ignored) {
        }

        lastLocalA2dpError = "提取Binder失败[" + diag + "]";
        return null;
    }

    private static IBinder tryExtractFromObject(Object obj) {
        if (obj == null) return null;
        if (obj instanceof IInterface) return ((IInterface) obj).asBinder();
        try {
            Object svc = HiddenApiBypass.invoke(obj.getClass(), obj, "getService");
            if (svc instanceof IInterface) return ((IInterface) svc).asBinder();
        } catch (Throwable ignored) {
        }
        try {
            Object svc = LSPass.invoke(obj.getClass(), obj, "getService");
            if (svc instanceof IInterface) return ((IInterface) svc).asBinder();
        } catch (Throwable ignored) {
        }
        Class<?> cls = obj.getClass();
        while (cls != null && cls != Object.class) {
            try {
                for (Field f : HiddenApiBypass.getInstanceFields(cls)) {
                    f.setAccessible(true);
                    Object val = f.get(obj);
                    if (val instanceof IInterface) {
                        return ((IInterface) val).asBinder();
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                for (Field f : LSPass.getInstanceFields(cls)) {
                    f.setAccessible(true);
                    Object val = f.get(obj);
                    if (val instanceof IInterface) {
                        return ((IInterface) val).asBinder();
                    }
                }
            } catch (Throwable ignored) {
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    public JSONObject getBtCodecState() {
        IBinder a2dpBinder = getLocalA2dpBinder();
        if (a2dpBinder == null && !lastLocalA2dpError.isEmpty()) {
            try {
                JSONObject errObj = new JSONObject();
                errObj.put("connected", false);
                errObj.put("error", lastLocalA2dpError);
                return errObj;
            } catch (Throwable ignored) {
            }
        }
        IBinder binder = getBtServiceBinder();
        if (binder == null) {
            return null;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BtCodecService.DESCRIPTOR);
            data.writeStrongBinder(a2dpBinder);
            binder.transact(BtCodecService.TRANS_GET_STATE, data, reply, 0);
            reply.readException();
            String json = reply.readString();
            return json != null ? new JSONObject(json) : null;
        } catch (Throwable t) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public String setBtCodecPreference(int codecType, int sampleRate, int bitsPerSample, int channelMode, long specific1, boolean resetDefault) {
        if (!isShizukuGranted()) {
            return "修改蓝牙音频编码/采样率需要 Shizuku 授权";
        }
        IBinder a2dpBinder = getLocalA2dpBinder();
        if (a2dpBinder == null && !lastLocalA2dpError.isEmpty()) {
            return lastLocalA2dpError;
        }
        IBinder binder = getBtServiceBinder();
        if (binder == null) {
            return "无法启动 Shizuku 蓝牙服务";
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BtCodecService.DESCRIPTOR);
            data.writeStrongBinder(a2dpBinder);
            data.writeInt(codecType);
            data.writeInt(sampleRate);
            data.writeInt(bitsPerSample);
            data.writeInt(channelMode);
            data.writeLong(specific1);
            data.writeInt(resetDefault ? 1 : 0);
            binder.transact(BtCodecService.TRANS_SET_CODEC, data, reply, 0);
            reply.readException();
            String res = reply.readString();
            return "OK".equals(res) ? null : (res != null ? res : "未知错误");
        } catch (Throwable t) {
            return t.getMessage() != null ? t.getMessage() : t.toString();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public String setBtOptionalCodecs(boolean enabled) {
        if (!isShizukuGranted()) {
            return "修改 HD 音频需要 Shizuku 授权";
        }
        IBinder a2dpBinder = getLocalA2dpBinder();
        if (a2dpBinder == null && !lastLocalA2dpError.isEmpty()) {
            return lastLocalA2dpError;
        }
        IBinder binder = getBtServiceBinder();
        if (binder == null) {
            return "无法启动 Shizuku 蓝牙服务";
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BtCodecService.DESCRIPTOR);
            data.writeStrongBinder(a2dpBinder);
            data.writeInt(enabled ? 1 : 0);
            binder.transact(BtCodecService.TRANS_SET_OPTIONAL_CODECS, data, reply, 0);
            reply.readException();
            String res = reply.readString();
            return "OK".equals(res) ? null : (res != null ? res : "未知错误");
        } catch (Throwable t) {
            return t.getMessage() != null ? t.getMessage() : t.toString();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
