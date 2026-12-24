package com.example.elderlauncher

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.ui.ContactEditActivity
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 1.5.8 稳定性复核回归测试（5 项）：
 *  1. 真实来电页面创建/复用不得掐断服务侧 600ms 延迟播报；
 *  2. onCallAdded 接管新通话时重置单调计时锚点；
 *  3. 拒接异常且服务已解绑 / 服务销毁时兜底清空 Companion 状态；
 *  4. 冷启动编辑页丢弃上一进程残留的待提交头像；
 *  5. 哨兵排程不再依赖 FLAG_NO_CREATE 判断（见 LowBatteryAlarmSchedulerTest）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StabilityFixes1_5_8Test {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        for (i in 0 until LocalContacts.COUNT) LocalContacts.delete(app, i)
    }

    @After
    fun tearDown() {
        for (i in 0 until LocalContacts.COUNT) LocalContacts.delete(app, i)
    }

    private fun methodBody(path: String, signature: String, next: String): String =
        File(path).readText().substringAfter(signature).substringBefore(next)

    @Test
    fun realIncomingCall_resetCallUiState_doesNotStopServiceTts() {
        val src = File("src/main/java/com/example/elderlauncher/ui/IncomingCallActivity.kt").readText()
        val reset = src.substringAfter("private fun resetCallUiState()")
            .substringBefore("/** 进入通话预览")
        assertFalse("页面创建/复用绝不得停全局 TTS，避免掐断服务侧真实来电播报",
            reset.contains("TtsManager.stopSpeaking()"))
        val stopAudio = src.substringAfter("private fun stopMockCallAudio()")
            .substringBefore("/** 去电预览")
        assertTrue("预览内部仍需停止预览 TTS", stopAudio.contains("TtsManager.stopSpeaking()"))
        val destroy = src.substringAfter("override fun onDestroy()")
        val mockBranch = destroy.substringAfter("if (mockMode) {").substringBefore("} else {")
        val realBranch = destroy.substringAfter("} else {").substringBefore("proximityProtected = false")
        assertTrue("仅预览销毁才停预览音频（含 TTS）", mockBranch.contains("stopMockCallAudio()"))
        assertFalse("真机页面销毁不得停服务侧 TTS", realBranch.contains("TtsManager.stopSpeaking()"))
    }

    @Test
    fun onCallAdded_resetsMonotonicStartAnchor() {
        val src = File("src/main/java/com/example/elderlauncher/phone/call/ElderInCallService.kt").readText()
        val body = src.substringAfter("override fun onCallAdded(call: Call)")
            .substringBefore("override fun onCallRemoved")
        assertTrue("新通话接管时必须把计时锚点清零，避免沿用上一通旧锚点",
            body.contains("activeStartedAtMillis = 0L"))
    }

    @Test
    fun rejectAndDestroy_cleanUpCompanionStateWhenServiceGone() {
        val src = File("src/main/java/com/example/elderlauncher/phone/call/ElderInCallService.kt").readText()
        val clear = src.substringAfter("private fun clearCallState()")
            .substringBefore("/** 来电界面先显示")
        assertTrue("兜底清理必须清空 current", clear.contains("current = null"))
        assertTrue("兜底清理必须重置计时锚点", clear.contains("activeStartedAtMillis = 0L"))
        val reject = methodBody(
            "src/main/java/com/example/elderlauncher/phone/call/ElderInCallService.kt",
            "fun rejectCurrent()",
            "override fun onCreate()"
        )
        assertTrue("挂断异常且服务已解绑时须直接清 Companion", reject.contains("clearCallState()"))
        val destroy = src.substringAfter("override fun onDestroy()")
            .substringBefore("/** 音频路由变化")
        assertTrue("服务销毁时须兜底清残留状态", destroy.contains("clearCallState()"))
        assertTrue("服务销毁时须限定当前实例，避免旧实例清掉新实例的状态",
            destroy.contains("instance === this"))
        assertTrue("服务销毁时须关闭残留的通话页，避免老人卡在无法操作的界面",
            destroy.contains("activityRef?.get()?.finish()"))
    }

    @Test
    fun coldStartContactEdit_discardsPendingAvatarFromKilledProcess() {
        val slot = 0
        val pending = LocalContacts.pendingAvatarFile(app, slot)
        pending.writeBytes(byteArrayOf(9, 9, 9, 9))
        assertTrue("造数：残留待提交头像应存在", pending.isFile)

        val intent = Intent(app, ContactEditActivity::class.java)
            .putExtra(ContactEditActivity.EXTRA_SLOT, slot)
        val controller = Robolectric.buildActivity(ContactEditActivity::class.java, intent)
            .create().visible()
        assertFalse("冷启动必须丢弃上一进程残留的待提交头像", pending.exists())
        assertFalse("正式头像也不应被凭空生成",
            LocalContacts.avatarFile(app, slot).exists())
        controller.close()
    }
}
