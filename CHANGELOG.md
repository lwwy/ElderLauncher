# 改动记录

> 仓库：`https://github.com/lwwy/ElderLauncher.git`
> 当前本地主线：`main`
> 记录范围：相对远程基线 `cee5b25` 待推送的 5 个本地提交。

## 当前状态

- 最新本地提交：`abc869e`
- 回滚标记点：
  - `rollback-proximity-ready`：最新稳定点；
  - `rollback-pre-proximity`：后续传感器预览改造前的备用点。
- 最新单元测试：199 项，0 失败、0 错误。
- 应用包名：`com.example.elderlauncher`；版本：1.5.6（versionCode 54）。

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
