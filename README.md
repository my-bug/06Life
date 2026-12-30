<p align="center">
  <img src="docs/preview/icon.svg" width="88" height="88" alt="06Life 应用图标">
</p>

<h1 align="center">06Life</h1>

<p align="center">
  Android 车机与平板上的无线 CarLife 接收端<br>
  把手机导航和音乐带到中控，在 E01 仪表上查看下一次转向和正在播放的歌曲。
</p>

<p align="center">
  <a href="https://github.com/my-bug/06Life/releases/tag/v0.2.29"><strong>下载 0.2.29 测试版</strong></a> ·
  <a href="CHANGELOG.md">更新说明</a> ·
  <a href="#快速连接">快速连接</a> ·
  <a href="#仪表主题">仪表主题</a> ·
  <a href="docs/USAGE.md">使用指南</a> ·
  <a href="docs/BUILD.md">构建说明</a>
</p>

![E01 仪表合成示意，顶部保留原厂路口卡片，湖畔晚风居中，歌曲信息在右侧](docs/preview/cluster.png)

<p align="center">
  E01 仪表合成示意 · 湖畔晚风 · <a href="docs/preview/lakeside-loop.gif">查看静音循环动画</a>
</p>

## 适用设备

将 06Life 安装在**接收画面的车机或平板**上。手机使用已有的无线 CarLife 功能，可以是独立应用，也可以是系统车联中的 CarLife 通道。

| 接收设备 | 可用功能 |
| --- | --- |
| Android 5.1 及以上车机、平板 | 同一局域网自动发现手机、全屏投屏、触控回传、音乐和导航播报 |
| 支持蓝牙 HID Device 的 Android 9 及以上设备 | 可开启「保持蓝牙连接」，供要求预先连接蓝牙的手机使用 |
| E01 · BX11QJ · Android 5.1 | 匹配后启用原车蓝牙、5 GHz 热点入口、方向盘按键映射、仪表投屏和原厂路口卡片 |

手机端需支持无线 CarLife 并允许当前接收端连接。06Life 使用公开示例调试渠道，部分手机会拒绝未授权车机。当前仅支持无线连接，语音输入使用手机麦克风，E01 通话由原车蓝牙处理。

## 快速连接

1. 停车后从 [GitHub Releases](https://github.com/my-bug/06Life/releases) 下载 `universal.apk` 结尾的安装包，安装到接收设备。
2. **E01** 先让手机连接原车蓝牙，再加入车机热点。**通用安卓** 让两端加入同一 Wi-Fi，或让手机加入平板热点。如果手机的连接按钮呈灰色，先检查蓝牙要求。
3. 打开 06Life，确认首页显示「自动连接已开启」。在手机的 CarLife 无线连接页点「开始连接」。发现多台手机时，在接收端选择目标。
4. 如果没有自动接入，在「手动连接」填写**手机的局域网 IP**。手机连接车机热点时，应填写分给手机的地址。

| 等待手机连接 | 连接设置 |
| :---: | :---: |
| [![06Life 横屏首页预览](docs/preview/home.png)](docs/preview/home.png) | [![自动连接和后台等待设置预览](docs/preview/connection.png)](docs/preview/connection.png) |

以上为横屏布局预览。进入投屏后首页自动隐藏。使用手机端「返回车机」可以回到首页并保持连接，点「返回投屏」继续。

### 画面、声音与按键

- **画面**　向手机请求 1920 × 720，默认 30 fps，可选 60 fps。实际画面比例、帧率和双指缩放能力取决于来源手机、触摸屏及接收端解码性能。
- **声音**　音乐、导航和语音通过系统媒体流播放。导航播报时降低音乐音量，结束后恢复。
- **方向盘**　在「设置 → 显示与按键 → 方向盘按键映射」分配换曲、播放、语音及常用页面快捷操作。

## 仪表主题

匹配 E01 后，进入 **设置 → 显示与按键 → 仪表导航**，开启「仪表投屏」并选择主题。新安装默认关闭仪表投屏，连接期间可直接切换主题。

下图由应用的仪表绘制代码离线生成，歌曲和封面为示例。车速、转速、路口卡片和底部读数由原车叠加，完整布局见页首。路口指引需要手机提供相应数据。

### 山海之间

默认主题。湖面上的光点跟随播放进度移动，唤醒手机语音助手时切换为水波效果。

![山海之间，晨雾、远山与湖面音乐进度](docs/preview/shanhai.png)

### 噜途日记 · 草原兜风

从睡醒挥手到开车兜风，音乐播放、暂停和语音唤醒会触发不同动作。等候动画根据路口指引的更新间隔估算，不能用于判断车速或红绿灯。

![草原兜风，播放音乐时的耳机与摇头动作](docs/preview/prairie.png)

### 湖畔晚风

湖边的双人舞独立循环，每轮约 9.4 秒。动画没有背景音乐，暂停手机音乐后仍会继续。右侧封面、歌名和下方进度跟随手机更新。

[![湖畔晚风，点击查看带原车控件的静音循环示意](docs/preview/lakeside.png)](docs/preview/lakeside-loop.gif)

## 文档与开发

| 需求 | 入口 |
| --- | --- |
| 连接与设置 | [使用指南](docs/USAGE.md) · [一加无线连接](docs/一加无线连接.md) · [蓝牙引导](docs/蓝牙引导.md) |
| 测试与诊断 | [双手机](docs/双手机测试.md) · [手机与电脑](docs/单手机测试.md) · [E01 实车](docs/E01_TEST.md) |
| 实现与兼容范围 | [项目结构](docs/PROJECT_STRUCTURE.md) · [协议覆盖](docs/PROTOCOL_COVERAGE.md) · [验证记录](docs/VALIDATION.md) |

构建环境为 macOS、Python 3.11+ 和 JDK 17。在仓库根目录执行以下命令。

```sh
python3 scripts/build.py
python3 tests/run.py
```

首次构建按 [工具锁](tooling/lock.json) 下载并校验依赖，缓存齐全后可加 `--offline`。安装包输出到 `dist/`。本地构建生成独立测试签名，覆盖安装需要相同签名。详见[构建说明](docs/BUILD.md)。

离线回归覆盖协议、回环连接和仪表绘制。湖畔晚风在实车上的流畅度、色彩和资源占用仍待验证。

## 许可与致谢

06Life 是独立实验项目，源码采用 [Apache License 2.0](LICENSE)。CarLife 协议实现参考[百度早期开源代码存档](https://github.com/674809/carlife/tree/f9522db31a5244b89a2f3f555b2e0ad882b48674)。第三方商标、角色与素材的权利归各自权利人所有。详见[第三方说明](NOTICE.md)。
