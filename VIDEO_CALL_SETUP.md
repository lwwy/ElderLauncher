# 视频通话配置说明（分支机构）

本分支 `feature/video-call-tencent-trtc` 给老人桌面接入了腾讯云 TUICallKit，
实现一对一视频/语音通话。代码已集成并通过 debug + release 编译。
**要让通话真正可用，你还需在腾讯云控制台做一次性配置，并把凭证填入本地文件。**

---

## 一、已写死在代码里的（不用你改）

- **SDKAppID**：`1600179368`（你提供的）
- **本端 userId**：`elder_001`（老人设备）
- 桌面新增「视频通话」大按钮；点它 → 选联系人 → 发起视频通话
- 无摄像头设备自动降级为语音通话
- 来电自动弹出 TUICallKit 通话界面，并用本地 TTS 播报"视频电话来电，请接听"
- R8 混淆已开启，已按官方要求加 keep 规则，release 包编译通过

---

## 二、你必须做的配置（3 步）

### 第 1 步：开通服务、拿 SDKSecretKey

1. 登录 [腾讯云 TRTC 控制台](https://console.cloud.tencent.com/trtc)
2. 找到 SDKAppID `1600179368` 对应的应用
3. 记下 **SDKSecretKey**（敏感，绝不要写进代码或提交到仓库）
4. 确认已领取每月免费 1 万分钟时长包；确认计费模式为"未开通按量后付费"
   （免费版默认即如此，用完自动停服不扣钱），并设好用量告警

### 第 2 步：生成测试用 UserSig

UserSig 是登录凭证，用 SDKSecretKey 签发。开发调试期用控制台临时生成即可：

- 打开 [腾讯云 UserSig 生成工具](https://console.cloud.tencent.com/trtc/usersigtool)
- 选择 SDKAppID `1600179368`，UserID 填 `elder_001`
- 生成一串 UserSig，复制备用

> 这是**测试用途**。正式上线必须改成"服务端签发 UserSig"，
> 绝不能把 SDKSecretKey 或本地签发算法打进 App 包（反编译会泄露）。

### 第 3 步：填本地配置（不进仓库）

在工程根目录的 `local.properties` 末尾加两行：

```properties
video.call.userid=elder_001
video.call.sig=粘贴第2步生成的UserSig
```

`local.properties` 已被 `.gitignore` 排除，**不会提交到 GitHub**。填完重新编译安装即可。

---

## 三、两端怎么配通（家庭自用约定）

一通电话需要两个设备登录同一 SDKAppID、用不同 userId：

| 设备 | userId | UserSig |
|---|---|---|
| 老人设备（本 App） | `elder_001` | 第 2 步生成的 |
| 子女设备（也装本 App 或另一个 App） | 另一个值，如 `son_001` | 用同样方式生成 |

**关键点**：老人桌面联系人列表里，「电话」字段要填**对方登录用的 userId**。
例如子女用 `son_001` 登录，老人就把子女这个联系人"电话"填 `son_001`，
点视频通话选他，就会呼叫到子女端。

子女端若也用这个 App，同样改 `local.properties` 里的 `video.call.userid=son_001`
并生成对应 UserSig 即可（两台设备各改各的本地文件）。

---

## 四、来电唤醒（可选，但要老人接得到电话就得做）

老人不会主动开 App，所以"App 被杀后还能响铃接听"是关键。这依赖厂商推送证书：

1. 控制台 IM → 推送证书配置，按小米/华为/OPPO/vivo 各自流程申请证书
2. 证书 ID 填回控制台
3. 真机测试：划掉 App 进程 → 子女打进来 → 老人设备是否响铃并弹出来电界面

> 厂商推送证书配置较繁琐，可在核心通话跑通后再做。不做的话，
> App 在前台/后台存活时来电正常，被彻底杀掉后可能收不到来电。

---

## 五、避坑速查

| 现象 | 原因 / 处理 |
|---|---|
| 点视频通话提示"还在配置中" | `local.properties` 没填 userSig，或填了没重新编译 |
| 登录失败 | SDKAppID/userId/UserSig 三者没对应；UserSig 过期要重新生成 |
| 呼叫没反应 | 两端 userId 不同 SDKAppID；或联系人"电话"填的不是对方 userId |
| 来电不响 | 没配厂商推送证书 / 被系统杀了进程；检查自启动+电池无限制 |
| release 包才出问题 | 看 `app/build/outputs/mapping/release/mapping.txt`；keep 规则已加 `-keep class com.tencent.** { *; }` |
| 包体大（~116MB→优化后见下） | TRTC/IM 的 so 较大；已加 abiFilters 只留 arm64-v8a / armeabi-v7a |

---

## 六、安全提醒（重要）

1. **SDKSecretKey 绝不进仓库**——只在你本地/服务端用
2. **UserSig 已放在被忽略的 local.properties**——不要截图发人、不要提交
3. **正式上线前**把 UserSig 改为服务端签发（控制台有文档），家庭自用可先用临时值
4. 从"纯本地应用"变成"联网应用"，隐私政策需补充摄像头/麦克风/联网用途说明
