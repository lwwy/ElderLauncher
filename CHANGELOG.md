# 改动记录

> 仓库：`https://github.com/lwwy/ElderLauncher.git`
> 当前主线：`main`

## 当前状态

- 最新版本：**1.6.2**（`versionCode = 60`），可直接覆盖安装 1.6.1（固定 debug 签名）
- 最新提交：通话头像与常用联系人列表视觉比例优化
- 回滚标记点：
  - `rollback-proximity-ready`：贴近保护改造前的稳定点；
  - `rollback-pre-proximity`：后续传感器预览改造前的备用点。
- 最新单元测试：全部通过；`lintDebug`（0 Error）与 `assembleDebug` BUILD SUCCESSFUL。
- 应用包名：`com.example.elderlauncher`；ABI：仅 `arm64-v8a`（自用，不上架）

---

## 1.6.2（versionCode 60）：通话头像与联系人列表比例优化

放大通话界面头像，并调整常用联系人列表的头像、姓名字号与横向间距，使列表视觉更舒展；排序按钮触摸目标保持 `48dp` 不变。可直接覆盖安装 1.6.1。

### 调整

- 通话界面头像 `callAvatarSize` 由 `156dp` 调整为 `176dp`，来电、去电拨号中、通话中共用。
- 常用联系人列表头像由 `72dp` 调整为 `80dp`；姓名由 `16sp` 调整为 `18sp` 并保持加粗；头像与姓名间距由 `12dp` 调整为 `20dp`，行高同步放宽。
- 排序箭头触摸区仍保持 `48dp × 48dp`，未改动排序按钮行为与业务逻辑。

### 验证

- `testDebugUnitTest` 全部通过；`lintDebug` 0 Error；`assembleDebug` BUILD SUCCESSFUL。

改动文件：`item_contact_row.xml`、`dimens.xml`、`app/build.gradle.kts`、`CHANGELOG.md`。

---

## 1.6.1（versionCode 59）：首页日期农历左缘对齐

调整时间卡片中日期与农历的起始边距，使二者左缘与时间数字对齐；时间数字的字号、字重和位置保持不变。可直接覆盖安装 1.6.0。

### 调整

- 首页布局 `tvDate`、`tvLunar` 各增加 `4dp` 起始边距；`tvTime` 与“上午/下午”标签不改动。
- 本次仅调整垂直时间块的两行辅助文字对齐，不新增资源，不改变联系人、电量卡片或业务逻辑。

### 验证

- `testDebugUnitTest` 全部通过；`lintDebug` 0 Error；`assembleDebug` BUILD SUCCESSFUL。

改动文件：`activity_home.xml`、`app/build.gradle.kts`、`CHANGELOG.md`。

---

## 1.6.0（versionCode 58）：姓名样式回退与冗余资源清理

回退首页联系人姓名的黑色阴影描边，恢复原有纯文字样式，并清理 Lint 报告的未使用尺寸资源。可直接覆盖安装 1.5.9。

### 调整

- 移除三个首页联系人姓名 TextView 的黑色阴影描边；字号保持 `textBody = 20sp`，字重保持 `bold`，文字颜色与对齐方式不变。
- 删除未使用的尺寸资源 `dimen/textCaption`。
- 低电量回归测试固定到中午 12:00，避免夜间免打扰窗口造成时间相关失败；哨兵过期恢复断言改为校验未来触发时刻。

### 验证

- `testDebugUnitTest` 全部通过；`lintDebug` 0 Error；`assembleDebug` BUILD SUCCESSFUL。

改动文件：`activity_home.xml`、`dimens.xml`、`LowBatteryAlarmSchedulerTest.kt`、`StabilityFixesTest.kt`、`app/build.gradle.kts`、`CHANGELOG.md`。

---

## 1.5.9（versionCode 57）：全仓复核修复与冗余清理

在全仓复核后修复 4 项 P1、4 项 P2，并清理 lint 报出的冗余资源与死代码。可直接覆盖安装 1.5.8。

### P1 修复

| # | 问题 | 修复内容 |
|---|---|---|
| 1 | 来电期间旋转屏幕 / 重建 Activity 掐断真实播报且不重播 | `IncomingCallActivity.onDestroy` 仅在 `mockMode` 时调 `stopMockCallAudio()`；真机页面销毁不再停掉服务侧正在播报的姓名（`incomingAnnounced` 已置位，服务不会重播）。 |
| 2 | 预览切真实来电时 `resetCallUiState()` 仍可能掐断服务播报 | `resetCallUiState()` 彻底不再调用 `TtsManager.stopSpeaking()`，只停预览铃声与异步任务；预览内部动作（点接听、预览退出）仍由 `stopMockCallAudio()` 停 TTS，服务侧 `speak()` 的 `QUEUE_FLUSH` 会自然覆盖预览播报。 |
| 3 | 贴近保护 WakeLock 无超时 | `acquireProximityLock()` 改为带超时的 `acquire(PROXIMITY_LOCK_TIMEOUT_MS)`（10 分钟），并在通话计时器里每分钟续期，避免异常漏释放导致屏幕长期无法点亮、长通话保护提前失效。 |
| 4 | 仅 arm64-v8a 的 ABI 与 minSdk=24 的取舍 | 用户拍板：**自用仅 arm64-v8a，不上架**，`abiFilters` 与 `minSdk` 保持不变；`BatteryLife`（Play 商店政策）提示同样不适用。 |

### P2 修复

| # | 问题 | 修复内容 |
|---|---|---|
| 5 | Android 11+ 自启动直达预检失效 | `PermissionSection.openAutostart()` 去掉 `resolveActivity` 预检，直接尝试启动显式 `ComponentName` 并 `try-catch` 顺延；避免包可见性下全部厂商入口被误判为不可用而退到应用详情页。 |
| 6 | 联系人保存异步、头像转正同步 | `LocalContacts.set()` 改同步 `commit()`；保存姓名/号码后立即与头像转正保持一致，避免进程被杀时「头像已换、记录丢失」产生孤立头像。 |
| 7 | 依赖 Material 私有 drawable | `settings_switch_thumb_selector.xml` 引用的 4 个 `@drawable/mtrl_switch_thumb_*` 改为本地自包含的 `elder_switch_thumb_*` 矢量与动画资源，配本地 `elder_switch_morph` 插值器（路径/时长取自 Material 1.12.0，Apache 2.0），视觉与 morph 动画保持一致，消除 4 条 `PrivateResource` 警告。 |
| 8 | TTS 并发初始化竞态 | `TtsManager` 的 `init` / `speak` / `speakNow` / `stopSpeaking` / `shutdown` / `flushPending` 加 `@Synchronized`，防止首页预热与闹钟/广播无头进程并发创建多个 `TextToSpeech` 实例或互相覆盖 `pending`。 |

### 冗余清理

- 删除 11 个未使用资源：3 个 `dimen`、5 个 `string`、`style.SetListValue`、`color/tone_secondary_text.xml`。
- 删除 `AnnounceSection` 中无调用方的 `testAnnounce()` / `showTtsDialog()` / `openTtsSettings()` 及配套的 7 个 `tts_*` 字符串；`playLowBatteryPreview()` 的内置音失败回退 TTS 路径保留。
- 清理过时注释：`activity_home.xml` 不存在的「视频通话开关」、`app/build.gradle.kts` 关于 `userId/userSig` 的旧说明。
- `CrashLogger.exportPendingCrashes()` 单次最多导出 5 个崩溃文件，并按 `MAX_CRASH_FILES = 8` 淘汰最旧的崩溃文件（含 `.done`）；`crashFiles()` 不再把 `.done` 列入诊断报告。

### 验证

- 新增 `StabilityFixes1_5_9Test.kt`（6 项），更新 `StabilityFixes1_5_8Test` 中 TTS 清理断言；`lintDebug` 0 Error、Warning 从 35 降到 19（`PrivateResource` / `WakelockTimeout` / `UnusedResources` 全部归零；剩余 2 条 `ApplySharedPref` 为刻意同步提交、1 条 `BatteryLife` 因自用不上架不适用），`testDebugUnitTest` **214 项全部通过**，`assembleDebug` 成功。

改动文件：`IncomingCallActivity.kt`、`TtsManager.kt`、`PermissionSection.kt`、`LocalContacts.kt`、`CrashLogger.kt`、`AnnounceSection.kt`、`settings_switch_thumb_selector.xml`、4 个新增 drawable + 1 个新增 interpolator、`dimens.xml`、`strings.xml`、`styles.xml`、`color/tone_secondary_text.xml`（删除）、`activity_home.xml`、`activity_announce.xml`、`app/build.gradle.kts`、`StabilityFixes1_5_8Test.kt`、`StabilityFixes1_5_9Test.kt`、`CHANGELOG.md`。

---

## 1.5.8（versionCode 56）：API 24 兼容性回退与稳定性复核修复

修复 1.5.7 在 **Android 7.0 / 7.1（API 24/25）** 上的闪退回退；与 `minSdk = 24` 重新保持一致。可直接覆盖安装 1.5.7。

### 问题根因

1.5.7 为保证头像交换与转正的原子性，在 `LocalContacts.moveAtomic()` 中引入了 `File.toPath()`、`java.nio.file.Files.move()`、`StandardCopyOption` 与 `AtomicMoveNotSupportedException`——这些类/方法均为 **API 26 新增**，`compileSdk = 34` 让编译通过，Robolectric 跑在桌面 JVM 上也全绿，但在 API 24/25 真机上会抛 `NoSuchMethodError` / `NoClassDefFoundError`（属于 `Error`，`catch (Exception)` 无法捕获），直接闪退。

触发路径：设置页「上移/下移」排序（两槽位任一有头像时）、编辑联系人换头像后点「保存」（存在待提交头像时）。

### 修复内容

- `LocalContacts.moveAtomic()` 移除全部 `java.nio.file` 依赖，改用同目录 `File.renameTo()` + 结果校验：同分区同目录底层即 `rename(2)` 系统调用，目标存在时原子替换，**API 24+ 全兼容**。
- `LocalContacts.swapAvatarAtomic()` 修正 `finally` 无条件删除 `tmpA` 的风险：用 `tmpAHoldsA` 标记跟踪临时文件是否仍持有原头像，仅在移走或回滚成功后清理，避免中途异常把已挪入临时文件的头像抹掉。
- `commitPendingAvatar()` 的 `finally` 补充安全说明：`pending` 在转正成功前始终保留完整副本，清理 `staging` 不会造成数据丢失。
- 新增 `StabilityFixesTest.localContacts_moveAtomic_isCompatibleWithApi24` 静态源码断言，防止再次引入 API 26 NIO 接口；CI 已有 `./gradlew lintDebug` 门禁（`NewApi` Error 会直接阻断出包）。

### 验证

- `./gradlew lintDebug`：**0 Error**（修复前为 8 个 `NewApi` Error）。
- `./gradlew testDebugUnitTest`：全量 **208 项通过，0 失败**。
- `./gradlew assembleDebug`：BUILD SUCCESSFUL。

### 补充：5 项稳定性复核修复（同批并入 1.5.8）

| # | 级别 | 问题 | 修复内容 |
|---|---|---|---|
| 1 | P1 | 真实来电可能被自己掐断播报 | `IncomingCallActivity.resetCallUiState()` 记录 `wasMock` 后拆分音频清理：`stopMockRingtone()` / `stopMockAnnounce()` 无条件执行，`TtsManager.stopSpeaking()` 仅在从预览切走时执行；真机分支不再掐断服务侧 600ms 延迟播报（低端机建页可能超过 600ms）。 |
| 2 | P1 | 通话计时锚点未随新通话重置 | `ElderInCallService.onCallAdded()` 接管新 Call 时 `activeStartedAtMillis = 0L`，并撤销上通可能残留的延迟播报，避免结束回调遗漏时沿用旧锚点显示几小时时长或串音。 |
| 3 | P1 | 拒接兜底在服务已销毁时不生效 | 抽出 Companion `clearCallState()`（清空 `current`、`uiState`、`uiLaunchPending`、`incomingAnnounced`、`defaultSpeakerApplied`、`activeStartedAtMillis`）；`rejectCurrent()` 在 `instance==null` 时直接兜底清空并停 TTS，`onDestroy()` 若 `current!=null` 同样兜底清理，避免后续所有来电被「已有当前通话」分支忽略。 |
| 4 | P2 | 跨进程残留待提交头像 | `ContactEditActivity.onCreate()` 冷启动（`savedInstanceState==null`）先 `discardPendingAvatar()`，且不再回退固定路径；选图按 Home 后进程被杀不会再显示上次未保存照片，点保存也不会把它转正。旋转重建仍有实例状态恢复。 |
| 5 | P2 | `ensureScheduled` 的 FLAG_NO_CREATE 判断不可靠 | 闹钟触发后 PendingIntent 通常仍在缓存，原判断会误判「已排」。改为持久化下次触发时刻 `Prefs.LOW_BATTERY_NEXT_ALARM_AT`：`ensureScheduled()` 仅在未到期时跳过、过期即补武装；`BootReceiver` 与设置页开关改走幂等 `scheduleNext()` / `cancel()`，桌面 onResume 仍保留防饥饿语义。 |

补充验证：新增 `StabilityFixes1_5_8Test.kt`（4 项）与 `LowBatteryAlarmSchedulerTest.ensureScheduled_recoversWhenTriggerExpiredButPendingIntentCached`（1 项），`StabilityFixesTest.kt` 增加 API 24 断言；合计 **208 项测试通过**，`lintDebug` 0 Error。

改动文件：`LocalContacts.kt`、`IncomingCallActivity.kt`、`ElderInCallService.kt`、`ContactEditActivity.kt`、`LowBatteryAlarmScheduler.kt`、`BootReceiver.kt`、`AnnounceSection.kt`、`Prefs.kt`、`app/build.gradle.kts`、`StabilityFixesTest.kt`、`StabilityFixes1_5_8Test.kt`、`LowBatteryAlarmSchedulerTest.kt`、`CHANGELOG.md`。

---

## 1.5.7（versionCode 55）：稳定性与功耗修复

覆盖安装 1.5.6 即可升级。本版集中修复 4 项状态/数据正确性问题、3 项一致性与功耗问题，并补充回归测试。

### P0 修复

| # | 问题 | 修复内容 |
|---|---|---|
| 1 | **通话预览污染真实来电界面** | `IncomingCallActivity` 抽出 `resetCallUiState()` 与 `enterPreview()`；`onNewIntent` 先无条件清除预览铃声、600ms 播报、自动接通/挂断任务、TTS、`mockState`、`btnAnswer.isClickable` 与贴近变暗，再按新 Intent 分流；真机分支显式 `mockMode=false`，按钮恢复真实接听/挂断。 |
| 2 | **头像在点击「保存」前就已写入** | 相册/拍照回调改为只写 `cacheDir/pending_avatar_$slot.jpg` 待提交临时文件并在预览中优先显示；`save()` 仅在联系人写入成功后转正（1.5.7 使用 `ATOMIC_MOVE`，该实现已在 1.5.8 回退为 `File.renameTo()`）；返回、系统返回键、删除时丢弃临时文件，不再出现「取消仍替换头像」或「新增取消留下孤立头像」。配置变更重建时临时文件仍可恢复。 |
| 3 | **联系人排序可能姓名、号码与头像错配** | `LocalContacts.swap()` 加 `@Synchronized`：先做 `fa → tmp → fb` 的原子头像交换并带失败回滚，任一步失败立即中止、**不再吞异常继续改姓名/号码**；随后用单次 `sp.edit().commit()` 原子提交两条记录，提交失败回滚头像。`delete()` 的 `removeRecord()` 同步改为 `commit()`。 |
| 4 | **快速拒接后仍播报「某某打来电话，请接听」** | `ElderInCallService.rejectCurrent()` 不再提前把 `current` 置空，仅执行 `call.disconnect()`，由 `onCallEnded()` 统一取消 600ms 延迟播报、停 TTS、关闭界面、清 `uiLaunchPending` 等标志；`disconnect()` 抛异常时兜底调用 `onCallEnded()`。 |

### P1 一致性与功耗优化

| # | 问题 | 修复内容 |
|---|---|---|
| 5 | **低电量提醒状态未持久化** | `lastAnnounceAt` 与 `quietPending` 持久化到 `elder_prefs`（`low_battery_last_announce_at`、`low_battery_quiet_pending`），惰性加载、每次变更 `commit()`；新增系统时间回拨钳制，避免进程重启后未满 30 分钟重复播报或 20~24% 迟滞带中断提醒。`resetForTest()` 改用内存存储桩，单测不污染真实偏好。 |
| 6 | **通话计时不准** | `CallUiState.startedAtMillis` 与界面计时全链路改用 `SystemClock.elapsedRealtime()` 单调时钟；服务 Companion 保存首次收到 `STATE_ACTIVE` 的起点，服务实例重建不归零，`onCallEnded` 清零；不再受手动改时间、时区变化影响。Telecom 公开 API 无可靠真实接通时间戳，服务首次 `ACTIVE` 是可得的最早时点。 |
| 7 | **满电/充电仍每 30 分钟无意义唤醒** | `LowBatteryAlarmScheduler` 新增 `needsSentinel()` / `updateSchedule()`：仅在功能开启、未充电且 `0 <= pct < 25` 或「免打扰待补播」时排哨兵，否则 `cancel()`（满电/充电 0 次唤醒，原最多约 48 次/天）。补齐桌面电量变化、开机/更新、设置页开关变化三个武装点。 |

### 两项取舍

- **计时不加 SharedPreferences 跨进程兜底**：单调时钟锚点需与具体 `Call` 绑定才安全，否则进程被杀后残留旧时间戳会污染下一通通话；同进程服务重建已由 Companion 静态字段覆盖。
- **哨兵不保留 12 小时低频兜底**：彻底取消满电/充电唤醒。若 ROM 不投电量广播且桌面长期不在前台，跌破 20% 可能延迟到回桌面时由粘性 `ACTION_BATTERY_CHANGED` 立即武装。

### 测试与验证

- 新增 `StabilityFixesTest.kt`（7 组回归：预览后真实来电、头像取消/保存、排序对齐、快速拒接清理、低电量状态持久化与时间回拨、单调计时源码断言）；更新 `LowBatteryAlarmSchedulerTest.kt`（按需排程）。
- `./gradlew testDebugUnitTest`：**202 tests completed, 0 failed**；`./gradlew assembleDebug`：**BUILD SUCCESSFUL**。
- 改动 11 个业务文件 + 2 个测试文件；版本 `54 / 1.5.6` → `55 / 1.5.7`。

---

## 提交 `c05bd02`：来电接通后默认开启免提

- 真机通话进入 `STATE_ACTIVE` 后，将音频路由切到 `ROUTE_SPEAKER`，与去电免提预览规则保持一致，便于老人免持听清。
- 默认免提只对当前通话执行一次；用户随后手动切回听筒不会被再次强制切免提。
- 通话结束后复位免提标记，下一通来电重新应用默认免提。
- 新增回归断言：ACTIVE 必须请求免提路由，且默认路由只执行一次。

## 真机贴近兜底 + 固定内置低电量提示音 + 无用资源清理

### 1. 真机通话贴近保护补强

- 真机 ACTIVE 通话中除保留 `PROXIMITY_SCREEN_OFF_WAKE_LOCK` 外，同时注册 `TYPE_PROXIMITY` 接近传感器；传感器贴近回调时整页变暗并禁用挂断、免提，远离后恢复。
- 保留预览模式的真实传感器测试：贴近变暗、按钮禁用；远离恢复、可退出预览。
- 启动后先等待一次远离读数，避免传感器初始贴近事件误判。
- 说明：部分 ROM / 机型的系统接近锁触发时机不稳定；本次改动用应用内传感器状态作为触摸禁用兜底，但系统是否真正熄屏仍受机型接近锁与系统通话策略影响，需要真机贴耳、移开重复验收。

### 2. 低电量提示音固定内置

- 保留 `res/raw/low_battery_tone.mp3`、设置页低电量播报开关、试听按钮、闹钟音频通道、播报节奏、免打扰与去重逻辑。
- 删除 SAF 选择音频、私有音频复制、10MB 大小限制、自定义音源名称持久化、恢复默认音频按钮与相关状态文案。
- `LowBatterySound` 直接通过 `android.resource://` URI 播放内置 raw 音频；播放失败回退系统 TTS，不静默失败。
- 升级启动时清理旧版本私有目录可能残留的自定义音频文件；不再保存或展示用户音频文件名。
- 测试按新内置音 / TTS 回退路线改写；Robolectric 下 MediaPlayer 不加载资源，状态机记录回退 TTS，真机资源播放成功时走内置音路线。

### 3. 无用资源与冗余代码清理

- 删除未引用的字符串：旧来电兜底文案、预览说明小字、全部低电量自定义提示音文案。
- 删除未读取的 `EXTRA_FORWARDED_CALL` Intent extra 与写入代码。
- 删除未引用的 `tone_subsection_guide.xml`、开关图标 tint 颜色资源及其样式属性。
- 修正预览页注释：三个来电场景 + 一个去电拨号中预览。
- 保留 `HomeRole` 设置委托、`EXTRA_FALLBACK_DIAL`、TTS 异常引导、低电量闹钟通道与既有测试守护项。

### 4. 本次验证

- `./gradlew :app:testDebugUnitTest --no-daemon`：188 项测试通过。
- `./gradlew :app:assembleDebug --no-daemon`：debug APK 构建成功。
- 当前环境无 adb 真机 / 模拟器；贴近熄屏、触摸禁用、远离恢复与提示音试听需在手机上验收。

## Telecom 通话链路诊断日志（已提交）

### 改动范围

- 仅补充 `CrashLogger.trace(...)` 观测轨迹，不改变拨号、接听、挂断、免提、传感器和 UI 行为。
- `ElderInCallService` 记录：服务创建/销毁、`onCallAdded`、`onCallRemoved`、Call 状态回调、`render()`、页面引用状态、启动跳过原因、接听/挂断点击、通话结束清理。
- `IncomingCallActivity` 记录：页面创建、`onNewIntent`、回到前台、离开前台、销毁、接听/挂断/免提点击、`renderCall` 状态与脱敏号码。
- 号码继续走 `TelecomHelper.maskNumber` 脱敏；日志通过现有“设置页 → 导出诊断日志”入口查看。

### 本次验证

- `./gradlew :app:testDebugUnitTest --no-daemon`：BUILD SUCCESSFUL。
- `./gradlew :app:assembleDebug --no-daemon`：BUILD SUCCESSFUL。
- 诊断 APK：`ElderLauncher-1.5.6-diagnostic-debug.apk`，SHA-256 `cac11b35c3662a7397997d51c1512dead92d1c25efd4c9ebb70876fbc6700e7a`。

### 任务栈与前台焦点补充日志

- 通话页记录 `onResume`、窗口焦点变化、`onStart`、`onStop`、`onDestroy` 时的 taskId、是否曾进入 onResume、是否曾获焦点、当前前台包名。
- 服务侧记录通话页登记时的 taskId，以及启动 Activity 的 Intent flags。
- 未新增通知栏、备用挂断入口；挂断继续由用户使用电源键。
- 验证：单测 BUILD SUCCESSFUL；APK `ElderLauncher-1.5.6-task-stack-diagnostic-debug.apk`，SHA-256 `463377fbf020699afab8a05960e88bf92b63ecc0216d7ce829232a54ca944620`。

---

## 提交 `76de51f`

**标题：** feat: 通话预览完善 + 贴近脸部防误触保护（回滚标记点 rollback-pre-proximity）

### 功能改动

#### 1. 通话预览数据映射

新增 `CallPreview.kt`，集中管理本地预览场景与 Intent 参数：

- `SCENARIO_AVATAR`：有头像联系人，使用本地第一个联系人槽位加载头像；
- `SCENARIO_NO_AVATAR`：有姓名和号码，但不显示头像占位图；
- `SCENARIO_UNKNOWN`：陌生来电，姓名为空，只显示号码，头像槽位置为 `-1`；
- `EXTRA_MOCK_PREVIEW`、`EXTRA_SCENARIO`、`EXTRA_MOCK_MODE` 用于区分真实通话与本地预览；
- `incomingState(...)` 只做纯数据映射，不绑定 Telecom、不触发真实接听或挂断。

#### 2. 真实通话服务链路

`ElderInCallService.kt` 调整：

- 新增 `speakerOn` 状态，跟随系统音频路由同步免提 / 听筒；
- `toggleSpeakerRoute()` 切换听筒与免提，异常时返回 `null`，界面保持原文案；
- `answerCurrent()` 接听前移除待播报任务，并调用 `TtsManager.stopSpeaking()`，避免播报语音压过通话；
- 来电播报使用延迟策略：界面先显示，约 600ms 后再播报，避免号码首位数字被 TTS 启动过程吞掉；
- 播报文案规则：
  - 有姓名：“姓名 打来电话，请接听”；
  - 陌生来电：“电话号码 打来电话，请接听”；
  - 两者都没有：“有人来电，请接听”；
- 通话结束时清理播报任务、停止 TTS、关闭界面并释放界面引用。

#### 3. TTS 管理

`TtsManager.kt` 新增 `stopSpeaking()`：

- 清空待播报文本；
- 停止当前 TTS 引擎语音；
- 供接听、挂断、退出预览和通话结束时调用。

#### 4. 通话界面规则

`IncomingCallActivity.kt` 实现：

- 预览模式不注册 Telecom，按钮只切换本地界面状态并关闭页面；
- 头像、姓名、号码显隐规则：
  - 有头像联系人在来电、拨号中、通话中隐藏号码；
  - 无头像联系人保留姓名，不显示人像占位图；
  - 陌生来电无头像、无姓名时，号码作为主信息显示并加粗；
- 状态文字颜色：来电 / 拨号中为白色，通话中为通话蓝色；
- 来电显示上半红色挂断卡片、下半绿色接听卡片；拨号中与通话中显示底部免提 + 挂断按钮栏；
- 预览来电播放系统默认铃声，并按规则延迟播报；
- ACTIVE 通话中启用接近保护：
  - 真机使用 `PROXIMITY_SCREEN_OFF_WAKE_LOCK`；
  - 贴近时禁用挂断与免提触摸并降低按钮透明度；
  - 远离后恢复按钮可用；
  - 挂断、页面销毁时释放接近锁并清理状态。

#### 5. 预览二级页

- 新增 `MockCallPreviewActivity.kt`，承载本地通话界面预览；
- `HomeRoleSection.kt` 增加进入预览二级页的入口；
- `activity_mock_call.xml` 放置预览场景按钮；
- 该提交内的预览按钮包含三种来电场景、去电拨号中，以及当时的贴近 / 远离模拟入口。

#### 6. 布局、尺寸与文案

- `activity_incoming_call.xml` 按适老化通话界面重构；
- `colors.xml`、`dimens.xml` 调整通话头像、姓名、号码、按钮和状态颜色；
- `strings.xml` 增加预览场景、通话状态、免提和挂断文案；
- 清理旧的公告、联系人、权限等遗留布局文件。

#### 7. 测试

`CallPreviewTest.kt` 覆盖：

- 三种预览场景的数据映射；
- 预览 Intent extras；
- 预览模式不绑定真实服务；
- 头像、姓名、号码与状态文字显隐；
- 去电预览拨号几秒后自动接通；
- 陌生来电播报号码而不是“有人来电”；
- 贴近时挂断 / 免提禁用，远离后恢复；
- `CallUiStateTest.kt` 同步适配通话状态模型。

---

## 提交 `f1b821c`

**标题：** test: 贴近预览禁用挂断与免提触摸断言

### 改动文件

- `app/src/test/java/com/example/elderlauncher/CallPreviewTest.kt`

### 功能改动

补充 Robolectric 单元测试：

- 远离状态下挂断、免提按钮可用；
- 贴近状态下挂断、免提按钮禁用；
- 远离后两个按钮恢复可用；
- 守护贴近保护的触摸禁用行为，防止后续重构误删。

---

## 提交 `f90fb02`

**标题：** refactor: 预览接入真实接近传感器，贴近变暗模拟黑屏，移除独立模拟入口

### 改动文件

- `app/src/main/java/com/example/elderlauncher/ui/IncomingCallActivity.kt`
- `app/src/main/java/com/example/elderlauncher/ui/MockCallPreviewActivity.kt`
- `app/src/main/res/layout/activity_incoming_call.xml`
- `app/src/main/res/layout/activity_mock_call.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/example/elderlauncher/CallPreviewTest.kt`

### 功能改动

#### 1. 取消独立贴近 / 远离预览入口

- 删除预览页单独的“模拟贴近脸部”和“模拟远离脸部”按钮；
- 删除对应的预览 Intent 参数；
- 保留原有通话预览场景，贴近测试直接在进入通话中的预览界面完成。

#### 2. 预览注册真实接近传感器

- 预览进入 ACTIVE 通话中后，注册 `Sensor.TYPE_PROXIMITY`；
- 真机通话仍使用系统接近锁黑屏；
- 预览不真正熄屏，而是把整页透明度降到 `0.35`，用变暗模拟黑屏；
- 贴近时禁用挂断、免提；远离后恢复触摸；
- 预览模式返回键可关闭页面，作为贴近状态下的兜底退出；
- 传感器在 `onStart` / `onStop` / `onDestroy` 配对注册与注销；
- 设备没有接近传感器时回退为常亮、按钮可用，不卡住界面。

#### 3. 布局与测试

- 通话根布局增加 `callRoot`，用于预览整页透明度控制；
- 测试覆盖：贴近变暗、按钮禁用、远离恢复、返回退出、二级页不再保留独立贴近入口。

---

## 提交 `6bc3c05`

**标题：** fix: 接近传感器按小于量程判贴近，避免远离被误判；补充阈值测试

### 改动文件

- `app/src/main/java/com/example/elderlauncher/ui/IncomingCallActivity.kt`
- `app/src/test/java/com/example/elderlauncher/CallPreviewTest.kt`

### 功能改动

- 二进制接近传感器远离时通常上报最大量程；
- 判断规则改为：`距离 < 最大量程` 才判为贴近；
- 距离等于最大量程时按远离处理；
- 最大量程无效时也按远离处理；
- 补充阈值单元测试，覆盖零距离、中等距离、等于量程和无效量程。

---

## 提交 `abc869e`

**标题：** fix: 预览先等待传感器远离读数，避免初始贴近事件导致整页误变暗

### 改动文件

- `app/src/main/java/com/example/elderlauncher/ui/IncomingCallActivity.kt`
- `app/src/test/java/com/example/elderlauncher/CallPreviewTest.kt`

### 功能改动

- 传感器刚注册时可能先上报一次贴近读数；此前代码直接采用，会导致预览尚未贴近就变暗；
- 现在先忽略初始贴近事件，直到收到一次远离读数后，才开始响应贴近 / 远离；
- 来电、拨号中页面初始透明度固定为正常明亮，不提前变暗；
- 无效量程读数按远离处理；
- 测试补充：来电预览、拨号中预览初始整页透明度为 `1f`；贴近变暗后按钮禁用，离开传感器后恢复可用。

---

## 权限与外部依赖边界

- 不接入音视频 SDK；
- Manifest 不申请 `INTERNET`、`CAMERA`、`RECORD_AUDIO`；
- 接近保护使用 `WAKE_LOCK` 权限；
- 通话音频由系统 Telecom 通道处理，应用不直接操作媒体流。

## 未纳入本次代码的判断

加速度计、陀螺仪、重力传感器和厂商私有手势传感器没有接入。普通第三方应用无法读取系统或厂商私有的“贴脸 / 拿起”最终决策；当前实现只基于公开的接近传感器与系统接近锁。
