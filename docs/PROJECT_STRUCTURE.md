# 项目结构

06Life 是独立的安卓 CarLife 接收端工程。源码、构建工具、安装包和本地验证资料集中在项目根目录，所有相对路径均以该目录为基准。

| 路径 | 内容 | 纳入源码版本管理 |
| --- | --- | --- |
| `src/main/` | 安卓界面、无线协议、媒体、触控与 E01 仪表实现 | 是 |
| `src/desktop/` | 电脑模拟来源端与蓝牙测试助手 | 是 |
| `src/kernelsu/lan_guard/` | 小米来源手机局域网助手模块 | 是 |
| `tests/` | 协议、回环网络、仪表绘制与桌面工具回归 | 是 |
| `scripts/` | 构建、测试工具启动入口 | 是 |
| `project.json` | 版本、包名、API 范围与调试渠道 | 是 |
| `tooling/` | 依赖锁、签名工具源码和编译头文件 | 是，缓存除外 |
| `tooling/cache/` | 已校验的构建依赖 | 否 |
| `docs/` | 使用、开发与验证范围说明 | 是 |
| `build/` | 编译产物、离线结果与设备验证概要 | 否 |
| `dist/` | 交付包、回退包和 SHA-256 | 否 |
| `validation/` | 设备日志、截图及本地诊断资料 | 否 |
| `research/` | 外部项目、安装包与分析归档 | 否 |
| `.local/` | 签名、工具链配置、独立 JDK 和修改前备份 | 否 |

## 构建与检查

在项目根目录执行：

```sh
python3 scripts/build.py --offline
python3 tests/run.py
```

首次获取固定依赖时去掉 `--offline`。构建输出位于 `dist/`，不会自动安装或操作设备。`单手机测试.command` 从自身所在目录启动电脑模拟来源端。

Java 需要完整 JDK 17，可通过 `SIXLIFE_JAVA_HOME`、`JAVA_HOME` 或 `.local/toolchain.json` 指定。本地配置支持绝对路径，也支持相对项目根目录的路径，例如：

```json
{
  "java_home": ".local/jdk/jdk-17.0.17+10/Contents/Home"
}
```

配置相对路径并将 JDK 保存在本项目内，可随整个项目文件夹一起移动。构建不依赖其他桌面工程的文件。

## 横屏界面

`DashboardView` 负责首页，`CarUi` 提供共用原生控件，`MainActivity` 绑定连接动作与分栏设置。`core/HomeActions` 定义各连接阶段允许的操作，供本机回归检查。`scripts/preview_ui.py` 可生成设计预览；预览不启动 Android 运行环境。

应用图标在 `src/main/res/mipmap-anydpi-v21/`、`mipmap-anydpi-v26/`、`mipmap-anydpi-v33/` 和 `drawable/ic_launcher_*.xml` 中维护；`scripts/export_icon.py` 导出 SVG 与裁切预览。

## 本地资料

设备验证资料按日期和测试主题放入 `validation/`；外部软件研究资料放入 `research/`。原始设备资料和研究归档不混入正式源码或公开文档，公开说明仅记录功能与验证范围。

保留 `.local/test-signing.p12` 和 `dist/` 中的回退安装包，以便继续覆盖安装及恢复旧版本。清理临时产物前先区分可重新生成的构建文件、原始设备证据和签名材料。
