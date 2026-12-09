# 开发者快捷开关 (DevQuick)

一款专为 Android（已在 Android 15 / iQOO 15 OriginOS 实测）打造的轻量级开发者选项快捷控制 APP，主打**蓝牙音频编码 / 采样率 / LHDC·LDAC 播放质量一键调节**与**下拉控制中心快捷磁贴**，无需每次繁琐进入系统开发者选项。

## 核心功能

### 1. 下拉控制中心快捷磁贴（Quick Settings Tile）
- 磁贴名称：**`LHDC 192k`**（闪电图标）
- **一键切换**：在控制中心点一下即可直接设为 **LHDC + 192kHz + 24bit + 立体声 + 1000k 高清**；再次点击恢复系统默认编码。
- **一键添加**：APP 内置「添加到下拉控制中心」按钮（Android 13+ 直接呼出系统添加弹窗）。

### 2. 蓝牙音频编码与采样率控制（需连接蓝牙耳机 + Shizuku）
- **HD 音频开关**（可选编解码器 `setOptionalCodecsEnabled`）
- **一键高解析预设**：`96k / 24bit`、`192k · 1000k`、`恢复默认`
- **编解码器**：默认 / SBC / AAC / aptX / aptX HD / LDAC / LHDC（自动识别机身与耳机 LHDC 编码 ID）
- **采样率**：默认 / 44.1k / 48k / 88.2k / 96k / 192k
- **每样本位数**：默认 / 16 bit / 24 bit / 32 bit
- **声道模式**：默认 / 单声道 / 立体声
- **LDAC 播放质量**：990k 音质 / 660k 均衡 / 330k 连接 / 自适应
- **LHDC 播放质量**：256k 低延迟 / 400k 连接 / 500k 均衡 / 900k 音质 / 1000k 高清 / 自适应
- **能力自动灰显**：根据当前连接设备的 `getCodecsSelectableCapabilities()` 自动灰显并禁用不支持的编码、采样率、位深与声道。

### 3. 其他蓝牙与常用开发者选项（可折叠分组）
- **蓝牙开发者参数**：停用绝对音量、停用 A2DP 硬件卸载、显示无名称蓝牙设备、HCI 信息收集日志、AVRCP 版本、MAP 版本、可连接设备数量上限、一键重启蓝牙、查看当前蓝牙编码信息。
- **动画缩放**：`0x` / `0.5x` / `1.0x` / `2.0x` 一键同步三项动画缩放。
- **常用开关**：USB 调试、无线调试、显示点按操作反馈、指针位置、充电时保持唤醒、不保留活动、强制活动可调整大小、显示布局边界、GPU 渲染模式分析。
- **屏幕 DPI（`wm density`）** 与 **自定义 Shizuku 快捷命令**。

## 权限说明（Shizuku + ADB 双模式）

1. **Shizuku（推荐，无需 Root）**：
   - 启动 Shizuku 后打开本 APP，点击顶部状态栏授予 Shizuku 权限即可。
   - 蓝牙音频编码/采样率/LDAC/LHDC、`wm density`、系统属性与自定义命令需要 Shizuku；APP 也会自动通过 Shizuku 补全 `WRITE_SECURE_SETTINGS`、`WRITE_SETTINGS` 与 `BLUETOOTH_CONNECT`。
2. **ADB 一次性授权（仅 `Settings` 类开关）**：
   ```bash
   adb shell pm grant com.devquick.toggles android.permission.WRITE_SECURE_SETTINGS
   ```

## 本地构建（Termux / Linux 工具链）

项目不依赖 Gradle，使用 `aapt2` + `javac` + `d8` + `apksigner` 直接编译打包（`libs/` 包含 Shizuku SDK 13.1.5 与 LSPosed HiddenApiBypass 6.2）：

```bash
bash build.sh
```

输出已签名安装包位于 `build/DevQuick.apk`。
