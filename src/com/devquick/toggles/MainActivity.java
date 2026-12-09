package com.devquick.toggles;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.bluetooth.BluetoothCodecConfig;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int REQ_SHIZUKU = 1001;
    private static final int REQ_BT_CONNECT = 1002;
    private static final String PREFS_NAME = "devquick_prefs";
    private static final String KEY_CUSTOM_CMDS = "custom_cmds";

    private static final int BG_PAGE = 0xFF0F172A;
    private static final int BG_CARD = 0xFF1E293B;
    private static final int BG_BTN = 0xFF334155;
    private static final int BG_ACTIVE = 0xFF0284C7;
    private static final int ACCENT = 0xFF38BDF8;
    private static final int OK_COLOR = 0xFF22C55E;
    private static final int WARN_COLOR = 0xFFF59E0B;
    private static final int ERR_COLOR = 0xFFEF4444;
    private static final int TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int TEXT_SECONDARY = 0xFF94A3B8;

    private DevController controller;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean isUpdatingUi = false;

    private TextView shizukuStatusView;
    private TextView adbStatusView;
    private LinearLayout permBtnRow;
    private Button grantSecureBtn;
    private TextView dpiStatusView;
    private TextView btAudioStatusView;
    private Switch hdAudioSwitch;
    private int currentCodecType = -1;
    private final Set<Integer> supportedCodecs = new HashSet<>();

    private final List<ToggleItem> bluetoothToggleItems = new ArrayList<>();
    private final List<PropOptionGroup> propOptionGroups = new ArrayList<>();
    private final List<BtIntGroup> btIntGroups = new ArrayList<>();
    private final List<ToggleItem> toggleItems = new ArrayList<>();
    private final List<ScaleButton> scaleButtons = new ArrayList<>();
    private LinearLayout customCmdContainer;

    private int currentDpi = 0;
    private int physicalDpi = 0;
    private int discoveredLhdcCodecType = -1;

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> mainHandler.post(this::refreshAll);
    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> mainHandler.post(this::refreshAll);
    private final Shizuku.OnRequestPermissionResultListener permResultListener = (requestCode, grantResult) -> {
        if (requestCode == REQ_SHIZUKU) {
            mainHandler.post(() -> {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    toast("Shizuku 已授权");
                } else {
                    toast("Shizuku 授权被拒绝");
                }
                refreshAll();
            });
        }
    };

    private static class ToggleItem {
        final String title;
        final String subtitle;
        final String type; // "global", "system", "prop"
        final String key;
        final String onVal;
        final String offVal;
        Switch switchView;

        ToggleItem(String title, String subtitle, String type, String key, String onVal, String offVal) {
            this.title = title;
            this.subtitle = subtitle;
            this.type = type;
            this.key = key;
            this.onVal = onVal;
            this.offVal = offVal;
        }
    }

    private static class PropOptionGroup {
        final String title;
        final String propKey;
        final String defaultValue;
        final String[] labels;
        final String[] values;
        final List<Button> buttons = new ArrayList<>();

        PropOptionGroup(String title, String propKey, String defaultValue, String[] labels, String[] values) {
            this.title = title;
            this.propKey = propKey;
            this.defaultValue = defaultValue;
            this.labels = labels;
            this.values = values;
        }
    }

    private static class BtIntGroup {
        final String title;
        final String fieldName; // "codecType", "sampleRate", "bitsPerSample", "channelMode", "ldac", "lhdc"
        final int cols;
        final String[] labels;
        final long[] values;
        final List<Button> buttons = new ArrayList<>();

        BtIntGroup(String title, String fieldName, int cols, String[] labels, long[] values) {
            this.title = title;
            this.fieldName = fieldName;
            this.cols = cols;
            this.labels = labels;
            this.values = values;
        }
    }

    private static class ScaleButton {
        final String label;
        final String value;
        final float numeric;
        Button button;

        ScaleButton(String label, String value, float numeric) {
            this.label = label;
            this.value = value;
            this.numeric = numeric;
        }
    }

    private static class CustomCmd {
        String name;
        String cmd;

        CustomCmd(String name, String cmd) {
            this.name = name;
            this.cmd = cmd;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        controller = new DevController(this);

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permResultListener);

        initToggleDefinitions();
        buildUi();
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, REQ_BT_CONNECT);
        }
        refreshAll();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BT_CONNECT) {
            refreshAll();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.removeRequestPermissionResultListener(permResultListener);
        executor.shutdownNow();
    }

    private void initToggleDefinitions() {
        bluetoothToggleItems.add(new ToggleItem("停用绝对音量", "prop: persist.bluetooth.disableabsvol", "prop", "persist.bluetooth.disableabsvol", "true", "false"));
        bluetoothToggleItems.add(new ToggleItem("停用蓝牙 A2DP 硬件卸载", "prop: persist.bluetooth.a2dp_offload.disabled", "prop", "persist.bluetooth.a2dp_offload.disabled", "true", "false"));
        bluetoothToggleItems.add(new ToggleItem("显示无名称的蓝牙设备", "prop: persist.bluetooth.showdeviceswithoutnames", "prop", "persist.bluetooth.showdeviceswithoutnames", "true", "false"));

        propOptionGroups.add(new PropOptionGroup(
                "蓝牙 HCI 信息收集日志",
                "persist.bluetooth.btsnoop_default_mode",
                "disabled",
                new String[]{"关闭", "已过滤", "完整"},
                new String[]{"disabled", "filtered", "full"}
        ));
        propOptionGroups.add(new PropOptionGroup(
                "蓝牙 AVRCP 版本",
                "persist.bluetooth.avrcpversion",
                "avrcp15",
                new String[]{"1.3", "1.4", "1.5", "1.6"},
                new String[]{"avrcp13", "avrcp14", "avrcp15", "avrcp16"}
        ));
        propOptionGroups.add(new PropOptionGroup(
                "蓝牙 MAP 版本",
                "persist.bluetooth.mapversion",
                "map12",
                new String[]{"1.2", "1.3", "1.4"},
                new String[]{"map12", "map13", "map14"}
        ));
        propOptionGroups.add(new PropOptionGroup(
                "可连接的蓝牙音频设备数量上限",
                "persist.bluetooth.maxconnectedaudiodevices",
                "5",
                new String[]{"1", "2", "3", "5"},
                new String[]{"1", "2", "3", "5"}
        ));

        btIntGroups.add(new BtIntGroup(
                "蓝牙音频编解码器",
                "codecType",
                4,
                new String[]{"默认", "SBC", "AAC", "aptX", "aptX HD", "LDAC", "LHDC"},
                new long[]{-999,
                        BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC,
                        BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC,
                        BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX,
                        BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD,
                        BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC,
                        -888}
        ));
        btIntGroups.add(new BtIntGroup(
                "蓝牙音频采样率",
                "sampleRate",
                3,
                new String[]{"默认", "44.1k", "48k", "88.2k", "96k", "192k"},
                new long[]{BluetoothCodecConfig.SAMPLE_RATE_NONE,
                        BluetoothCodecConfig.SAMPLE_RATE_44100,
                        BluetoothCodecConfig.SAMPLE_RATE_48000,
                        BluetoothCodecConfig.SAMPLE_RATE_88200,
                        BluetoothCodecConfig.SAMPLE_RATE_96000,
                        BluetoothCodecConfig.SAMPLE_RATE_192000}
        ));
        btIntGroups.add(new BtIntGroup(
                "每样本位数",
                "bitsPerSample",
                4,
                new String[]{"默认", "16 bit", "24 bit", "32 bit"},
                new long[]{BluetoothCodecConfig.BITS_PER_SAMPLE_NONE,
                        BluetoothCodecConfig.BITS_PER_SAMPLE_16,
                        BluetoothCodecConfig.BITS_PER_SAMPLE_24,
                        BluetoothCodecConfig.BITS_PER_SAMPLE_32}
        ));
        btIntGroups.add(new BtIntGroup(
                "声道模式",
                "channelMode",
                3,
                new String[]{"默认", "单声道", "立体声"},
                new long[]{BluetoothCodecConfig.CHANNEL_MODE_NONE,
                        BluetoothCodecConfig.CHANNEL_MODE_MONO,
                        BluetoothCodecConfig.CHANNEL_MODE_STEREO}
        ));
        btIntGroups.add(new BtIntGroup(
                "LDAC 播放质量",
                "ldac",
                4,
                new String[]{"990k 音质", "660k 均衡", "330k 连接", "自适应"},
                new long[]{1000L, 1001L, 1002L, 1003L}
        ));
        btIntGroups.add(new BtIntGroup(
                "LHDC 播放质量",
                "lhdc",
                3,
                new String[]{"256k 低延迟", "400k 连接", "500k 均衡", "900k 音质", "1000k 高清", "自适应"},
                new long[]{3L, 5L, 6L, 7L, 8L, 9L}
        ));

        toggleItems.add(new ToggleItem("USB 调试", "global: adb_enabled", "global", "adb_enabled", "1", "0"));
        toggleItems.add(new ToggleItem("无线调试", "global: adb_wifi_enabled (Android 11+)", "global", "adb_wifi_enabled", "1", "0"));
        toggleItems.add(new ToggleItem("显示点按操作反馈", "system: show_touches", "system", "show_touches", "1", "0"));
        toggleItems.add(new ToggleItem("指针位置", "system: pointer_location", "system", "pointer_location", "1", "0"));
        toggleItems.add(new ToggleItem("保持唤醒（充电时不休眠）", "global: stay_on_while_plugged_in", "global", "stay_on_while_plugged_in", "7", "0"));
        toggleItems.add(new ToggleItem("不保留活动", "global: always_finish_activities", "global", "always_finish_activities", "1", "0"));
        toggleItems.add(new ToggleItem("强制活动可调整大小", "global: force_resizable_activities", "global", "force_resizable_activities", "1", "0"));
        toggleItems.add(new ToggleItem("显示布局边界", "prop: debug.layout (需 Shizuku)", "prop", "debug.layout", "true", "false"));
        toggleItems.add(new ToggleItem("GPU 渲染模式分析（条形图）", "prop: debug.hwui.profile (需 Shizuku)", "prop", "debug.hwui.profile", "visual_bars", "false"));

        scaleButtons.add(new ScaleButton("关闭\n0x", "0", 0f));
        scaleButtons.add(new ScaleButton("极速\n0.5x", "0.5", 0.5f));
        scaleButtons.add(new ScaleButton("默认\n1.0x", "1", 1.0f));
        scaleButtons.add(new ScaleButton("慢速\n2.0x", "2", 2.0f));
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG_PAGE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, dp(20), pad, dp(32));
        scroll.addView(root);

        // Header
        TextView title = new TextView(this);
        title.setText("开发者快捷开关");
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Shizuku + ADB 双模式直调 · v1.0.8");
        sub.setTextColor(TEXT_SECONDARY);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sub.setPadding(0, dp(2), 0, dp(14));
        root.addView(sub);

        // Permission Card
        LinearLayout permCard = makeCard();
        root.addView(permCard, cardParams());

        shizukuStatusView = new TextView(this);
        shizukuStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        shizukuStatusView.setPadding(0, 0, 0, dp(6));
        shizukuStatusView.setOnClickListener(v -> onShizukuStatusClick());
        permCard.addView(shizukuStatusView);

        adbStatusView = new TextView(this);
        adbStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        adbStatusView.setPadding(0, 0, 0, dp(10));
        permCard.addView(adbStatusView);

        permBtnRow = new LinearLayout(this);
        permBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        permCard.addView(permBtnRow);

        grantSecureBtn = makeSmallButton("Shizuku 一键授权", ACCENT, 0xFF0F172A);
        grantSecureBtn.setOnClickListener(v -> executor.execute(() -> {
            boolean ok = controller.grantSelfWriteSecureViaShizuku();
            mainHandler.post(() -> {
                toast(ok ? "已授予 WRITE_SECURE_SETTINGS" : "授权失败，请先确认 Shizuku 已授权");
                refreshAll();
            });
        }));
        permBtnRow.addView(grantSecureBtn, weightBtnParams(0, dp(6)));

        Button copyAdbBtn = makeSmallButton("复制 ADB 命令", BG_BTN, TEXT_PRIMARY);
        copyAdbBtn.setOnClickListener(v -> {
            String cmd = "adb shell pm grant " + getPackageName() + " android.permission.WRITE_SECURE_SETTINGS";
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("adb_grant", cmd));
                toast("已复制: " + cmd);
            }
        });
        permBtnRow.addView(copyAdbBtn, weightBtnParams(0, dp(6)));

        LinearLayout navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setPadding(0, dp(8), 0, 0);
        permCard.addView(navRow);

        Button openDevBtn = makeSmallButton("打开系统开发者选项", BG_BTN, TEXT_PRIMARY);
        openDevBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (Throwable t) {
                toast("无法打开开发者选项，请先在系统设置中开启");
            }
        });
        navRow.addView(openDevBtn, weightBtnParams(0, dp(6)));

        Button refreshBtn = makeSmallButton("刷新状态", BG_BTN, ACCENT);
        refreshBtn.setOnClickListener(v -> refreshAll());
        navRow.addView(refreshBtn, weightBtnParams(0, 0));

        // Bluetooth Audio Codec & Sample Rate Card (Top Priority)
        root.addView(makeSectionTitle("蓝牙音频编码与采样率（需连接蓝牙耳机 + Shizuku）"));
        LinearLayout btAudioCard = makeCard();
        root.addView(btAudioCard, cardParams());

        btAudioStatusView = new TextView(this);
        btAudioStatusView.setText("正在读取蓝牙音频状态...");
        btAudioStatusView.setTextColor(TEXT_SECONDARY);
        btAudioStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btAudioStatusView.setPadding(0, 0, 0, dp(8));
        btAudioCard.addView(btAudioStatusView);

        LinearLayout hdRow = new LinearLayout(this);
        hdRow.setOrientation(LinearLayout.HORIZONTAL);
        hdRow.setGravity(Gravity.CENTER_VERTICAL);
        hdRow.setPadding(0, dp(2), 0, dp(8));
        btAudioCard.addView(hdRow);

        TextView hdTitle = new TextView(this);
        hdTitle.setText("HD 音频（可选编解码器）");
        hdTitle.setTextColor(TEXT_PRIMARY);
        hdTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        hdTitle.setTypeface(null, Typeface.BOLD);
        hdRow.addView(hdTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        hdAudioSwitch = new Switch(this);
        hdAudioSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isUpdatingUi) return;
            executor.execute(() -> {
                String err = controller.setBtOptionalCodecs(isChecked);
                mainHandler.post(() -> {
                    if (err != null) showErrorDialog("HD 音频 失败", err);
                    else toast("HD 音频已" + (isChecked ? "开启" : "关闭"));
                    refreshAll();
                });
            });
        });
        hdRow.addView(hdAudioSwitch);
        hdRow.setOnClickListener(v -> hdAudioSwitch.toggle());

        // One-Tap High-Res Presets
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams presetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        presetLp.bottomMargin = dp(8);
        btAudioCard.addView(presetRow, presetLp);

        Button preset96Btn = makeSmallButton("96k / 24bit", BG_ACTIVE, TEXT_PRIMARY);
        preset96Btn.setTypeface(null, Typeface.BOLD);
        preset96Btn.setOnClickListener(v -> applyHiResPreset(BluetoothCodecConfig.SAMPLE_RATE_96000, -1L, "96k / 24bit"));
        presetRow.addView(preset96Btn, weightBtnParams(0, dp(6)));

        Button preset192Btn = makeSmallButton("192k·1000k", BG_BTN, ACCENT);
        preset192Btn.setOnClickListener(v -> applyHiResPreset(BluetoothCodecConfig.SAMPLE_RATE_192000, 8L, "192k · 24bit · 1000k"));
        presetRow.addView(preset192Btn, weightBtnParams(0, dp(6)));

        Button presetDefBtn = makeSmallButton("恢复默认", BG_BTN, WARN_COLOR);
        presetDefBtn.setOnClickListener(v -> executor.execute(() -> {
            String err = controller.setBtCodecPreference(-1, -1, -1, -1, -1L, true);
            if (err == null) {
                try { Thread.sleep(450); } catch (InterruptedException ignored) {}
            }
            mainHandler.post(() -> {
                if (err != null) showErrorDialog("恢复默认失败", err);
                else toast("已恢复系统默认蓝牙编码");
                refreshAll();
            });
        }));
        presetRow.addView(presetDefBtn, weightBtnParams(0, 0));

        Button addTileBtn = makeSmallButton("添加「LHDC 192k·1000k」到下拉控制中心", BG_BTN, ACCENT);
        addTileBtn.setOnClickListener(v -> requestAddQuickTile());
        LinearLayout.LayoutParams tileBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tileBtnLp.bottomMargin = dp(8);
        btAudioCard.addView(addTileBtn, tileBtnLp);

        for (BtIntGroup g : btIntGroups) {
            TextView gTitle = new TextView(this);
            gTitle.setText(g.title);
            gTitle.setTextColor(TEXT_PRIMARY);
            gTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            gTitle.setTypeface(null, Typeface.BOLD);
            gTitle.setPadding(0, dp(4), 0, dp(4));
            btAudioCard.addView(gTitle);

            int cols = g.cols;
            LinearLayout row = null;
            for (int i = 0; i < g.labels.length; i++) {
                int colIdx = i % cols;
                if (colIdx == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rowLp.bottomMargin = (i + cols < g.labels.length) ? dp(5) : dp(8);
                    btAudioCard.addView(row, rowLp);
                }
                final long val = g.values[i];
                final String lbl = g.labels[i];
                Button btn = makeSmallButton(lbl, BG_BTN, TEXT_PRIMARY);
                btn.setSingleLine(true);
                btn.setEllipsize(TextUtils.TruncateAt.END);
                btn.setPadding(dp(4), dp(8), dp(4), dp(8));
                btn.setOnClickListener(v -> executor.execute(() -> {
                    String err;
                    if ("codecType".equals(g.fieldName)) {
                        if (val == -999) {
                            err = controller.setBtCodecPreference(-1, -1, -1, -1, -1L, true);
                        } else if (val == -888) {
                            if (discoveredLhdcCodecType < 0) {
                                err = "当前设备/耳机未检测到 LHDC 支持";
                            } else {
                                err = controller.setBtCodecPreference(discoveredLhdcCodecType, -1, -1, -1, -1L, false);
                            }
                        } else {
                            err = controller.setBtCodecPreference((int) val, -1, -1, -1, -1L, false);
                        }
                    } else if ("sampleRate".equals(g.fieldName)) {
                        err = controller.setBtCodecPreference(-1, (int) val, -1, -1, -1L, false);
                    } else if ("bitsPerSample".equals(g.fieldName)) {
                        err = controller.setBtCodecPreference(-1, -1, (int) val, -1, -1L, false);
                    } else if ("channelMode".equals(g.fieldName)) {
                        err = controller.setBtCodecPreference(-1, -1, -1, (int) val, -1L, false);
                    } else if ("ldac".equals(g.fieldName)) {
                        err = controller.setBtCodecPreference(BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC, -1, -1, -1, val, false);
                    } else {
                        if (discoveredLhdcCodecType < 0) {
                            err = "当前设备/耳机未检测到 LHDC 支持";
                        } else {
                            err = controller.setBtCodecPreference(discoveredLhdcCodecType, -1, -1, -1, val, false);
                        }
                    }
                    if (err == null) {
                        try { Thread.sleep(450); } catch (InterruptedException ignored) {}
                    }
                    mainHandler.post(() -> {
                        if (err != null) showErrorDialog(g.title + " 失败", err);
                        else toast(g.title + " 已设为 " + lbl);
                        refreshAll();
                    });
                }));
                g.buttons.add(btn);
                boolean isLastCol = (colIdx == cols - 1);
                row.addView(btn, weightBtnParams(0, isLastCol ? 0 : dp(5)));
            }
            int remainder = g.labels.length % cols;
            if (remainder != 0 && row != null) {
                for (int sp = remainder; sp < cols; sp++) {
                    View spacer = new View(this);
                    boolean isLastCol = (sp == cols - 1);
                    row.addView(spacer, weightBtnParams(0, isLastCol ? 0 : dp(5)));
                }
            }
        }

        // Bluetooth Developer Options Card
        root.addView(makeSectionTitle("蓝牙开发者选项（需 Shizuku）"));
        LinearLayout btCard = makeCard();
        root.addView(btCard, cardParams());

        for (int i = 0; i < bluetoothToggleItems.size(); i++) {
            btCard.addView(makeToggleRow(bluetoothToggleItems.get(i)));
            View divider = new View(this);
            divider.setBackgroundColor(0xFF334155);
            LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
            dpLp.topMargin = dp(8);
            dpLp.bottomMargin = dp(8);
            btCard.addView(divider, dpLp);
        }

        for (PropOptionGroup group : propOptionGroups) {
            TextView gTitle = new TextView(this);
            gTitle.setText(group.title);
            gTitle.setTextColor(TEXT_PRIMARY);
            gTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            gTitle.setTypeface(null, Typeface.BOLD);
            gTitle.setPadding(0, dp(4), 0, dp(6));
            btCard.addView(gTitle);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = dp(10);
            btCard.addView(row, rowLp);

            for (int i = 0; i < group.labels.length; i++) {
                final String val = group.values[i];
                final String lbl = group.labels[i];
                Button btn = makeSmallButton(lbl, BG_BTN, TEXT_PRIMARY);
                btn.setOnClickListener(v -> executor.execute(() -> {
                    String err = controller.setPropAndPoke(group.propKey, val);
                    mainHandler.post(() -> {
                        if (err != null) showErrorDialog(group.title + " 失败", err);
                        else toast(group.title + " 已设为 " + lbl + "（可点一键重启蓝牙生效）");
                        refreshAll();
                    });
                }));
                group.buttons.add(btn);
                row.addView(btn, weightBtnParams(0, i < group.labels.length - 1 ? dp(6) : 0));
            }
        }

        LinearLayout btActionRow = new LinearLayout(this);
        btActionRow.setOrientation(LinearLayout.HORIZONTAL);
        btActionRow.setPadding(0, dp(4), 0, 0);
        btCard.addView(btActionRow);

        Button restartBtBtn = makeSmallButton("一键重启蓝牙", ACCENT, 0xFF0F172A);
        restartBtBtn.setOnClickListener(v -> {
            toast("正在重启蓝牙...");
            executor.execute(() -> {
                String err = controller.restartBluetooth();
                mainHandler.post(() -> {
                    toast(err != null ? err : "蓝牙已重启，新配置已生效");
                    refreshAll();
                });
            });
        });
        btActionRow.addView(restartBtBtn, weightBtnParams(0, dp(6)));

        Button btCodecBtn = makeSmallButton("蓝牙编码信息", BG_BTN, TEXT_PRIMARY);
        btCodecBtn.setOnClickListener(v -> executor.execute(() -> {
            DevController.ShellResult res = controller.getBluetoothCodecSummary();
            mainHandler.post(() -> {
                String msg = res.isSuccess()
                        ? (res.output.isEmpty() ? "未检测到活跃的蓝牙音频编码信息（请先连接蓝牙耳机）" : res.output)
                        : ("获取失败: " + res.error);
                new AlertDialog.Builder(this)
                        .setTitle("当前蓝牙编码 / 状态")
                        .setMessage(msg)
                        .setPositiveButton("确定", null)
                        .show();
            });
        }));
        btActionRow.addView(btCodecBtn, weightBtnParams(0, dp(6)));

        Button openBtBtn = makeSmallButton("蓝牙设置", BG_BTN, TEXT_PRIMARY);
        openBtBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            } catch (Throwable t) {
                toast("无法打开蓝牙设置");
            }
        });
        btActionRow.addView(openBtBtn, weightBtnParams(0, 0));

        // Animation Scale Card (Collapsible)
        LinearLayout scaleCard = makeCard();
        addCollapsibleSection(root, "动画缩放（一键同步 3 项）", scaleCard, false);

        LinearLayout scaleRow = new LinearLayout(this);
        scaleRow.setOrientation(LinearLayout.HORIZONTAL);
        scaleCard.addView(scaleRow);

        for (int i = 0; i < scaleButtons.size(); i++) {
            ScaleButton sb = scaleButtons.get(i);
            Button btn = makeSmallButton(sb.label, BG_BTN, TEXT_PRIMARY);
            btn.setOnClickListener(v -> executor.execute(() -> {
                String err = controller.setAllAnimationScales(sb.value);
                mainHandler.post(() -> {
                    if (err != null) toast(err);
                    else toast("动画缩放已设为 " + sb.value + "x");
                    refreshAll();
                });
            }));
            sb.button = btn;
            scaleRow.addView(btn, weightBtnParams(0, i < scaleButtons.size() - 1 ? dp(6) : 0));
        }

        // Quick Toggles Card (Collapsible)
        LinearLayout togglesCard = makeCard();
        addCollapsibleSection(root, "常用开发者开关", togglesCard, false);

        for (int i = 0; i < toggleItems.size(); i++) {
            ToggleItem item = toggleItems.get(i);
            togglesCard.addView(makeToggleRow(item));
            if (i < toggleItems.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(0xFF334155);
                LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                dpLp.topMargin = dp(8);
                dpLp.bottomMargin = dp(8);
                togglesCard.addView(divider, dpLp);
            }
        }

        // DPI Card (Collapsible)
        LinearLayout dpiCard = makeCard();
        addCollapsibleSection(root, "屏幕 DPI（最小宽度调节 · 需 Shizuku）", dpiCard, false);

        dpiStatusView = new TextView(this);
        dpiStatusView.setTextColor(TEXT_PRIMARY);
        dpiStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dpiStatusView.setPadding(0, 0, 0, dp(10));
        dpiCard.addView(dpiStatusView);

        LinearLayout dpiRow = new LinearLayout(this);
        dpiRow.setOrientation(LinearLayout.HORIZONTAL);
        dpiCard.addView(dpiRow);

        Button dpiMinus = makeSmallButton("-20", BG_BTN, TEXT_PRIMARY);
        dpiMinus.setOnClickListener(v -> adjustDpi(-20));
        dpiRow.addView(dpiMinus, weightBtnParams(0, dp(6)));

        Button dpiPlus = makeSmallButton("+20", BG_BTN, TEXT_PRIMARY);
        dpiPlus.setOnClickListener(v -> adjustDpi(20));
        dpiRow.addView(dpiPlus, weightBtnParams(0, dp(6)));

        Button dpiInput = makeSmallButton("输入数值", BG_BTN, ACCENT);
        dpiInput.setOnClickListener(v -> showDpiInputDialog());
        dpiRow.addView(dpiInput, weightBtnParams(0, dp(6)));

        Button dpiReset = makeSmallButton("恢复默认", BG_BTN, WARN_COLOR);
        dpiReset.setOnClickListener(v -> executor.execute(() -> {
            String err = controller.resetWmDensity();
            mainHandler.post(() -> {
                toast(err != null ? err : "已恢复默认 DPI");
                refreshAll();
            });
        }));
        dpiRow.addView(dpiReset, weightBtnParams(0, 0));

        // Custom Commands Card (Collapsible)
        LinearLayout customCard = makeCard();
        addCollapsibleSection(root, "自定义快捷命令（Shizuku · 长按可删除）", customCard, false);

        customCmdContainer = new LinearLayout(this);
        customCmdContainer.setOrientation(LinearLayout.VERTICAL);
        customCard.addView(customCmdContainer);

        Button addCmdBtn = makeSmallButton("+ 添加自定义命令", ACCENT, 0xFF0F172A);
        addCmdBtn.setOnClickListener(v -> showAddCustomCmdDialog());
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.topMargin = dp(8);
        customCard.addView(addCmdBtn, addLp);

        renderCustomCommands();
        setContentView(scroll);
    }

    private View makeToggleRow(ToggleItem item) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(2), 0, dp(2));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(textCol, textLp);

        TextView t = new TextView(this);
        t.setText(item.title);
        t.setTextColor(TEXT_PRIMARY);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTypeface(null, Typeface.BOLD);
        textCol.addView(t);

        TextView s = new TextView(this);
        s.setText(item.subtitle);
        s.setTextColor(TEXT_SECONDARY);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        textCol.addView(s);

        Switch sw = new Switch(this);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isUpdatingUi) return;
            String targetVal = isChecked ? item.onVal : item.offVal;
            executor.execute(() -> {
                String err;
                if ("prop".equals(item.type)) {
                    err = controller.setPropAndPoke(item.key, targetVal);
                } else {
                    err = controller.putSetting(item.type, item.key, targetVal);
                }
                mainHandler.post(() -> {
                    if (err != null) {
                        showErrorDialog(item.title + " 失败", err);
                    }
                    refreshAll();
                });
            });
        });
        item.switchView = sw;
        row.addView(sw);

        row.setOnClickListener(v -> sw.toggle());
        return row;
    }

    private void onShizukuStatusClick() {
        if (!controller.isShizukuAlive()) {
            toast("Shizuku 服务未运行，请先打开 Shizuku App 启动服务");
            return;
        }
        if (!controller.isShizukuGranted()) {
            try {
                Shizuku.requestPermission(REQ_SHIZUKU);
            } catch (Throwable t) {
                toast("请求 Shizuku 权限失败: " + t.getMessage());
            }
        } else {
            toast("Shizuku 已连接并授权");
        }
    }

    private void refreshAll() {
        executor.execute(() -> {
            boolean shizukuAlive = controller.isShizukuAlive();
            boolean shizukuGranted = controller.isShizukuGranted();
            if (shizukuGranted) {
                controller.ensureShizukuAppPermissions();
            }
            boolean hasSecure = controller.hasWriteSecureSettings();

            boolean[] btStates = new boolean[bluetoothToggleItems.size()];
            for (int i = 0; i < bluetoothToggleItems.size(); i++) {
                ToggleItem item = bluetoothToggleItems.get(i);
                String val = controller.getProp(item.key);
                btStates[i] = item.onVal.equalsIgnoreCase(val) || ("true".equals(item.onVal) && "1".equals(val));
            }

            String[] groupVals = new String[propOptionGroups.size()];
            for (int i = 0; i < propOptionGroups.size(); i++) {
                PropOptionGroup g = propOptionGroups.get(i);
                String val = controller.getProp(g.propKey);
                groupVals[i] = val.isEmpty() ? g.defaultValue : val;
            }

            boolean[] states = new boolean[toggleItems.size()];
            for (int i = 0; i < toggleItems.size(); i++) {
                ToggleItem item = toggleItems.get(i);
                if ("prop".equals(item.type)) {
                    String val = controller.getProp(item.key);
                    states[i] = item.onVal.equalsIgnoreCase(val) || ("true".equals(item.onVal) && "1".equals(val));
                } else {
                    String val = controller.getSetting(item.type, item.key, item.offVal);
                    states[i] = item.onVal.equalsIgnoreCase(val) || ("7".equals(item.onVal) && !"0".equals(val));
                }
            }

            float animScale = controller.getAnimationScale();
            int[] dpi = controller.getWmDensity();

            mainHandler.post(() -> {
                isUpdatingUi = true;
                try {
                    if (!shizukuAlive) {
                        shizukuStatusView.setText("● Shizuku: 未运行（点击重试或先启动 Shizuku）");
                        shizukuStatusView.setTextColor(WARN_COLOR);
                    } else if (!shizukuGranted) {
                        shizukuStatusView.setText("● Shizuku: 已运行但未授权（点击此处授权）");
                        shizukuStatusView.setTextColor(WARN_COLOR);
                    } else {
                        shizukuStatusView.setText("● Shizuku: 已连接并授权");
                        shizukuStatusView.setTextColor(OK_COLOR);
                    }

                    if (hasSecure) {
                        adbStatusView.setText("● WRITE_SECURE_SETTINGS: 已授权（可免 Shizuku 改系统设置）");
                        adbStatusView.setTextColor(OK_COLOR);
                        grantSecureBtn.setVisibility(View.GONE);
                    } else {
                        adbStatusView.setText("● WRITE_SECURE_SETTINGS: 未授权（可用 Shizuku 一键授权或 ADB）");
                        adbStatusView.setTextColor(WARN_COLOR);
                        grantSecureBtn.setVisibility(View.VISIBLE);
                    }
                    permBtnRow.setVisibility((shizukuGranted && hasSecure) ? View.GONE : View.VISIBLE);

                    for (int i = 0; i < bluetoothToggleItems.size(); i++) {
                        bluetoothToggleItems.get(i).switchView.setChecked(btStates[i]);
                    }

                    if (!shizukuGranted) {
                        updateBtAudioUi(null, false);
                    }

                    for (int gIdx = 0; gIdx < propOptionGroups.size(); gIdx++) {
                        PropOptionGroup g = propOptionGroups.get(gIdx);
                        String cur = groupVals[gIdx];
                        for (int bIdx = 0; bIdx < g.buttons.size(); bIdx++) {
                            boolean active = g.values[bIdx].equalsIgnoreCase(cur);
                            styleOptionButton(g.buttons.get(bIdx), g.labels[bIdx], active, true);
                        }
                    }

                    for (int i = 0; i < toggleItems.size(); i++) {
                        toggleItems.get(i).switchView.setChecked(states[i]);
                    }

                    for (ScaleButton sb : scaleButtons) {
                        boolean active = Math.abs(animScale - sb.numeric) < 0.05f;
                        styleOptionButton(sb.button, sb.label, active, true);
                    }

                    physicalDpi = dpi[0];
                    currentDpi = dpi[1] > 0 ? dpi[1] : dpi[0];
                    String dpiText = "当前 DPI: " + currentDpi + "  (物理默认: " + physicalDpi + ")";
                    if (dpi[1] > 0) dpiText += " [已自定义]";
                    dpiStatusView.setText(dpiText);
                } finally {
                    isUpdatingUi = false;
                }
            });

            if (shizukuGranted) {
                executor.execute(() -> {
                    JSONObject btState = controller.getBtCodecState();
                    mainHandler.post(() -> {
                        isUpdatingUi = true;
                        try {
                            updateBtAudioUi(btState, true);
                        } finally {
                            isUpdatingUi = false;
                        }
                    });
                });
            }
        });
    }

    private void updateBtAudioUi(JSONObject btState, boolean shizukuGranted) {
        if (!shizukuGranted) {
            btAudioStatusView.setText("● 未授权 Shizuku，无法读取/修改蓝牙音频编解码器");
            btAudioStatusView.setTextColor(WARN_COLOR);
            hdAudioSwitch.setEnabled(false);
            return;
        }
        if (btState == null || !btState.optBoolean("connected", false)) {
            String err = btState != null ? btState.optString("error", "") : "";
            btAudioStatusView.setText(err.isEmpty()
                    ? "● 未连接蓝牙音频设备（请先连接蓝牙耳机后再调节）"
                    : "● " + err);
            btAudioStatusView.setTextColor(WARN_COLOR);
            hdAudioSwitch.setEnabled(false);
            for (BtIntGroup g : btIntGroups) {
                for (int i = 0; i < g.buttons.size(); i++) {
                    styleOptionButton(g.buttons.get(i), g.labels[i], false, false);
                }
            }
            return;
        }

        String devName = btState.optString("deviceName", "蓝牙设备");
        int codec = btState.optInt("codecType", -1);
        currentCodecType = codec;
        String cName = btState.optString("codecName", "");
        discoveredLhdcCodecType = btState.optInt("lhdcCodecType", -1);
        int rate = btState.optInt("sampleRate", 0);
        int bits = btState.optInt("bitsPerSample", 0);
        int chan = btState.optInt("channelMode", 0);
        long spec1 = btState.optLong("codecSpecific1", 0L);
        int opt = btState.optInt("optionalCodecs", -1);

        int curRateMask = btState.optInt("curRateMask", 0);
        int curBitsMask = btState.optInt("curBitsMask", 0);
        int curChanMask = btState.optInt("curChanMask", 0);

        supportedCodecs.clear();
        JSONArray selArr = btState.optJSONArray("selectable");
        if (selArr != null) {
            for (int i = 0; i < selArr.length(); i++) {
                JSONObject o = selArr.optJSONObject(i);
                if (o != null) supportedCodecs.add(o.optInt("codecType", -1));
            }
        }

        String displayCodec = !cName.isEmpty() && !cName.startsWith("Codec(") ? cName : codecName(codec);
        StringBuilder statusLine = new StringBuilder();
        statusLine.append("● 已连接: ").append(devName)
                .append(" | ").append(displayCodec)
                .append(" · ").append(rateName(rate))
                .append(" · ").append(bitsName(bits))
                .append(" · ").append(chanName(chan));
        if (spec1 != 0L) {
            statusLine.append(" · 质量(0x").append(Long.toHexString(spec1).toUpperCase()).append(")");
        }
        btAudioStatusView.setText(statusLine.toString());
        btAudioStatusView.setTextColor(OK_COLOR);

        hdAudioSwitch.setEnabled(opt != -1);
        hdAudioSwitch.setChecked(opt == 1);

        for (BtIntGroup g : btIntGroups) {
            long curVal = -1L;
            if ("codecType".equals(g.fieldName)) curVal = codec;
            else if ("sampleRate".equals(g.fieldName)) curVal = rate;
            else if ("bitsPerSample".equals(g.fieldName)) curVal = bits;
            else if ("channelMode".equals(g.fieldName)) curVal = chan;
            else if ("ldac".equals(g.fieldName)) curVal = spec1;
            else if ("lhdc".equals(g.fieldName)) curVal = (spec1 & 0xFFL);

            for (int i = 0; i < g.buttons.size(); i++) {
                Button btn = g.buttons.get(i);
                long btnVal = g.values[i];
                if (btnVal == -888 && discoveredLhdcCodecType >= 0) btnVal = discoveredLhdcCodecType;

                boolean supported = true;
                if ("codecType".equals(g.fieldName)) {
                    if (btnVal != -999 && !supportedCodecs.isEmpty()) {
                        supported = supportedCodecs.contains((int) btnVal);
                    }
                } else if ("sampleRate".equals(g.fieldName)) {
                    if (btnVal != BluetoothCodecConfig.SAMPLE_RATE_NONE && curRateMask != 0) {
                        supported = (curRateMask & (int) btnVal) != 0;
                    }
                } else if ("bitsPerSample".equals(g.fieldName)) {
                    if (btnVal != BluetoothCodecConfig.BITS_PER_SAMPLE_NONE && curBitsMask != 0) {
                        supported = (curBitsMask & (int) btnVal) != 0;
                    }
                } else if ("channelMode".equals(g.fieldName)) {
                    if (btnVal != BluetoothCodecConfig.CHANNEL_MODE_NONE && curChanMask != 0) {
                        supported = (curChanMask & (int) btnVal) != 0;
                    }
                } else if ("ldac".equals(g.fieldName)) {
                    supported = (codec == BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC);
                } else if ("lhdc".equals(g.fieldName)) {
                    supported = (discoveredLhdcCodecType >= 0 && codec == discoveredLhdcCodecType);
                }

                boolean active = supported && (btnVal == curVal);
                styleOptionButton(btn, g.labels[i], active, supported);
            }
        }
    }

    private void applyHiResPreset(int sampleRate, long specific1, String label) {
        executor.execute(() -> {
            int targetCodec = currentCodecType;
            if (targetCodec == BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC
                    || targetCodec == BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC
                    || targetCodec < 0) {
                if (discoveredLhdcCodecType >= 0 && supportedCodecs.contains(discoveredLhdcCodecType)) {
                    targetCodec = discoveredLhdcCodecType;
                } else if (supportedCodecs.contains(BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC)) {
                    targetCodec = BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC;
                }
            }
            long specToApply = (discoveredLhdcCodecType >= 0 && targetCodec == discoveredLhdcCodecType) ? specific1 : -1L;
            boolean switching = (targetCodec != currentCodecType);
            String err = controller.setBtCodecPreference(
                    targetCodec,
                    sampleRate,
                    BluetoothCodecConfig.BITS_PER_SAMPLE_24,
                    BluetoothCodecConfig.CHANNEL_MODE_STEREO,
                    specToApply,
                    false
            );
            if (err == null) {
                try { Thread.sleep(450); } catch (InterruptedException ignored) {}
                if (switching && specToApply != -1L) {
                    controller.setBtCodecPreference(
                            targetCodec,
                            sampleRate,
                            BluetoothCodecConfig.BITS_PER_SAMPLE_24,
                            BluetoothCodecConfig.CHANNEL_MODE_STEREO,
                            specToApply,
                            false
                    );
                    try { Thread.sleep(400); } catch (InterruptedException ignored) {}
                }
            }
            mainHandler.post(() -> {
                if (err != null) showErrorDialog("预设应用失败", err);
                else toast("已应用高解析预设: " + label);
                refreshAll();
            });
        });
    }

    private void requestAddQuickTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                StatusBarManager sbm = getSystemService(StatusBarManager.class);
                if (sbm != null) {
                    sbm.requestAddTileService(
                            new ComponentName(this, LhdcHiResTileService.class),
                            "LHDC 192k",
                            Icon.createWithResource(this, R.drawable.ic_tile_hires),
                            executor,
                            resultCode -> mainHandler.post(() -> {
                                if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                    toast("已添加到下拉控制中心");
                                } else if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                    toast("控制中心里已有该快捷按钮");
                                }
                            })
                    );
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("添加下拉快捷按钮")
                .setMessage("请下拉手机控制中心，点击右上角「编辑（铅笔图标）」，在底部未添加按钮中找到「LHDC 192k」拖上去即可。")
                .setPositiveButton("确定", null)
                .show();
    }

    private static String chanName(int c) {
        if (c == BluetoothCodecConfig.CHANNEL_MODE_MONO) return "单声道";
        if (c == BluetoothCodecConfig.CHANNEL_MODE_STEREO) return "立体声";
        return "默认声道";
    }

    private void addCollapsibleSection(LinearLayout root, String titleText, LinearLayout card, boolean defaultExpanded) {
        final TextView header = makeSectionTitle((defaultExpanded ? "▾ " : "▸ ") + titleText);
        card.setVisibility(defaultExpanded ? View.VISIBLE : View.GONE);
        header.setOnClickListener(v -> {
            boolean show = card.getVisibility() != View.VISIBLE;
            card.setVisibility(show ? View.VISIBLE : View.GONE);
            header.setText((show ? "▾ " : "▸ ") + titleText);
        });
        root.addView(header);
        root.addView(card, cardParams());
    }

    private static String codecName(int c) {
        if (c == BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC) return "SBC";
        if (c == BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC) return "AAC";
        if (c == BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX) return "aptX";
        if (c == BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD) return "aptX HD";
        if (c == BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC) return "LDAC";
        if (c == BluetoothCodecConfig.SOURCE_CODEC_TYPE_LC3) return "LC3";
        if (c == BluetoothCodecConfig.SOURCE_CODEC_TYPE_OPUS) return "Opus";
        return "Codec(" + c + ")";
    }

    private static String rateName(int r) {
        if (r == BluetoothCodecConfig.SAMPLE_RATE_44100) return "44.1kHz";
        if (r == BluetoothCodecConfig.SAMPLE_RATE_48000) return "48kHz";
        if (r == BluetoothCodecConfig.SAMPLE_RATE_88200) return "88.2kHz";
        if (r == BluetoothCodecConfig.SAMPLE_RATE_96000) return "96kHz";
        if (r == BluetoothCodecConfig.SAMPLE_RATE_176400) return "176.4kHz";
        if (r == BluetoothCodecConfig.SAMPLE_RATE_192000) return "192kHz";
        return "默认采样率";
    }

    private static String bitsName(int b) {
        if (b == BluetoothCodecConfig.BITS_PER_SAMPLE_16) return "16bit";
        if (b == BluetoothCodecConfig.BITS_PER_SAMPLE_24) return "24bit";
        if (b == BluetoothCodecConfig.BITS_PER_SAMPLE_32) return "32bit";
        return "默认位深";
    }

    private void adjustDpi(int delta) {
        int base = currentDpi > 0 ? currentDpi : getResources().getDisplayMetrics().densityDpi;
        int target = Math.max(120, Math.min(960, base + delta));
        executor.execute(() -> {
            String err = controller.setWmDensity(target);
            mainHandler.post(() -> {
                toast(err != null ? err : "DPI 已设为 " + target);
                refreshAll();
            });
        });
    }

    private void showDpiInputDialog() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("例如 420");
        if (currentDpi > 0) input.setText(String.valueOf(currentDpi));

        new AlertDialog.Builder(this)
                .setTitle("设置屏幕 DPI")
                .setView(input)
                .setPositiveButton("确定", (d, w) -> {
                    try {
                        int val = Integer.parseInt(input.getText().toString().trim());
                        if (val < 120 || val > 960) {
                            toast("请输入 120 ~ 960 之间的数值");
                            return;
                        }
                        executor.execute(() -> {
                            String err = controller.setWmDensity(val);
                            mainHandler.post(() -> {
                                toast(err != null ? err : "DPI 已设为 " + val);
                                refreshAll();
                            });
                        });
                    } catch (Throwable t) {
                        toast("无效的数字");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private List<CustomCmd> loadCustomCmds() {
        SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String raw = sp.getString(KEY_CUSTOM_CMDS, null);
        List<CustomCmd> list = new ArrayList<>();
        if (raw == null) {
            list.add(new CustomCmd("查看当前前台 Activity", "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -n 3"));
            list.add(new CustomCmd("开启深色模式", "cmd uimode night yes"));
            list.add(new CustomCmd("关闭深色模式", "cmd uimode night no"));
            saveCustomCmds(list);
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new CustomCmd(o.getString("name"), o.getString("cmd")));
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    private void saveCustomCmds(List<CustomCmd> list) {
        JSONArray arr = new JSONArray();
        for (CustomCmd c : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("name", c.name);
                o.put("cmd", c.cmd);
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_CUSTOM_CMDS, arr.toString()).apply();
    }

    private void renderCustomCommands() {
        customCmdContainer.removeAllViews();
        List<CustomCmd> list = loadCustomCmds();
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            final CustomCmd item = list.get(i);
            Button btn = makeSmallButton(item.name + "\n" + item.cmd, BG_BTN, TEXT_PRIMARY);
            btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            btn.setPadding(dp(12), dp(10), dp(12), dp(10));
            btn.setOnClickListener(v -> executor.execute(() -> {
                DevController.ShellResult res = controller.runShizukuShell(item.cmd);
                mainHandler.post(() -> {
                    String msg = res.isSuccess()
                            ? (res.output.isEmpty() ? "执行成功" : res.output)
                            : ("执行失败 (code=" + res.exitCode + ")\n" + res.error);
                    if (msg.length() > 80 || msg.contains("\n")) {
                        new AlertDialog.Builder(this)
                                .setTitle(item.name)
                                .setMessage(msg)
                                .setPositiveButton("确定", null)
                                .show();
                    } else {
                        toast(msg);
                    }
                });
            }));
            btn.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle("删除命令")
                        .setMessage("确定删除「" + item.name + "」？")
                        .setPositiveButton("删除", (d, w) -> {
                            List<CustomCmd> updated = loadCustomCmds();
                            if (idx < updated.size()) {
                                updated.remove(idx);
                                saveCustomCmds(updated);
                                renderCustomCommands();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            customCmdContainer.addView(btn, lp);
        }
    }

    private void showAddCustomCmdDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);

        EditText nameEt = new EditText(this);
        nameEt.setHint("按钮名称（如：关闭动画）");
        box.addView(nameEt);

        EditText cmdEt = new EditText(this);
        cmdEt.setHint("Shell 命令（如：settings put global ...）");
        box.addView(cmdEt);

        new AlertDialog.Builder(this)
                .setTitle("添加自定义快捷命令")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String n = nameEt.getText().toString().trim();
                    String c = cmdEt.getText().toString().trim();
                    if (n.isEmpty() || c.isEmpty()) {
                        toast("名称和命令不能为空");
                        return;
                    }
                    List<CustomCmd> list = loadCustomCmds();
                    list.add(new CustomCmd(n, c));
                    saveCustomCmds(list);
                    renderCustomCommands();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(ACCENT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(dp(4), dp(14), 0, dp(6));
        return tv;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(14);
        card.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_CARD);
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        return card;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        return lp;
    }

    private Button makeSmallButton(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setPadding(dp(8), dp(8), dp(8), dp(8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        styleButton(b, bgColor, textColor);
        return b;
    }

    private void styleOptionButton(Button b, String baseLabel, boolean active, boolean supported) {
        b.setEnabled(supported);
        b.setAlpha(supported ? 1.0f : 0.32f);
        b.setText(active ? ("✓ " + baseLabel) : baseLabel);
        b.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? BG_ACTIVE : BG_BTN);
        bg.setCornerRadius(dp(10));
        if (active) {
            bg.setStroke(dp(2), ACCENT);
        }
        b.setBackground(bg);
        b.setTextColor(active ? TEXT_PRIMARY : (supported ? TEXT_PRIMARY : TEXT_SECONDARY));
    }

    private void styleButton(Button b, int bgColor, int textColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        b.setTextColor(textColor);
    }

    private LinearLayout.LayoutParams weightBtnParams(int left, int right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = left;
        lp.rightMargin = right;
        return lp;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void showErrorDialog(String title, String msg) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("确定", null)
                .show();
    }
}
