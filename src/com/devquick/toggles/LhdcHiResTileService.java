package com.devquick.toggles;

import android.bluetooth.BluetoothCodecConfig;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LhdcHiResTileService extends TileService {

    private static final long LHDC_QUALITY_1000K = 8L;

    private DevController controller;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        controller = new DevController(this);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        refreshTileState();
    }

    @Override
    public void onClick() {
        super.onClick();
        Tile tile = getQsTile();
        boolean currentlyActive = tile != null && tile.getState() == Tile.STATE_ACTIVE;

        if (tile != null) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            if (Build.VERSION.SDK_INT >= 29) {
                tile.setSubtitle(currentlyActive ? "恢复默认中..." : "切换 192k/1000k...");
            }
            tile.updateTile();
        }

        executor.execute(() -> {
            if (!controller.isShizukuGranted()) {
                mainHandler.post(() -> {
                    Toast.makeText(this, "请先在开发者快捷开关中授权 Shizuku", Toast.LENGTH_SHORT).show();
                    refreshTileState();
                });
                return;
            }

            if (currentlyActive) {
                String err = controller.setBtCodecPreference(-1, -1, -1, -1, -1L, true);
                if (err == null) {
                    try { Thread.sleep(450); } catch (InterruptedException ignored) {}
                }
                mainHandler.post(() -> {
                    Toast.makeText(this, err != null ? err : "已恢复系统默认蓝牙编码", Toast.LENGTH_SHORT).show();
                    refreshTileState();
                });
                return;
            }

            JSONObject state = controller.getBtCodecState();
            if (state == null || !state.optBoolean("connected", false)) {
                mainHandler.post(() -> {
                    Toast.makeText(this, "请先连接支持 LHDC 的蓝牙耳机", Toast.LENGTH_SHORT).show();
                    refreshTileState();
                });
                return;
            }

            int lhdcType = state.optInt("lhdcCodecType", -1);
            if (lhdcType < 0) {
                mainHandler.post(() -> {
                    Toast.makeText(this, "当前耳机未检测到 LHDC 支持", Toast.LENGTH_SHORT).show();
                    refreshTileState();
                });
                return;
            }

            int curCodec = state.optInt("codecType", -1);
            boolean switchingCodec = (curCodec != lhdcType);

            String err = controller.setBtCodecPreference(
                    lhdcType,
                    BluetoothCodecConfig.SAMPLE_RATE_192000,
                    BluetoothCodecConfig.BITS_PER_SAMPLE_24,
                    BluetoothCodecConfig.CHANNEL_MODE_STEREO,
                    LHDC_QUALITY_1000K,
                    false
            );

            if (err == null) {
                try { Thread.sleep(450); } catch (InterruptedException ignored) {}
                // If we just switched from SBC/AAC to LHDC, re-apply 1000k so vendor upper bits are preserved.
                if (switchingCodec) {
                    JSONObject after = controller.getBtCodecState();
                    if (after != null && (after.optLong("codecSpecific1", 0L) & 0xFFL) != LHDC_QUALITY_1000K) {
                        controller.setBtCodecPreference(
                                lhdcType,
                                BluetoothCodecConfig.SAMPLE_RATE_192000,
                                BluetoothCodecConfig.BITS_PER_SAMPLE_24,
                                BluetoothCodecConfig.CHANNEL_MODE_STEREO,
                                LHDC_QUALITY_1000K,
                                false
                        );
                        try { Thread.sleep(400); } catch (InterruptedException ignored) {}
                    }
                }
            }

            final String finalErr = err;
            mainHandler.post(() -> {
                Toast.makeText(this,
                        finalErr != null ? ("切换失败: " + finalErr) : "已切换: LHDC 192k · 24bit · 1000k",
                        Toast.LENGTH_SHORT).show();
                refreshTileState();
            });
        });
    }

    private void refreshTileState() {
        executor.execute(() -> {
            boolean shizukuOk = controller.isShizukuGranted();
            JSONObject state = shizukuOk ? controller.getBtCodecState() : null;

            mainHandler.post(() -> {
                Tile tile = getQsTile();
                if (tile == null) return;

                if (!shizukuOk) {
                    tile.setState(Tile.STATE_INACTIVE);
                    tile.setLabel("LHDC 192k");
                    if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle("需先授权 Shizuku");
                    tile.updateTile();
                    return;
                }

                if (state == null || !state.optBoolean("connected", false)) {
                    tile.setState(Tile.STATE_INACTIVE);
                    tile.setLabel("LHDC 192k");
                    if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle("未连接耳机");
                    tile.updateTile();
                    return;
                }

                int codec = state.optInt("codecType", -1);
                int lhdcType = state.optInt("lhdcCodecType", -1);
                int rate = state.optInt("sampleRate", 0);
                int bits = state.optInt("bitsPerSample", 0);
                long qLow = state.optLong("codecSpecific1", 0L) & 0xFFL;

                boolean isTargetActive = (lhdcType >= 0 && codec == lhdcType)
                        && rate == BluetoothCodecConfig.SAMPLE_RATE_192000
                        && bits == BluetoothCodecConfig.BITS_PER_SAMPLE_24
                        && qLow == LHDC_QUALITY_1000K;

                tile.setState(isTargetActive ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
                tile.setLabel(isTargetActive ? "192k·1000k" : "LHDC 192k");
                if (Build.VERSION.SDK_INT >= 29) {
                    if (isTargetActive) {
                        tile.setSubtitle("LHDC 24bit 已开启");
                    } else {
                        String cName = state.optString("codecName", "蓝牙已连");
                        tile.setSubtitle(cName + " · 点按切最高");
                    }
                }
                tile.updateTile();
            });
        });
    }
}
