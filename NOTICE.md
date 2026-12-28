# 第三方说明

06Life 的新增源码使用 Apache License 2.0。

协议参考来自 `674809/carlife` 的固定提交 `f9522db31a5244b89a2f3f555b2e0ad882b48674`，原文件标注 `Copyright 2017 The Baidu Authors. All Rights Reserved.`，使用 Apache License 2.0。参考范围包括 CarLife 报文头、Protobuf 消息字段、连接端口、功能配置与 RSA/AES 协商流程。

- 来源：<https://github.com/674809/carlife>
- 原源码路径：`CarLife-Android-Vehicle/src/com/baidu/carlifevehicle/`、`CarLife-Vehicle-Lib/LibSource/protobuf/proto/`
- 归档 SHA-256：`a9030470d41c3a3553d2e60f197303a8d82bba4714fc27e9a8dc831976ac4e2c`
- 原协议字段对应的参考说明保留在相关源码文件头。

复合触控的基本字段参考上述固定提交的 `TouchListenerManager.java` 和 `CarlifeTouchActionProto.proto`。双指坐标字段与动作顺序对照 [HeadSwap CarLife 协议记录 §6.1.1](https://github.com/YegorkaPomidorka/headswap/blob/94f8a0a63f89357b0a5a8e3cd6f8f96355464082/docs/carlife-protocol.md)，并与一加适配版 CarLife 的本地协议定义核对。

APK 不包含原车机 APK、百度私有 SDK、其他厂商签名或凭据。使用的调试渠道号来自公开示例，不能视为百度量产授权或认证。

构建工具包括 Google R8、apksig、Android 资源工具，以及仅编译时使用的 Robolectric Android API 22 库。工具版本、公开下载地址和校验值见 `tooling/lock.json`；这些编译工具与标记桩不打入 APK。Android 系统提供运行时的网络、音视频、界面与加密实现。

CarLife 名称及相关商标归其权利人所有。06Life 是独立实验项目。
