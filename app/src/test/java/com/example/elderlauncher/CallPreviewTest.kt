package com.example.elderlauncher

import android.app.Application
import android.content.Intent
import android.view.View
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.phone.call.CallPreview
import com.example.elderlauncher.phone.call.CallUiMode
import com.example.elderlauncher.phone.call.CallUiState
import com.example.elderlauncher.ui.HomeRoleActivity
import com.example.elderlauncher.ui.IncomingCallActivity
import com.example.elderlauncher.ui.MockCallPreviewActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 通话界面预览（测试入口）回归：
 *  1. 三种场景（有头像 / 无头像 / 陌生来电）的数据映射正确；
 *  2. 设置页底部三个按钮拉起通话界面并带 mock 场景 extras；
 *  3. 预览模式不绑定真实 Telecom 服务，接听只在本地切到 ACTIVE，挂断只关闭页面；
 *  4. 真实来电链路（服务注册、answer / disconnect、免提切换）源码仍保留，未被预览分支破坏。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallPreviewTest {

    // ------------------------------------------------------------------
    // 纯数据映射（不依赖 Android 框架）
    // ------------------------------------------------------------------

    @Test
    fun avatarScenarioKeepsContactAndUsesSlotZero() {
        val state = CallPreview.incomingState(
            CallPreview.SCENARIO_AVATAR, "王阿姨", "13800000000"
        )
        assertEquals(CallUiMode.INCOMING, state.mode)
        assertEquals("王阿姨", state.name)
        assertEquals("13800000000", state.number)
        assertEquals(CallPreview.CONTACT_SLOT, state.avatarSlot)
    }

    @Test
    fun noAvatarScenarioKeepsContactAndHidesPlaceholder() {
        val state = CallPreview.incomingState(
            CallPreview.SCENARIO_NO_AVATAR, "李叔", "13900000000"
        )
        assertEquals(CallUiMode.INCOMING, state.mode)
        assertEquals("李叔", state.name)
        assertEquals("13900000000", state.number)
        assertEquals(-1, state.avatarSlot)
    }

    @Test
    fun unknownScenarioKeepsNumberAndHidesNamePlaceholder() {
        val state = CallPreview.incomingState(
            CallPreview.SCENARIO_UNKNOWN, "王阿姨", "13800000000"
        )
        assertEquals(CallUiMode.INCOMING, state.mode)
        assertNull(state.name)
        assertEquals("13800138000", state.number)
        assertEquals(-1, state.avatarSlot)
    }

    @Test
    fun blankNameIsNormalizedToNull() {
        val state = CallPreview.incomingState(
            CallPreview.SCENARIO_AVATAR, "   ", "13800000000"
        )
        assertNull(state.name)
    }

    @Test
    fun unknownScenarioCodeFallsBackToUnknown() {
        val state = CallPreview.incomingState(99, null, null)
        assertEquals(CallUiMode.INCOMING, state.mode)
        assertNull(state.name)
        assertEquals(-1, state.avatarSlot)
    }

    @Test
    fun dialingScenarioMapsToDialingMode() {
        val state = CallPreview.incomingState(
            CallPreview.SCENARIO_AVATAR, "王阿姨", "13800000000", CallUiMode.DIALING
        )
        assertEquals(CallUiMode.DIALING, state.mode)
        assertEquals("王阿姨", state.name)
        assertEquals("13800000000", state.number)
        assertEquals(CallPreview.CONTACT_SLOT, state.avatarSlot)
    }

    // ------------------------------------------------------------------
    // 布局 / 文案 / 源码守护
    // ------------------------------------------------------------------

    @Test
    fun homeRoleLayoutDeclaresPreviewSecondaryEntryBelowRestoreHome() {
        val layout = File("src/main/res/layout/activity_home_role.xml").readText()
        assertTrue(layout.contains("rowMockCallPreview"))
        assertFalse("主页上方不应保留预览分隔横线", layout.contains("settingsDivider"))
        assertTrue(
            "预览入口必须排在恢复桌面按钮之后",
            layout.indexOf("btnRestoreHome") < layout.indexOf("rowMockCallPreview")
        )
        assertFalse("主页不应保留预览使用说明小字", layout.contains("mock_call_tip"))

        val previewLayout = File("src/main/res/layout/activity_mock_call.xml").readText()
        assertTrue(previewLayout.contains("btnMockCallAvatar"))
        assertTrue(previewLayout.contains("btnMockCallNoAvatar"))
        assertTrue(previewLayout.contains("btnMockCallUnknown"))
        assertTrue(previewLayout.contains("btnMockCallDialing"))
        assertFalse("二级页不应保留单独的贴近 / 远离模拟入口", previewLayout.contains("btnMockProximity"))
        assertFalse("二级页不应再保留预览说明文字", previewLayout.contains("mock_call_tip"))
    }

    @Test
    fun stringsDeclarePreviewCopy() {
        val strings = File("src/main/res/values/strings.xml").readText()
        for (key in listOf(
            "mock_call_title", "mock_call_tip", "mock_call_with_avatar",
            "mock_call_no_avatar", "mock_call_unknown", "mock_call_dialing"
        )) {
            assertTrue("缺少文案 $key", strings.contains("<string name=\"$key\""))
        }
    }

    @Test
    fun activityMockModeSkipsRealServiceCalls() {
        val src = File("src/main/java/com/example/elderlauncher/ui/IncomingCallActivity.kt").readText()
        assertTrue(src.contains("CallPreview.EXTRA_MOCK_PREVIEW"))
        assertTrue("mock 接听走本地 answerMockCall", src.contains("answerMockCall"))
        // 真实服务调用仍保留在非 mock 分支，来电链路不得被预览分支覆盖
        assertTrue(src.contains("ElderInCallService.answerCurrent()"))
        assertTrue(src.contains("ElderInCallService.rejectCurrent()"))
        assertTrue(src.contains("ElderInCallService.onUiReady(this)"))
    }

    @Test
    fun sectionOpensPreviewSecondaryActivity() {
        val src = File("src/main/java/com/example/elderlauncher/ui/settings/HomeRoleSection.kt").readText()
        assertTrue(src.contains("rowMockCallPreview"))
        assertTrue(src.contains("MockCallPreviewActivity"))
    }

    // ------------------------------------------------------------------
    // Robolectric：按钮 → Intent extras；预览 Activity 存活与本地接听切换
    // ------------------------------------------------------------------

    private fun drainIntents(activity: android.app.Activity) {
        var intent = shadowOf(activity).nextStartedActivity
        while (intent != null) intent = shadowOf(activity).nextStartedActivity
    }

    private fun getSpeakerOnLabel(activity: android.app.Activity): String =
        activity.getString(R.string.call_audio_speaker_on)

    private fun speakerButton(activity: android.app.Activity): com.google.android.material.button.MaterialButton? =
        activity.findViewById(R.id.btnAudioRoute)

    @Test
    fun previewSecondaryButtonOpensMockActivity() {
        ApplicationProvider.getApplicationContext<Application>()
        val homeRole = Robolectric.buildActivity(HomeRoleActivity::class.java).setup().get()
        val shadow = shadowOf(homeRole)
        homeRole.findViewById<View>(R.id.rowMockCallPreview).performClick()
        val intent = shadow.nextStartedActivity
        assertNotNull("预览入口必须打开二级预览页", intent)
        assertEquals(MockCallPreviewActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun mockPreviewButtonsLaunchCallActivityWithMockExtras() {
        ApplicationProvider.getApplicationContext<Application>()
        val activity = Robolectric.buildActivity(MockCallPreviewActivity::class.java).setup().get()
        val shadow = shadowOf(activity)
        val cases = listOf(
            R.id.btnMockCallAvatar to CallPreview.SCENARIO_AVATAR to CallUiMode.INCOMING,
            R.id.btnMockCallNoAvatar to CallPreview.SCENARIO_NO_AVATAR to CallUiMode.INCOMING,
            R.id.btnMockCallUnknown to CallPreview.SCENARIO_UNKNOWN to CallUiMode.INCOMING,
            R.id.btnMockCallDialing to CallPreview.SCENARIO_AVATAR to CallUiMode.DIALING
        )
        for ((pair, mode) in cases) {
            val id = pair.first
            val scenario = pair.second
            drainIntents(activity)
            activity.findViewById<View>(id).performClick()
            val intent = shadow.nextStartedActivity
            assertNotNull("场景 $scenario 必须拉起通话界面", intent)
            assertEquals(IncomingCallActivity::class.java.name, intent.component?.className)
            assertTrue(intent.getBooleanExtra(CallPreview.EXTRA_MOCK_PREVIEW, false))
            assertEquals(scenario, intent.getIntExtra(CallPreview.EXTRA_SCENARIO, -1))
            assertEquals(mode, intent.getIntExtra(CallPreview.EXTRA_MOCK_MODE, CallUiMode.INCOMING))
        }
    }

    @Test
    fun mockActivityRendersWithoutBindingServiceAndStaysAlive() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(context, IncomingCallActivity::class.java).apply {
            putExtra(CallPreview.EXTRA_MOCK_PREVIEW, true)
            putExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_UNKNOWN)
        }
        val activity = Robolectric.buildActivity(IncomingCallActivity::class.java, intent).setup().get()
        assertFalse("预览界面不得因服务无通话而 finish", activity.isFinishing)
        assertEquals("未贴近传感器时来电预览整页不得变暗", 1f, activity.findViewById<View>(R.id.callRoot).alpha, 0.001f)
        assertNotNull(activity.findViewById<View>(R.id.tvCallerName))
        assertTrue("陌生来电姓名行必须隐藏", activity.findViewById<View>(R.id.tvCallerName).visibility == View.GONE)
        assertTrue("陌生来电头像占位图必须隐藏", activity.findViewById<View>(R.id.imgCallAvatar).visibility == View.GONE)
        val numberView = activity.findViewById<View>(R.id.tvCallerNumber)
        assertTrue("陌生来电号码行必须显示", numberView.visibility == View.VISIBLE)
        assertTrue("陌生来电保留「来电」状态文字", activity.findViewById<View>(R.id.tvCallState).visibility == View.VISIBLE)

        // 本地「接听」：切到通话中按钮栏，不调用 Telecom answer
        activity.findViewById<View>(R.id.btnAnswer).performClick()
        assertFalse(activity.isFinishing)
        assertNotNull(activity.findViewById<View>(R.id.callControlBar))
    }

    @Test
    fun unknownAnnounceSpeaksNumberInsteadOfGenericCaller() {
        val unknown = CallUiState(CallUiMode.INCOMING, "13800138000", null, -1)
        val activity = Robolectric.buildActivity(IncomingCallActivity::class.java).setup().get()
        val announce = activity.incomingAnnounce(unknown)
        assertTrue("陌生来电应播报号码", announce.startsWith("13800138000 打来电话"))
        assertFalse("不应再用「有人来电」兜底播报号码场景", announce.startsWith("有人来电"))

        val named = CallUiState(CallUiMode.INCOMING, "13800000000", "王阿姨", 0)
        assertEquals("王阿姨 打来电话，请接听", activity.incomingAnnounce(named))
    }

    @Test
    fun proximityNearDimsPreviewDisablesTouchAndRestoresWhenFar() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        LocalContacts.set(context, CallPreview.CONTACT_SLOT, LocalContacts.Contact("王阿姨", "13800000000"))
        val testAvatar = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
        LocalContacts.saveAvatar(context, CallPreview.CONTACT_SLOT, testAvatar)
        try {
            val intent = Intent(context, IncomingCallActivity::class.java).apply {
                putExtra(CallPreview.EXTRA_MOCK_PREVIEW, true)
                putExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_AVATAR)
                putExtra(CallPreview.EXTRA_MOCK_MODE, CallUiMode.ACTIVE)
            }
            val activity = Robolectric.buildActivity(IncomingCallActivity::class.java, intent).setup().get()
            val root = activity.findViewById<View>(R.id.callRoot)

            assertEquals("远离时预览整页应保持不透明", 1f, root.alpha, 0.001f)
            assertTrue("远离时挂断按钮应可退出测试", activity.findViewById<View>(R.id.btnHangup).isEnabled)
            assertTrue("远离时免提按钮应可操作", activity.findViewById<View>(R.id.btnAudioRoute).isEnabled)

            activity.setMockProximityNear(true)
            assertEquals("贴近时预览整页变暗模拟黑屏", 0.35f, root.alpha, 0.001f)
            assertFalse("贴近时挂断按钮应禁用", activity.findViewById<View>(R.id.btnHangup).isEnabled)
            assertFalse("贴近时免提按钮应禁用", activity.findViewById<View>(R.id.btnAudioRoute).isEnabled)

            activity.setMockProximityNear(false)
            assertEquals("远离后预览整页恢复不透明", 1f, root.alpha, 0.001f)
            assertTrue("离开传感器后挂断按钮恢复可用，可退出测试", activity.findViewById<View>(R.id.btnHangup).isEnabled)
            assertTrue("离开传感器后免提按钮恢复可用", activity.findViewById<View>(R.id.btnAudioRoute).isEnabled)
        } finally {
            LocalContacts.delete(context, CallPreview.CONTACT_SLOT)
        }
    }

    @Test
    fun proximityDistanceThresholdTreatsMaxRangeAsFar() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(context, IncomingCallActivity::class.java).apply {
            putExtra(CallPreview.EXTRA_MOCK_PREVIEW, true)
            putExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_UNKNOWN)
            putExtra(CallPreview.EXTRA_MOCK_MODE, CallUiMode.ACTIVE)
        }
        val activity = Robolectric.buildActivity(IncomingCallActivity::class.java, intent).setup().get()

        // 二进制传感器远离时上报最大量程，不能再判为贴近；近距离与中等距离才判贴近。
        assertFalse("距离等于最大量程应为远离", activity.proximityIsNear(5f, 5f))
        assertTrue("零距离应为贴近", activity.proximityIsNear(0f, 5f))
        assertTrue("小于量程应为贴近", activity.proximityIsNear(2.5f, 5f))
        assertFalse("量程无效时应按远离处理", activity.proximityIsNear(0f, 0f))
    }

    @Test
    fun mockPreviewBackPressFinishesAsSafetyExit() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(context, IncomingCallActivity::class.java).apply {
            putExtra(CallPreview.EXTRA_MOCK_PREVIEW, true)
            putExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_UNKNOWN)
            putExtra(CallPreview.EXTRA_MOCK_MODE, CallUiMode.ACTIVE)
        }
        val activity = Robolectric.buildActivity(IncomingCallActivity::class.java, intent).setup().get()
        activity.onBackPressedDispatcher.onBackPressed()
        assertTrue("预览模式返回应作为兜底退出测试", activity.isFinishing)
    }

    @Test
    fun dialingPreviewRendersControlBarAndKeepsAvatarRule() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        LocalContacts.set(context, CallPreview.CONTACT_SLOT, LocalContacts.Contact("王阿姨", "13800000000"))
        val testAvatar = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
        LocalContacts.saveAvatar(context, CallPreview.CONTACT_SLOT, testAvatar)
        try {
            val intent = Intent(context, IncomingCallActivity::class.java).apply {
                putExtra(CallPreview.EXTRA_MOCK_PREVIEW, true)
                putExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_AVATAR)
                putExtra(CallPreview.EXTRA_MOCK_MODE, CallUiMode.DIALING)
            }
            val activity = Robolectric.buildActivity(IncomingCallActivity::class.java, intent).setup().get()
            assertEquals("拨号中未贴近传感器时整页不得变暗", 1f, activity.findViewById<View>(R.id.callRoot).alpha, 0.001f)
            assertTrue("拨号中头像必须显示", activity.findViewById<View>(R.id.imgCallAvatar).visibility == View.VISIBLE)
            assertTrue("拨号中有头像时号码必须隐藏", activity.findViewById<View>(R.id.tvCallerNumber).visibility == View.GONE)
            assertNotNull("拨号中必须显示通话控制栏", activity.findViewById<View>(R.id.callControlBar))

            // 去电预览：拨号几秒后自动模拟接通进入通话中，免提默认开启
            org.robolectric.shadows.ShadowLooper.idleMainLooper(3000L)
            assertTrue("自动接通后必须保留头像", activity.findViewById<View>(R.id.imgCallAvatar).visibility == View.VISIBLE)
            assertTrue("自动接通后号码仍隐藏", activity.findViewById<View>(R.id.tvCallerNumber).visibility == View.GONE)
            assertTrue("自动接通后免提默认开启", speakerButton(activity)?.text == getSpeakerOnLabel(activity))
        } finally {
            LocalContacts.delete(context, CallPreview.CONTACT_SLOT)
        }
    }

    @Test
    fun activeCallWithAvatarHidesNumberAndKeepsAvatar() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        // 给预览槽位 0 写入联系人记录和一张测试头像，使「有头像」场景稳定加载到照片与号码。
        LocalContacts.set(context, CallPreview.CONTACT_SLOT, LocalContacts.Contact("王阿姨", "13800000000"))
        val testAvatar = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
        LocalContacts.saveAvatar(context, CallPreview.CONTACT_SLOT, testAvatar)
        try {
            val intent = Intent(context, IncomingCallActivity::class.java).apply {
                putExtra(CallPreview.EXTRA_MOCK_PREVIEW, true)
                putExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_AVATAR)
            }
            val activity = Robolectric.buildActivity(IncomingCallActivity::class.java, intent).setup().get()

            // 来电阶段：有头像联系人号码即隐藏，预览与真机走同一套规则；「来电」状态文字只在无头像时保留
            assertTrue("来电阶段头像必须显示", activity.findViewById<View>(R.id.imgCallAvatar).visibility == View.VISIBLE)
            assertTrue("来电中有头像时号码必须隐藏", activity.findViewById<View>(R.id.tvCallerNumber).visibility == View.GONE)
            assertTrue("有头像时「来电」状态文字必须隐藏", activity.findViewById<View>(R.id.tvCallState).visibility == View.GONE)

            // 本地接听进入通话中：头像保留，号码隐藏，界面重点展示头像；接通后免提默认开启
            activity.findViewById<View>(R.id.btnAnswer).performClick()
            assertTrue("通话中头像必须保留", activity.findViewById<View>(R.id.imgCallAvatar).visibility == View.VISIBLE)
            assertTrue("通话中有头像时号码必须隐藏", activity.findViewById<View>(R.id.tvCallerNumber).visibility == View.GONE)
            assertTrue("预览接通后免提默认开启", speakerButton(activity)?.text == getSpeakerOnLabel(activity))
        } finally {
            LocalContacts.delete(context, CallPreview.CONTACT_SLOT)
        }
    }
}
