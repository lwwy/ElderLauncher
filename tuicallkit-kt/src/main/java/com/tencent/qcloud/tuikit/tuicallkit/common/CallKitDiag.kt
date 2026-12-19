package com.tencent.qcloud.tuikit.tuicallkit.common

/**
 * TUICallKit 来电界面诊断日志桥。
 *
 * SDK 内部日志（CallKitLogger）走 callExperimentalAPI 上报云端，不会出现在宿主 App 的
 * 本地诊断报告里。为了能在「来电不弹接听界面」时，从导出日志中看清界面路由走到了哪一步，
 * 这里暴露一个可选的日志回调：宿主 App 在初始化时注入（例如指向 CrashLogger.trace），
 * SDK 在来电/呼叫界面的关键节点调用 [log] 打点；未注入时是空操作，零副作用。
 *
 * 只记录路径决策（不去电号码、不含个人信息），便于老人桌面这类场景排查。
 */
object CallKitDiag {

    @Volatile
    private var sink: ((String) -> Unit)? = null

    /** 宿主 App 注入日志汇；传 null 可关闭。 */
    fun setSink(sink: ((String) -> Unit)?) {
        this.sink = sink
    }

    /** SDK 内部打点；未注入时静默。日志写入失败绝不能影响来电/呼叫界面主流程。 */
    fun log(tag: String, msg: String) {
        try {
            sink?.invoke("[$tag] $msg")
        } catch (_: Throwable) {
            // 诊断日志是辅助能力，任何写入异常都必须吞掉，避免杀死状态路由协程。
        }
    }
}
