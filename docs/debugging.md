# 真机调试与常见问题

[返回入门](../README.md) · [会话与错误码](api.md) · [替换示例](development.md)

## 先检查平台与权限

这是 Android 手机应用。系统需有蓝牙适配器、已经配对的眼镜和可用的经典蓝牙 GATT 通道。没有 iOS 客户端，也没有应用内扫描、配对或固件更新入口。模拟器和 JVM 测试无法确认真机互联、双眼显示或手势。不同固件的回报可能不同。

以 [AndroidManifest.xml](../app/src/main/AndroidManifest.xml) 和 [MainActivity.kt](../app/src/main/java/io/github/yingdu/MainActivity.kt) 为准。

| 场景 | 声明与操作 |
| --- | --- |
| Android 8 至 11，API 26–30 | BLUETOOTH 和 BLUETOOTH_ADMIN 仅声明到 API 30。示例直接读取系统配对列表 |
| Android 12 起，API 31+ | 运行时申请 BLUETOOTH_CONNECT。授权后再点选择设备。若不再弹窗，从「应用设置」打开附近设备权限 |
| Android 13 起，API 33+ | POST_NOTIFICATIONS 单独按需申请，用于手机上的连接通知。拒绝后仍可连接，不能只凭通知判断是否运行 |
| 手动建立连接 | 清单声明 FOREGROUND_SERVICE 和 FOREGROUND_SERVICE_CONNECTED_DEVICE，服务类型 connectedDevice。在可见界面发起连接 |
| 不使用的权限 | 无蓝牙扫描、定位、互联网或手机录音权限。眼镜原始音频来自设备连接，默认关闭 |

## 用 adb 检查安装与服务

安装及启动命令见 [README](../README.md)。下例为 macOS / Linux 终端，按需换安装 ID。多台设备时在每条 adb 命令的 adb 后加 `-s` 和目标手机序列号。

```sh
APP_ID=com.unimo.app
adb devices -l
adb shell pm path "$APP_ID"
adb shell dumpsys activity services "$APP_ID"
adb shell pidof -s "$APP_ID"
```

在手机应用运行期间，可按当前进程查看 Android 日志。进程重启后重新取 PID。按 Ctrl+C 停止。

```sh
APP_PID=$(adb shell pidof -s "$APP_ID" | tr -d '\r')
if [ -n "$APP_PID" ]; then adb logcat --pid="$APP_PID"; fi
```

服务的 `onLog` 当前为空实现，logcat 不提供完整驱动报文。先看「系统设置 › 关于应用 › 日志」与主屏错误提示条。记录只在内存中保留最近 16 条，可点右上角「清空」。排查时记下手机型号、Android 版本、固件、操作顺序、阶段和错误枚举。分享前移除蓝牙地址、设备名称、手机序列号、消息正文和音频内容。

## 真机检查顺序

| 操作 | 观察点 |
| --- | --- |
| 冷启动，暂不选择设备 | 只绑定服务，无自动连接、发文字、发图或开麦 |
| 分别拒绝蓝牙和通知授权 | 蓝牙未授权时不能列设备。通知未授权时仍能手选连接 |
| 关闭蓝牙、无配对、多个设备、其他客户端占用 | 检查错误提示、可手选重试和停止。测试撤权后确认不再通信，重新授权后手动连接 |
| 手机断网并保留蓝牙，选经典蓝牙条目 | 经过连接和握手后就绪，观察至少 60 秒。记录电量、充电和固件回报。检查主页空闲、设置不变、无收音 |
| 发文字，再单击右镜腿 | 查看眼镜问候和页面输入记录。支持该事件时问候更新 |
| 发测试图，轻触后立即切回文字，再退出显示 | 检查双眼文字、方向、边框和四灰阶。前一页的短按不会误触发问候。退出后回主页且连接仍在 |
| 锁屏或切后台再回来 | 原示例显示关闭。检查服务是否保持连接，重绑后状态不回退。快速断开后重建页面再检查一次 |
| 单侧暂时失联后恢复 | 检查两侧互联后只恢复当前画面，已退出的内容不重发 |
| 自然掉线时观察重试 | 记录错误和重试序号。等待时「取消重发」清空示例内容，「断开连接」停止重试 |
| 忘记设备、断开、停止并退出 | 忘记后系统配对仍在，重选时无上次使用标记。主动断开后观察至少 60 秒，重开应用不抢连。停止并退出后检查服务和通知 |
| 可选接口和许可 | 从「开源与隐私」查看归属。另接测试按钮调用 [设备接口](api.md) 时，检查原生弹窗，写设置前记录原值并在测试后恢复。仅在用户同意后测试眼镜开麦，统计回调次数，停止后确认不再增加，不保存音频 |

## 按现象排查

| 现象 | 先做什么 |
| --- | --- |
| 找不到 GlassesService 或 api | 确认是完整脚手架工作目录。只有上游提交或遗漏新增文件的复制品缺少新接口 |
| SDK location not found、找不到 android-36 | 核对 ANDROID_HOME 或项目根目录 local.properties 的 sdk.dir，确认该目录下有 platforms/android-36 和 build-tools/35.0.0 |
| Gradle 启动或下载失败 | 用 `java -version`、`./gradlew --version` 核对 JDK 17 与 Gradle 8.13。首次构建先联网，离线模式需要已有发行包和依赖缓存 |
| adb 找不到或 unauthorized | 安装 Platform Tools，检查 PATH、USB 数据线和手机上的调试授权。多设备时指定目标 |
| 安装签名冲突 | 保留原应用及数据，改用独立的 scaffoldApplicationId 构建并更新启动命令 |
| 列表为空或设备不对 | 在系统蓝牙设置确认已配对，打开蓝牙并重新打开列表。名称提示只用于排序，避开 _BLE |
| 卡在连接或握手 | 断开其他客户端，检查两侧镜腿供电和距离。区分 DISCOVERY、SUBSCRIPTION、TWS_TIMEOUT 和 CLOCK_SYNC |
| 显示「已受理」却没有画面 | 先试短文字，查看 BUSY、丢页或退出事件，退出占用页面再手动发图。核对是否误用 NOTE 状态行或传入 PNG 文件字节 |
| 只有一侧显示或手势无响应 | 等左右镜腿恢复互联，观察事件记录。先点「发文字」打开问候功能。测试图本身不会响应右击更新问候 |
| 切后台后显示消失 | 默认 Activity.onStop 会关闭宿主。回前台重新打开功能。要结束连接请用「断开连接」或「停止并退出」 |
| 移除或替换内置模块后测试编译失败 | 检查 `features/` 与 `regression/AppHostAndStateRegressionTest.kt` 对被删模块的引用并同步更新测试 |

## 只复测本地代码

在工程根目录执行以下命令。报告位于 `app/build/reports/tests/testDebugUnitTest/index.html`。测试覆盖帧处理、点阵字、输入与示例状态等逻辑，不代替上述设备检查。

```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```
