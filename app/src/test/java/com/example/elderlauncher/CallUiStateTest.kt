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
        assertTrue("去电/通话中必须隐藏接听按钮并放大红色挂断", activity.contains("showFullHangup"))
        assertTrue("挂断按钮必须始终可点", activity.contains("btnReject.setOnClickListener"))
        assertTrue("通话中必须显示计时", activity.contains("formatElapsed"))
    }
}
