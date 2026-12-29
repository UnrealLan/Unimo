# Nimo Scaffold 开发约定

这是从 NimoGo 提取的单模块 Android/Kotlin 脚手架。保留离线连接、设备状态、显示和输入，手机调试页与问候示例可替换。以本仓库为根目录工作。先看 [运行说明](README.md)，再按需查 [接入示例、排障和中文提示词](docs/AI_DEVELOPMENT.md)。

## 从哪里改

源码根目录为 `app/src/main/java/io/github/yingdu/`。

- 手机页面从 `sample/DebugPage.kt` 和 `sample/DebugState.kt` 开始。在 `MainActivity.kt` 接按钮、权限和服务生命周期。
- 眼镜功能放在 `features/`，参考 `HelloGlasses.kt` 里的文字和测试图。实现 `api/GlassesApp.kt` 中的 `GlassesApp`，复用现有 `AppHost`。纯手机功能无需创建眼镜应用。
- 设备命令、快照、监听器和错误见 `api/GlassesSession.kt`。通过 `GlassesService.LocalBinder.session` 使用会话。业务代码不要另建 GATT、发送协议帧或接管重连。

## 保持连接行为可预测

- 主线程调用会话和处理回调。启动只绑定，用户从系统已配对的经典蓝牙设备中手选连接。等 `snapshot.ready` 再发内容。处理 `Result` 失败和异步 `onError`，未知电量保留为 `null`。
- 只让当前功能处理输入。在 `onClose` 取消任务。沿用 `MainActivity.detach` 移除监听、标记不可见并关闭宿主，随后解绑。普通退页保留连接，完全退出才用 `shutdown()`。
- 修改 `NimoProtocol.kt`、`NimoClient.kt` 或 `GlassesService.kt` 时，核对帧格式、RX 订阅、双镜腿互联、校时 ACK、初始化、队列及释放顺序。固件 NAV 页承载图片，主页拉取仍需应答。详见开发指南。
- 默认沿用 Android 平台和 Kotlin 标准库。确有需求才增加依赖、权限、外部服务或启用音频，说明用途、数据流和关闭方式。日志避免设备标识、用户正文和音频。保留 `LICENSE`、`NOTICE` 及字体许可。

## 交付前

1. 设备接口变更同步修改 KDoc、服务实现、测试替身、示例、相关测试、[接口文档](docs/api.md) 和开发指南。运行方式或能力变化时更新 README。
2. 使用 JDK 17、Android SDK Platform 36、Build Tools 35.0.0，在仓库根执行 `./gradlew :app:assembleDebug :app:testDebugUnitTest` 和 `git diff --check`。检查新增文件及改动范围。
3. 报告实际执行的命令与结果，分开记录 JVM 模拟、手机运行和真机眼镜观察。未测项说明原因及复测步骤。请求已受理不能证明眼镜已显示。
