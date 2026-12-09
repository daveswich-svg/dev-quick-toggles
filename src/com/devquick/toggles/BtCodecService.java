package com.devquick.toggles;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothCodecConfig;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.AttributionSource;
import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class BtCodecService extends Binder {

    public static final String DESCRIPTOR = "com.devquick.toggles.IBtCodecService";
    public static final int TRANS_GET_STATE = IBinder.FIRST_CALL_TRANSACTION;
    public static final int TRANS_SET_CODEC = IBinder.FIRST_CALL_TRANSACTION + 1;
    public static final int TRANS_SET_OPTIONAL_CODECS = IBinder.FIRST_CALL_TRANSACTION + 2;

    static {
        try {
            Class<?> vmRuntimeClass = Class.forName("dalvik.system.VMRuntime");
            Object vmRuntime = vmRuntimeClass.getMethod("getRuntime").invoke(null);
            vmRuntimeClass.getMethod("setHiddenApiExemptions", String[].class)
                    .invoke(vmRuntime, (Object) new String[]{"L"});
        } catch (Throwable ignored) {
        }
    }

    public BtCodecService() {
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == TRANS_GET_STATE) {
            data.enforceInterface(DESCRIPTOR);
            IBinder a2dpBinder = data.readStrongBinder();
            String json = getStateJson(a2dpBinder);
            reply.writeNoException();
            reply.writeString(json);
            return true;
        } else if (code == TRANS_SET_CODEC) {
            data.enforceInterface(DESCRIPTOR);
            IBinder a2dpBinder = data.readStrongBinder();
            int codecType = data.readInt();
            int sampleRate = data.readInt();
            int bitsPerSample = data.readInt();
            int channelMode = data.readInt();
            long specific1 = data.readLong();
            boolean resetDefault = data.readInt() == 1;
            String res = setCodecConfig(a2dpBinder, codecType, sampleRate, bitsPerSample, channelMode, specific1, resetDefault);
            reply.writeNoException();
            reply.writeString(res);
            return true;
        } else if (code == TRANS_SET_OPTIONAL_CODECS) {
            data.enforceInterface(DESCRIPTOR);
            IBinder a2dpBinder = data.readStrongBinder();
            int enabled = data.readInt();
            String res = setOptionalCodecs(a2dpBinder, enabled);
            reply.writeNoException();
            reply.writeString(res);
            return true;
        }
        return super.onTransact(code, data, reply, flags);
    }

    private Object getFallbackA2dpService() throws Exception {
        Class<?> atClass = Class.forName("android.app.ActivityThread");
        Object at = atClass.getMethod("currentActivityThread").invoke(null);
        if (at == null) {
            at = atClass.getMethod("systemMain").invoke(null);
        }
        Context sysCtx = (Context) atClass.getMethod("getSystemContext").invoke(at);
        Context ctx = sysCtx;
        if (sysCtx != null) {
            try {
                ctx = sysCtx.createPackageContext("com.android.shell", 0);
            } catch (Throwable ignored) {
            }
        }
        if (ctx == null) throw new IllegalStateException("SystemContext 为空");
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            throw new IllegalStateException("Shell BluetoothAdapter 不可用或未开启");
        }
        final AtomicReference<BluetoothProfile> ref = new AtomicReference<>();
        final CountDownLatch latch = new CountDownLatch(1);
        adapter.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                ref.set(proxy);
                latch.countDown();
            }

            @Override
            public void onServiceDisconnected(int profile) {
            }
        }, BluetoothProfile.A2DP);
        latch.await(2000, TimeUnit.MILLISECONDS);
        BluetoothProfile proxy = ref.get();
        if (proxy == null) throw new IllegalStateException("Shell getProfileProxy 超时");
        Object svc = extractServiceObj(proxy);
        if (svc == null) throw new IllegalStateException("Shell A2DP getService 为空");
        return svc;
    }

    private static Object extractServiceObj(BluetoothProfile proxy) {
        try {
            Method gm = proxy.getClass().getDeclaredMethod("getService");
            gm.setAccessible(true);
            Object svc = gm.invoke(proxy);
            if (svc != null) return svc;
        } catch (Throwable ignored) {
        }
        try {
            Field f = proxy.getClass().getDeclaredField("mService");
            f.setAccessible(true);
            Object svc = f.get(proxy);
            if (svc != null) return svc;
        } catch (Throwable ignored) {
        }
        try {
            Field f = proxy.getClass().getDeclaredField("mProfileConnector");
            f.setAccessible(true);
            Object conn = f.get(proxy);
            if (conn != null) {
                Method gm = conn.getClass().getMethod("getService");
                Object svc = gm.invoke(conn);
                if (svc != null) return svc;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Object resolveA2dpService(IBinder a2dpBinder) throws Exception {
        if (a2dpBinder != null) {
            return asA2dpInterface(a2dpBinder);
        }
        return getFallbackA2dpService();
    }
    private Object asA2dpInterface(IBinder binder) throws Exception {
        Class<?> stub = Class.forName("android.bluetooth.IBluetoothA2dp$Stub");
        return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    private AttributionSource getShellAttributionSource() {
        return new AttributionSource.Builder(2000)
                .setPackageName("com.android.shell")
                .build();
    }

    private Object invokeA2dp(Object service, String methodName, Object... argsWithoutAttr) throws Exception {
        AttributionSource attr = getShellAttributionSource();
        for (Method m : service.getClass().getMethods()) {
            if (!m.getName().equals(methodName)) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length == argsWithoutAttr.length) {
                return m.invoke(service, argsWithoutAttr);
            }
            if (pt.length == argsWithoutAttr.length + 1
                    && pt[pt.length - 1].getName().equals("android.content.AttributionSource")) {
                Object[] fullArgs = new Object[pt.length];
                System.arraycopy(argsWithoutAttr, 0, fullArgs, 0, argsWithoutAttr.length);
                fullArgs[pt.length - 1] = attr;
                return m.invoke(service, fullArgs);
            }
            if (pt.length >= argsWithoutAttr.length + 1
                    && pt[pt.length - 1].getName().endsWith("SynchronousResultReceiver")) {
                boolean hasAttr = pt.length == argsWithoutAttr.length + 2
                        && pt[argsWithoutAttr.length].getName().equals("android.content.AttributionSource");
                if (!hasAttr && pt.length != argsWithoutAttr.length + 1) continue;

                Class<?> recvClass = pt[pt.length - 1];
                Object recv;
                try {
                    Method gm = recvClass.getMethod("get");
                    gm.setAccessible(true);
                    recv = gm.invoke(null);
                } catch (Throwable t) {
                    java.lang.reflect.Constructor<?> ctor = recvClass.getDeclaredConstructor();
                    ctor.setAccessible(true);
                    recv = ctor.newInstance();
                }

                Object[] fullArgs = new Object[pt.length];
                System.arraycopy(argsWithoutAttr, 0, fullArgs, 0, argsWithoutAttr.length);
                if (hasAttr) {
                    fullArgs[argsWithoutAttr.length] = attr;
                }
                fullArgs[pt.length - 1] = recv;

                m.setAccessible(true);
                m.invoke(service, fullArgs);

                Method awaitM = recvClass.getMethod("awaitResultNoInterrupt", java.time.Duration.class);
                awaitM.setAccessible(true);
                Object resultObj = awaitM.invoke(recv, java.time.Duration.ofMillis(3000));
                if (resultObj == null) return null;
                try {
                    Method valM = resultObj.getClass().getMethod("getValue", Object.class);
                    valM.setAccessible(true);
                    return valM.invoke(resultObj, (Object) null);
                } catch (NoSuchMethodException ignored) {
                    Method valM = resultObj.getClass().getMethod("getValue");
                    valM.setAccessible(true);
                    return valM.invoke(resultObj);
                }
            }
        }
        throw new NoSuchMethodException("IBluetoothA2dp." + methodName);
    }

    private String getStateJson(IBinder a2dpBinder) {
        JSONObject root = new JSONObject();
        try {
            Object service = resolveA2dpService(a2dpBinder);
            @SuppressWarnings("unchecked")
            List<BluetoothDevice> devices = (List<BluetoothDevice>) invokeA2dp(service, "getConnectedDevices");
            if (devices == null || devices.isEmpty()) {
                root.put("connected", false);
                return root.toString();
            }
            BluetoothDevice dev = devices.get(0);
            root.put("connected", true);
            String devName = null;
            try {
                devName = dev.getName();
            } catch (Throwable ignored) {
            }
            root.put("deviceName", devName != null ? devName : dev.getAddress());

            try {
                int opt = (Integer) invokeA2dp(service, "getOptionalCodecsEnabled", dev);
                root.put("optionalCodecs", opt);
            } catch (Throwable ignored) {
                root.put("optionalCodecs", -1);
            }

            Object status = invokeA2dp(service, "getCodecStatus", dev);
            if (status != null) {
                BluetoothCodecConfig cur = (BluetoothCodecConfig) status.getClass().getMethod("getCodecConfig").invoke(status);
                if (cur != null) {
                    root.put("codecType", cur.getCodecType());
                    root.put("codecName", resolveCodecName(cur));
                    root.put("sampleRate", cur.getSampleRate());
                    root.put("bitsPerSample", cur.getBitsPerSample());
                    root.put("channelMode", cur.getChannelMode());
                    root.put("codecSpecific1", cur.getCodecSpecific1());
                }
                int lhdcType = findLhdcCodecTypeFromFields();
                String lhdcLabel = "LHDC";
                int curCodecType = cur != null ? cur.getCodecType() : -1;
                int curRateMask = 0;
                int curBitsMask = 0;
                int curChanMask = 0;
                @SuppressWarnings("unchecked")
                List<BluetoothCodecConfig> selectable = (List<BluetoothCodecConfig>)
                        status.getClass().getMethod("getCodecsSelectableCapabilities").invoke(status);
                if (selectable != null) {
                    JSONArray arr = new JSONArray();
                    for (BluetoothCodecConfig c : selectable) {
                        String cName = resolveCodecName(c);
                        if (cName.toUpperCase().contains("LHDC")) {
                            lhdcType = c.getCodecType();
                            lhdcLabel = cName;
                        }
                        if (c.getCodecType() == curCodecType) {
                            curRateMask |= c.getSampleRate();
                            curBitsMask |= c.getBitsPerSample();
                            curChanMask |= c.getChannelMode();
                        }
                        JSONObject o = new JSONObject();
                        o.put("codecType", c.getCodecType());
                        o.put("codecName", cName);
                        o.put("sampleRate", c.getSampleRate());
                        o.put("bitsPerSample", c.getBitsPerSample());
                        o.put("channelMode", c.getChannelMode());
                        arr.put(o);
                    }
                    root.put("selectable", arr);
                }
                root.put("curRateMask", curRateMask);
                root.put("curBitsMask", curBitsMask);
                root.put("curChanMask", curChanMask);
                root.put("lhdcCodecType", lhdcType);
                root.put("lhdcName", lhdcLabel);
            }
        } catch (Throwable t) {
            try {
                root.put("connected", false);
                root.put("error", unwrapError(t));
            } catch (Throwable ignored) {
            }
        }
        return root.toString();
    }

    private String setOptionalCodecs(IBinder a2dpBinder, int enabled) {
        try {
            Object service = resolveA2dpService(a2dpBinder);
            @SuppressWarnings("unchecked")
            List<BluetoothDevice> devices = (List<BluetoothDevice>) invokeA2dp(service, "getConnectedDevices");
            if (devices == null || devices.isEmpty()) return "当前没有已连接的蓝牙音频设备";
            BluetoothDevice dev = devices.get(0);
            invokeA2dp(service, "setOptionalCodecsEnabled", dev, enabled);
            return "OK";
        } catch (Throwable t) {
            return unwrapError(t);
        }
    }

    private String setCodecConfig(IBinder a2dpBinder, int codecType, int sampleRate, int bitsPerSample, int channelMode, long specific1, boolean resetDefault) {
        try {
            Object service = resolveA2dpService(a2dpBinder);
            @SuppressWarnings("unchecked")
            List<BluetoothDevice> devices = (List<BluetoothDevice>) invokeA2dp(service, "getConnectedDevices");
            if (devices == null || devices.isEmpty()) return "当前没有已连接的蓝牙音频设备";
            BluetoothDevice dev = devices.get(0);

            Object status = invokeA2dp(service, "getCodecStatus", dev);
            BluetoothCodecConfig cur = status != null
                    ? (BluetoothCodecConfig) status.getClass().getMethod("getCodecConfig").invoke(status)
                    : null;

            boolean switchingCodec = codecType != -1 && (cur == null || codecType != cur.getCodecType());
            int finalCodec = codecType != -1 ? codecType : (cur != null ? cur.getCodecType() : BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC);
            int finalRate = sampleRate != -1 ? sampleRate : (switchingCodec ? BluetoothCodecConfig.SAMPLE_RATE_NONE : (cur != null ? cur.getSampleRate() : BluetoothCodecConfig.SAMPLE_RATE_NONE));
            int finalBits = bitsPerSample != -1 ? bitsPerSample : (switchingCodec ? BluetoothCodecConfig.BITS_PER_SAMPLE_NONE : (cur != null ? cur.getBitsPerSample() : BluetoothCodecConfig.BITS_PER_SAMPLE_NONE));
            int finalChan = channelMode != -1 ? channelMode : (switchingCodec ? BluetoothCodecConfig.CHANNEL_MODE_NONE : (cur != null ? cur.getChannelMode() : BluetoothCodecConfig.CHANNEL_MODE_NONE));

            long finalSpec1;
            if (specific1 != -1L) {
                if (specific1 >= 0L && specific1 <= 0xFFL && cur != null && !switchingCodec) {
                    finalSpec1 = (cur.getCodecSpecific1() & ~0xFFL) | (specific1 & 0xFFL);
                } else {
                    finalSpec1 = specific1;
                }
            } else {
                finalSpec1 = switchingCodec ? 0L : (cur != null ? cur.getCodecSpecific1() : 0L);
            }
            long finalSpec2 = (switchingCodec || cur == null) ? 0L : cur.getCodecSpecific2();
            long finalSpec3 = (switchingCodec || cur == null) ? 0L : cur.getCodecSpecific3();
            long finalSpec4 = (switchingCodec || cur == null) ? 0L : cur.getCodecSpecific4();

            if (resetDefault) {
                finalRate = BluetoothCodecConfig.SAMPLE_RATE_NONE;
                finalBits = BluetoothCodecConfig.BITS_PER_SAMPLE_NONE;
                finalChan = BluetoothCodecConfig.CHANNEL_MODE_NONE;
                finalSpec1 = 0L;
                finalSpec2 = 0L;
                finalSpec3 = 0L;
                finalSpec4 = 0L;
            }

            BluetoothCodecConfig.Builder builder = new BluetoothCodecConfig.Builder()
                    .setCodecType(finalCodec)
                    .setCodecPriority(resetDefault
                            ? BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT
                            : BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)
                    .setSampleRate(finalRate)
                    .setBitsPerSample(finalBits)
                    .setChannelMode(finalChan)
                    .setCodecSpecific1(finalSpec1)
                    .setCodecSpecific2(finalSpec2)
                    .setCodecSpecific3(finalSpec3)
                    .setCodecSpecific4(finalSpec4);

            invokeA2dp(service, "setCodecConfigPreference", dev, builder.build());
            return "OK";
        } catch (Throwable t) {
            return unwrapError(t);
        }
    }

    private static String resolveCodecName(BluetoothCodecConfig c) {
        try {
            Method m = c.getClass().getMethod("getCodecName");
            Object name = m.invoke(c);
            if (name != null) return name.toString();
        } catch (Throwable ignored) {
        }
        String s = c.toString();
        if (s != null && s.contains("LHDC")) return "LHDC";
        return "Codec(" + c.getCodecType() + ")";
    }

    private static int findLhdcCodecTypeFromFields() {
        int found = -1;
        try {
            Field[] fields = BluetoothCodecConfig.class.getFields();
            for (Field f : fields) {
                String n = f.getName();
                if (n.startsWith("SOURCE_CODEC_TYPE_LHDC")) {
                    int val = f.getInt(null);
                    if (n.contains("V5")) return val;
                    if (found == -1) found = val;
                }
            }
        } catch (Throwable ignored) {
        }
        return found;
    }

    private static String unwrapError(Throwable t) {
        Throwable cause = t;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        String msg = cause.getMessage();
        return cause.getClass().getSimpleName() + (msg != null ? ": " + msg : "");
    }
}
