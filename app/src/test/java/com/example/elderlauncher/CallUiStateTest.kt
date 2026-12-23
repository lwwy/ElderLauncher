package com.example.elderlauncher

import android.telecom.Call
import com.example.elderlauncher.phone.call.CallUiMode
import com.example.elderlauncher.phone.call.CallUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 默认电话应用完整通话 UI 回归测试：
 *  1. Telecom 状态必须完整映射到「来电 / 拨号中 / 通话中」三种模式；
 *  2. 通话计时格式化正确；
 *  3. 服务与界面源码覆盖去电、通话中与挂断，防止回退成「只处理 STATE_RINGING」。
 */
class CallUiStateTest {

    @Test
    fun from_mapsAllCallStatesToUiModes() {
        assertEquals(CallUiMode.INCOMING, CallUiMode.from(Call.STATE_RINGING))
        assertEquals(CallUiMode.DIALING, CallUiMode.from(Call.STATE_DIALING))
        assertEquals(CallUiMode.DIALING, CallUiMode.from(Call.STATE_CONNECTING))
        assertEquals(CallUiMode.ACTIVE, CallUiMode.from(Call.STATE_ACTIVE))
        assertEquals(CallUiMode.ACTIVE, CallUiMode.from(Call.STATE_HOLDING))
        assertNull(CallUiMode.from(Call.STATE_NEW))
        assertNull(CallUiMode.from(Call.STATE_DISCONNECTED))
    }

    @Test
    fun isEnded_detectsDisconnectedStates() {
        assertTrue(CallUiMode.isEnded(Call.STATE_DISCONNECTED))
        assertTrue(CallUiMode.isEnded(Call.STATE_DISCONNECTING))
        assertFalse(CallUiMode.isEnded(Call.STATE_ACTIVE))
        assertFalse(CallUiMode.isEnded(Call.STATE_RINGING))
    }

    @Test
    fun formatElapsed_formatsMinutesAndHours() {
        val state = CallUiState(CallUiMode.ACTIVE, startedAtMillis = 1_000_000L)
        assertEquals("00:00", state.formatElapsed(1_000_000L))
        assertEquals("00:00", state.formatElapsed(999_000L))
        assertEquals("00:12", state.formatElapsed(1_012_000L))
        assertEquals("59:59", state.formatElapsed(1_000_000L + 3_599_000L))
        assertEquals("1:00:00", state.formatElapsed(1_000_000L + 3_600_000L))
        assertEquals("1:02:03", state.formatElapsed(1_000_000L + 3_723_000L))
    }

    @Test
    fun inCallService_coversOutgoingAndActiveAndHangup() {
        val service = File("src/main/java/com/example/elderlauncher/phone/call/ElderInCallService.kt").readText()
        assertTrue("服务必须通过 CallUiMode.from 映射全部通话状态", service.contains("CallUiMode.from("))
        assertTrue("服务必须覆盖 onCallAdded", service.contains("override fun onCallAdded"))
        assertTrue("服务必须覆盖 onStateChanged", service.contains("override fun onStateChanged"))
        assertTrue("服务必须覆盖通话结束", service.contains("CallUiMode.isEnded"))
        assertTrue("挂断必须统一走 disconnect", service.contains("call.disconnect()"))
        assertTrue("TTS 播报必须限制在来电振铃", service.contains("mode == CallUiMode.INCOMING && !incomingAnnounced"))
    }

    @Test
    fun callUi_activitySupportsAllModesAndKeepsHangupAvailable() {
        val activity = File("src/main/java/com/example/elderlauncher/ui/IncomingCallActivity.kt").readText()
        for (mode in listOf("CallUiMode.INCOMING", "CallUiMode.DIALING", "CallUiMode.ACTIVE")) {
            assertTrue("界面必须处理 $mode", activity.contains(mode))
        }
        assertTrue("来电必须保留上下两半卡片（上挂断/下接听）", activity.contains("showBigButtons"))
        assertTrue("去电/通话中必须切换到正常大小按钮栏", activity.contains("showControlBar"))
        assertTrue("来电接听按钮必须始终可点", activity.contains("btnAnswer.setOnClickListener"))
        assertTrue("挂断必须始终可点（大卡片与按钮栏双入口）",
            activity.contains("btnReject.setOnClickListener") && activity.contains("btnHangup.setOnClickListener"))
        assertTrue("必须支持免提/听筒切换渲染", activity.contains("renderAudioRoute"))
        assertTrue("通话中必须显示计时", activity.contains("formatElapsed"))
    }

    @Test
    fun inCallService_supportsAudioRouteToggle() {
        val service = File("src/main/java/com/example/elderlauncher/phone/call/ElderInCallService.kt").readText()
        assertTrue("服务必须实现免提/听筒切换", service.contains("toggleSpeakerRoute"))
        assertTrue("切换必须走 InCallService.setAudioRoute", service.contains("setAudioRoute"))
        assertTrue("必须监听音频路由变化同步界面", service.contains("onCallAudioStateChanged"))
        assertTrue("免提状态必须暴露给界面", service.contains("speakerOn"))
    }

    @Test
    fun inCallService_opensSpeakerWhenCallBecomesActive() {
        val service = File("src/main/java/com/example/elderlauncher/phone/call/ElderInCallService.kt").readText()
        assertTrue("进入通话中后必须默认切到免提", service.contains("defaultSpeakerApplied"))
        assertTrue("免提路由必须使用 ROUTE_SPEAKER", service.contains("CallAudioState.ROUTE_SPEAKER"))
        assertTrue("默认免提只能对当前通话生效一次", service.contains("!defaultSpeakerApplied"))
    }

    @Test
    fun settings_defaultDialerEntryRemoved() {
        val layout = File("src/main/res/layout/activity_home_role.xml").readText()
        assertFalse("设置页不得再有「设为默认电话应用」按钮", layout.contains("btnDefaultDialer"))
        assertFalse("页面底部的默认电话提示语应已移除", layout.contains("set_dialer_hint"))
        assertTrue("两个桌面按钮必须相邻", layout.indexOf("btnDefault") < layout.indexOf("btnRestoreHome"))

        val strings = File("src/main/res/values/strings.xml").readText()
        for (removed in listOf("set_default_dialer\"", "dialer_already", "set_default_dialer_guide", "dialer_request_failed", "set_dialer_hint")) {
            assertFalse("入口相关文案应已删除：$removed", strings.contains(removed))
        }
    }
}
