# 构建与维护

06Life 的正式实现位于 `src/main/`，电脑测试助手位于 `src/desktop/`，版本、API 范围和调试渠道由 `project.json` 管理。所有命令在本项目根目录执行。

## 构建

环境为 macOS、Python 3.11+、JDK 17。依赖来源、版本和 SHA-256 固定在 `tooling/lock.json`；已缓存时无需网络。

```sh
python3 scripts/build.py --offline
python3 tests/run.py
```

首轮下载去掉 `--offline`。构建会编译 API 22 源码、生成 DEX、打包资源、执行 v1/v2/v3 签名并检查 APK 内容。输出为 `dist/06Life-<版本>-universal.apk` 和校验文件；过程与离线测试均不操作 Android 设备。核验信息见 `build/audit.json`，协议回归见 `build/tests/result.json`，辅助蓝牙生命周期回归见 `build/tests/hid/result.json`。

Java 路径按 `SIXLIFE_JAVA_HOME`、兼容变量 `SIXCAST_JAVA_HOME`、`JAVA_HOME` 与本地配置查找。`.local/toolchain.json` 可使用相对本项目根目录的路径，独立 JDK 位于 `.local/jdk/`。不引用其他桌面工程的文件。

## KernelSU 局域网助手

模块源码位于 `src/kernelsu/lan_guard/`，版本与受支持系统指纹由 `project.json` 的 `kernelsu_lan_module` 管理。构建只需要 Python，不下载运行文件，不操作手机：

```sh
python3 scripts/build_lan_module.py
python3 tests/kernelsu_module_test.py
```

输出为 `dist/06Life-LAN-Helper-0.1.0-KernelSU.zip` 及 SHA-256 校验文件。ZIP 使用固定时间戳和排序，可重复构建。设备上的 KernelSU 提供 BusyBox，系统提供 `bpftool`；安装与运行均检查兼容条件。

模块维护 `local_net_uid_host_allowlist_map` 中的应用规则，按包名获取用户 0 的 UID。以本次启动标识和网络规则表标识记录自身添加的规则，在停用、卸载和 UID 变化时撤销，保留已有外部规则。规则变更后刷新局域网判定缓存；不修改共享 UID 权限位图。主循环通过文件锁保证单实例，模块被停用或移除时退出。

## 身份与命名

从 0.2.0 起，目录、应用标题、协议可见名称、日志标签和新 APK 文件名统一为 **06Life**。`com.sixcast.receiver`、既有组件名、偏好存储键和签名别名保留用于覆盖升级；不因品牌调整清空用户设置。新品牌由 `project.json` 生成到 `BuildConfig.APP_NAME`。

`.local/test-signing.p12` 是本地测试签名，必须备份。历史 06Cast 回退 APK 保持原名与原内容。当前构建生成本地测试包，不包含正式发布签名流程。

## 实现分层

- `LifeRuntime`：应用级连接、自动发现、媒体会话与网络保持；只保存应用上下文和可释放的显示绑定，显示窗口单独附着。
- `ProjectionService`：活动投屏、后台等待和辅助蓝牙的前台服务；退出释放。
- `MainActivity`：投屏窗口、横屏设置、测试工具和界面操作绑定。界面离开不关闭媒体会话；3.2 可独立暂停视频，重新显示时等待新 IDR。
- `DashboardView` / `CarUi`：横屏双栏首页、固定操作区与 API 22 原生控件；`core/HomeActions` 统一连接状态对应的按钮和动作。
- `core/VideoFrameRate`：独立的 30 / 60 fps 偏好、手机声明帧率校验及缺失时间戳间隔。
- `LifeLog`：开机入口与会话共用日志写入器；异步清空历史文件，清理旧写入队列并保留请求清空后产生的记录。
- `VideoOutput` / `VideoSink`：解码输入、输出分线程。E01 AVC 30／60 帧可直出，窗口变更按关键帧恢复，解码失败时回落到 OpenGL。OpenGL 输出窗口可分离，MTK 低延迟配置失败可回到标准配置。
- `MediaArtwork`：在有界后台队列缩小歌曲封面，过期结果不覆盖当前歌曲。
- `core/VideoVisibility`、`SourceClockSync`、`SourceDisplayState`：后台视频显隐防抖、来源时间戳诊断及手机窗口几何校验。
- `AudioSink`：音乐、导航与语音按各自 PCM 格式播放，经统一媒体流输出并共享焦点，跟踪实际播报尾音，在 FEED_END 后经对应媒体通道返回 DONE；`AacDecoder` 通过 MediaCodec 解码 ADTS AAC-LC；E01 通话状态由原车接口读取。
- `E01Hardware`：精确车型判断后的原车蓝牙、已有热点、方向盘 RPC／语音广播和播放键适配；缺少接口时记录降级原因。
- `core/`：协议、加密、自动连接、按键和音频策略，供 JVM 测试。

## 检查与记录

修改正式源码后，通过 `python3 tests/run.py` 复核再打包。协议回环覆盖明文和加密六通道、1.0／3.2 版本与身份时序、三路音频交错、播报应答、反向心跳、媒体状态、实时帧率、触控、按键和恢复。音频回归使用正式 `AudioSink`，模拟短提示音、切歌、语音打断导航、原车通话和静音恢复；视频与辅助蓝牙也使用正式实现和系统接口替身。日志回归覆盖并发写入、轮换删除和失败重试。离线结果记入 `VALIDATION.md`，E01 实际扬声器、方向盘、倒车与休眠状态按 `E01_TEST.md` 单独记录。

`src/`、`tests/`、`scripts/`、工具锁、配置、说明和许可证纳入源码管理。密钥、依赖缓存、构建产物、设备日志、截图和外部研究资料由 `.gitignore` 排除。提交说明应写清行为变化及已完成的验证，保留用户资料和回退文件。

## 界面预览

`python3 scripts/preview_ui.py` 生成 `build/ui-preview/index.html`，用于核对横屏布局、配色和按钮位置。配色与版本从正式源码读取；预览使用 HTML 模拟原生布局，不是 Android 运行截图，也不能替代设备上的字体、触控和弹窗验证。

## 应用图标

清单引用 `@mipmap/ic_launcher`。`mipmap-anydpi-v21/` 保存旧版安卓使用的完整矢量图标，`mipmap-anydpi-v26/` 组合前景与背景，`mipmap-anydpi-v33/` 增加单色层。共用资源位于 `drawable/ic_launcher_*.xml`；前景按 [Android 自适应图标规范](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive) 留出裁切空间。

`python3 scripts/export_icon.py` 从正式图标路径生成 `dist/06Life-icon.svg` 和 `build/icon-preview/`，可核对常规、圆形与单色效果。图标中的字样已经转换为轮廓，构建无需字体。
