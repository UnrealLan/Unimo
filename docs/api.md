# 会话接口与通信流程

[返回入门](../README.md) · [接入示例](development.md) · [真机排查](debugging.md)

调用入口为 [GlassesService.LocalBinder.session](../app/src/main/java/io/github/yingdu/GlassesService.kt)。应用层类型定义在 [GlassesSession.kt](../app/src/main/java/io/github/yingdu/api/GlassesSession.kt) 和 [GlassesApp.kt](../app/src/main/java/io/github/yingdu/api/GlassesApp.kt)，包为 `io.github.yingdu.api`。枚举 `LinkState`、`DisplayPage`、`GlassesInput` 和工具 `Frame`、`NimoMic` 在 `io.github.yingdu`。

**所有会话调用、属性读取、监听回调都在主线程。** 跨线程访问会话会抛出 `IllegalStateException`。异步计算完成后，回主线程重新检查会话和当前功能。多数命令返回 `Result<Unit>`，成功表示本地受理。失败从 `exceptionOrNull()` 取出 `GlassesException.error`。同时订阅异步的 `onError` 和 `onSnapshot`。画面是否真的显示需目视确认。

## 连接如何建立

以下时序和数字描述当前 [NimoClient](../app/src/main/java/io/github/yingdu/NimoClient.kt) 与 [NimoProtocol](../app/src/main/java/io/github/yingdu/NimoProtocol.kt) 的实现，不能据此推断其他固件一定支持相同行为。

| 阶段 | 驱动或服务在做什么 | 应用应做什么 |
| --- | --- | --- |
| 绑定 | 可见 Activity 用 BIND_AUTO_CREATE 绑定本地服务，服务初始化点阵字体及客户端 | 拿到 session 后标记可见并注册监听。重新绑定可能直接拿到已就绪的会话 |
| DISCONNECTED | 空闲或等待重试 | 仅在 retry 为 0 且 disconnecting 为 false 时允许重新选设备 |
| CONNECTING | 手选后启动 connectedDevice 前台服务，检查配对，使用 TRANSPORT_BREDR 直连 GATT，发现服务和 TX/RX，开启 RX 通知 | 显示进度，允许断开。若有 CCCD 描述符就等待写入成功，缺失则继续握手 |
| HANDSHAKING | 等左右镜腿互联（TWS），发手机时间并等确认（ACK）。成功后发送手机类型，查询版本、开关、亮度和位置 | 还不能发送业务内容。GATT 已连接也需等握手 |
| READY | 查询电量，约 2 秒后复校。前台服务还会在系统时间或时区改变以及定时复校时同步时间 | 以 snapshot.ready 为准。允许用户启动功能，设备属性陆续回报 |
| 主动断开 | 取消重试和待发内容，尽量停麦、退页、恢复切页时的临时息屏，释放 GATT 并结束前台服务 | 等待 disconnecting 清除。完全退出时关闭宿主、停止会话并解绑 |

驱动给连接与握手合计设置约 20 秒超时。等 TWS 约 10 秒，校时确认单次约 5 秒，最多尝试 3 次。总超时可能先触发。连接失败时按约 5 秒间隔重试，连续两次被判定无应答会提前停止，每轮至多安排 20 次重连。握手成功重置失败计数。权限或配对失效可能直接停止。重试时 `state` 也可为 `DISCONNECTED`，此时 `retry > 0`。

### 内容发送、回报和恢复

- 文字按指定固件页发送。图片借用 NAV 页。驱动负责进退页、分片和串行 GATT 写入。退出后紧接着发新内容时，驱动为固件预留约 500 毫秒返回主页。队列繁忙时待发画面可合并为最新一份，请按状态变化重绘，勿依赖每一帧必达。
- RX 通知经 `NimoReceiveAssembler` 校验、重组，由 `NimoFrameCodec` 解码，再区分应答和主动上报。损坏或截断的帧可能被丢弃。主页拉取由驱动应答，应用无需实现天气或地图逻辑。
- 链路恢复到 READY 或就绪后两侧镜腿重新互联时，服务可重发最近的文字或图片。TWS 恢复会先安排复校与重开页面，再通知监听者。不要在每次快照或恢复事件里重复开页。
- 退页、丢页、收到 EXITED、最终 BUSY、主动断开或连接彻底停止会清掉重发内容。重试中也可用 `quitCurrent()` 取消。开麦请求不会随链路重连恢复。
- 示例在 Activity 停止时关闭宿主并解绑。仅调用 `setVisible(false)` 会停掉可见期电量轮询，显示和麦克风的清理需由宿主或调用者完成。前台服务使用 START_NOT_STICKY，进程终止后没有自动恢复保证。

## GlassesSession

### 订阅、选设备与退出

| 属性或方法 | 类型或返回值 | 行为 |
| --- | --- | --- |
| `snapshot` | GlassesSnapshot | 读取当前状态。注册监听可得到后续变化 |
| `micAvailable` | Boolean | 等同于 snapshot.micAvailable |
| `addListener(listener: GlassesListener)` | Unit | 新监听者注册时立即得到当前快照。先准备好回调依赖的 UI |
| `removeListener(listener: GlassesListener)` | Unit | 解绑前移除同一实例，取消该次订阅尚未交付的事件。重新注册从当前快照开始，重复注册同一实例不会多次订阅 |
| `setVisible(visible: Boolean)` | Unit | 已就绪且转为可见时立即查电量，此后约每分钟一次。不可见时停轮询 |
| `pairedDevices()` | `Result<List<PairedDevice>>` | 读系统已配对列表。空列表是成功结果。不会扫描或配对 |
| `connect(device: PairedDevice)` | `Result<Unit>` | 传回用户从列表选中的实例。一次只维护一个目标，握手成功后在应用私有偏好中记住地址 |
| `forgetDevice()` | Unit | 清除本地记忆，不改变系统配对，也不主动断开 |
| `quitCurrent()` | `Result<Unit>` | 清掉重发，已就绪时停麦并退出当前显示。未就绪时也可清掉重发。保留连接 |
| `disconnect()` | Unit | 立即取消重试，异步结束连接。空闲后同一会话可再连接 |
| `shutdown()` | Unit | 停止连接并清除监听。随后解绑，重新使用需取得新会话 |

`PairedDevice.name: String?` 可能为空，甚至是蓝牙地址。显示前可沿用 [UiStateMapper.kt](../app/src/main/java/io/github/yingdu/ui/state/UiStateMapper.kt) 的 `sanitizeDeviceLabel` 脱敏。`likelyNimo: Boolean` 仅按名称以 `nimo` 开头且不以 `_ble` 结尾判断，忽略大小写。`remembered: Boolean` 表示与上次记忆匹配。列表先按可能性，再按是否记住，最后按名称排序。请让用户选择，勿自动连接第一项。

### 显示、设置与音频

以下方法均返回 `Result<Unit>`，需要 `snapshot.ready` 且蓝牙权限有效。设置成功后等设备回报再更新 UI。

| 方法 | 参数和边界 |
| --- | --- |
| `showText(text: String, status: String? = null, page: DisplayPage = DisplayPage.PROMPTER)` | UTF-8 字节上限为 PROMPTER 正文 65,515、状态行 65,531、NOTE 正文 65,531。NOTE 的 status 必须为 null。上限只反映本地校验，实际排版请用短文本 |
| `showImage(packed2bpp: ByteArray)` | 452 × 170，四灰阶，每字节 4 像素，高位在前，0 最亮。严格要求 19,210 字节，调用时复制。建议用 Frame.done() |
| `popup(title: String, text: String)` | 眼镜原生弹窗。按 UTF-8 字符边界截断，标题最多 51 字节，正文最多 256 字节 |
| `setBrightnessLevel(level: Int)` | 0..16 档，传档位而非百分数 |
| `setDisplayLevel(axis: DisplayAxis, level: Int)` | HEIGHT 上下、DISTANCE 远近，均为 0..10 |
| `setGlassesSetting(key: GlassesSetting, on: Boolean)` | 仅 HEAD_UP 抬头显示、AUTO_BRIGHTNESS 自动亮度、DISPLAY_OFF 息屏。DISPLAY_OFF 为 true 表示息屏 |
| `micStart()` | 默认关闭。确认用户明确启用且 micAvailable 后调用。成功代表已请求，不能证明已收到帧 |
| `micStop()` | 显式停止，结束功能时也要清理。断线后需用户重新开启 |

### GlassesSnapshot

| 字段 | 类型和读法 |
| --- | --- |
| `state`、`ready` | LinkState、Boolean。ready 等于 state 为 READY 且未在断开 |
| `retry`、`disconnecting` | Int 为已安排的重试序号，0 代表没有排队。Boolean 为是否正在断开 |
| `deviceName`、`firmware` | String?。名称来自所选设备，版本来自回报 |
| `battery`、`charging` | Int? 为两侧较低的电量，0..100。Boolean? 表示是否至少一侧在充电 |
| `brightness`、`autoBrightness` | Int?，手动亮度查询值与自动亮度上报值。自动开关另见 settings |
| `display`、`settings` | `Map<DisplayAxis, Int>` 和 `Map<GlassesSetting, Boolean>`，按枚举键读取 |
| `micAvailable`、`micRequested` | Boolean，分别表示发现音频能力和本地已请求开麦 |
| `lastError` | GlassesError?。可能跨重试保留，恢复 READY 时清空。判断当前可用性看 ready |

设备字段为 null 或映射缺键时表示未知。链路状态变化会重建快照，勿把未知电量画成 0%，也不要把未知开关画成已关闭。

### GlassesListener

所有回调返回 Unit，默认空实现。首次快照同步交付，后续状态和一般事件会排到主线程，音频帧同步回调。

| 回调 | 含义与处理 |
| --- | --- |
| `onSnapshot(value: GlassesSnapshot)` | 渲染状态，按 ready 和 disconnecting 更新按钮 |
| `onInput(input: GlassesInput)` | 单击 CLICK_LEFT / CLICK_RIGHT，双击 DOUBLE_LEFT / DOUBLE_RIGHT，长按 LONG_PRESS，抬头 HEAD_UP，低头 HEAD_DOWN，退出 EXITED，主页唤醒 HOME_WAKE。具体事件依赖固件及页面 |
| `onPageLost(appId: Int)` | 眼镜退出或切走，参数是丢失的固件页面 ID。停止该页工作 |
| `onTwsReconnected()` | 就绪期间两侧镜腿重新互联。服务已处理当前内容的重发 |
| `onError(error: GlassesError)` | 异步失败。结合 retry 与 lastError 展示原因，避免重复启动连接 |
| `onMicFrames(frames: List<NimoMic.Frame>)` | 开麦期间收到原始 Opus。每帧含 packet: ByteArray 和 finalRange: Long。勿修改共享字节、阻塞主线程或记录原始数据。工程无解码器 |

### 错误处理速查

即时失败不一定触发监听器。两条渠道都处理，中文提示可复用 [UiStateMapper.kt](../app/src/main/java/io/github/yingdu/ui/state/UiStateMapper.kt) 的 `errorHint()`。

| GlassesError | 处理 |
| --- | --- |
| CLOSED / NOT_READY | 前者需重新绑定新会话。后者检查 ready、宿主当前实例和断开状态 |
| PERMISSION / NO_ADAPTER / BLUETOOTH_OFF / UNPAIRED | 分别检查附近设备授权、手机适配器、系统蓝牙、系统配对。重新读取列表 |
| ALREADY_CONNECTING / FOREGROUND | 已有目标时先断开。前台服务启动失败时回到可见 Activity 再试 |
| CONNECT / DISCOVERY / SUBSCRIPTION | 检查是否选了经典蓝牙条目、是否被其他客户端占用。开麦时也可能订阅失败 |
| TWS_TIMEOUT / CLOCK_SYNC | 检查两侧镜腿供电和距离，等待互联和校时确认 |
| INVALID_ARGUMENT / MIC_UNAVAILABLE | 核对字节数、页面、设置范围或音频能力 |
| WRITE / REJECTED | 写入失败或设备拒绝。检查状态与实际回报，避免循环写入 |
| BUSY | 进页被拒。驱动对提词器已有一次退页重试，最终忙时请退出其他显示，再手动打开 |
| LINK_LOST / RETRIES_EXHAUSTED | 前者先观察重试序号。后者已停止，排查后手动连接 |

## 可选的 GlassesApp 与 AppHost

每个会话只创建一个 `AppHost(session)`。它自动注册监听，当前功能实现 `GlassesApp`。

| 调用 | 结果与职责 |
| --- | --- |
| `open(app: GlassesApp): Result<Unit>` | 检查宿主和 ready，退出旧功能，执行新功能的 onOpen() 后调用 redraw。首次绘图失败会退出 |
| `redraw(app: GlassesApp): Result<Unit>` | 仅接受当前实例，调用 render()。有图就交给 showImage，返回 null 时按成功处理 |
| `quit(): Unit` | 若有当前功能则执行 onClose() 和 session.quitCurrent()。可再次 open |
| `close(): Unit` | 移除宿主监听并 quit，之后不能再 open。它不替 Activity 解绑服务 |

`onOpen(): Unit` 可主动发文字，务必自行处理 `showText` 的 Result，`open` 无法代收这一结果。`onInput(input: GlassesInput): Unit` 只分发给当前功能，输入后需自行发文字或请求重绘。`render(): ByteArray?` 默认返回 null。`onClose(): Unit` 用于取消定时任务和自有订阅。EXITED、丢页、BUSY、正在断开或停止重试的断开会触发宿主退出。只在等待重连时，宿主保留当前功能。
