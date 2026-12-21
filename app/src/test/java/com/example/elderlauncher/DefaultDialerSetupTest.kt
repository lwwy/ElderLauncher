package com.example.elderlauncher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.elderlauncher.ui.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * 「设为默认电话应用」入口的回归测试。
 *
 * 守护的不变量（与默认桌面 DefaultHomeSetupTest 同源）：
 *  1. 已是默认电话应用时不启动任何入口，只提示；
 *  2. 点击直接打开系统「默认应用」设置页（含电话应用条目）——绝不再走会被 ROM
 *     静默拦截的 RoleManager.createRequestRoleIntent，避免「点击没反应」；
 *  3. 启动设置页后给出可操作的 Toast 引导；
 *  4. 默认应用页打不开时兜底应用详情页；全都不可用也明确提示，绝不静默失败。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DefaultDialerSetupTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ShadowToast.reset()
    }

    private fun activity(): SettingsActivity =
        Robolectric.buildActivity(SettingsActivity::class.java).setup().get()

    private fun drainIntents(a: Activity): List<Intent> {
        val out = mutableListOf<Intent>()
        var i = shadowOf(a).nextStartedActivity
        while (i != null) {
            out.add(i)
            i = shadowOf(a).nextStartedActivity
        }
        return out
    }

    @Test
    fun alreadyDefaultOnlyShowsHintAndStartsNothing() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val used = a.requestDefaultDialer(isDialer = true)

        assertNull("已是默认电话应用时不应启动任何入口", used)
        assertTrue("已是默认电话应用时不应启动 Activity", drainIntents(a).isEmpty())
        assertEquals(
            app.getString(R.string.dialer_already),
            ShadowToast.getTextOfLatestToast()
        )
    }

    @Test
    fun firstClickOpensDefaultAppsSettingsAndGuidesUser() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val used = a.requestDefaultDialer(isDialer = false)

        assertEquals("点击应直接打开系统默认应用设置页", "default_apps", used)
        assertTrue(
            "应启动 ACTION_MANAGE_DEFAULT_APPS_SETTINGS",
            drainIntents(a).any { it.action == Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS }
        )
        assertEquals(
            "启动后必须给出可操作的引导提示",
            app.getString(R.string.set_default_dialer_guide),
            ShadowToast.getTextOfLatestToast()
        )
    }

    @Test
    fun neverUsesRoleManagerRequestIntent() {
        val a = activity()
        drainIntents(a)
        val launched = mutableListOf<Intent>()
        a.requestDefaultDialer(isDialer = false, launch = { launched.add(it) })

        assertTrue(
            "绝不能启动会被 ROM 静默拦截的 RoleManager 角色申请",
            launched.none { it.action == "android.app.role.action.REQUEST_ROLE" }
        )
        assertEquals(1, launched.size)
        assertEquals(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, launched.first().action)
    }

    @Test
    fun defaultAppsFailureFallsBackToAppDetails() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val used = a.requestDefaultDialer(
            isDialer = false,
            defaultAppsAction = "test.action.UNRESOLVABLE"
        ) { intent ->
            // 模拟默认应用页启动失败：只有应用详情页能启动
            if (intent.action == "test.action.UNRESOLVABLE") {
                throw android.content.ActivityNotFoundException("no activity")
            }
            shadowOf(a).startActivity(intent)
        }

        assertEquals("默认应用页失败应兜底应用详情页", "app_details", used)
        assertTrue(
            "兜底应启动应用详情页",
            drainIntents(a).any { it.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS }
        )
    }

    @Test
    fun allEntriesFailStillGivesVisibleFeedback() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val used = a.requestDefaultDialer(isDialer = false, defaultAppsAction = "test.action.X") {
            throw android.content.ActivityNotFoundException("no activity")
        }

        assertNull("所有入口失败应返回 null", used)
        assertEquals(
            app.getString(R.string.dialer_request_failed),
            ShadowToast.getTextOfLatestToast()
        )
    }

    @Test
    fun guideTextPointsToPhoneEntryInDefaultApps() {
        val guide = app.getString(R.string.set_default_dialer_guide)
        assertTrue("引导文案应提到「电话应用」条目", guide.contains("电话应用"))
        assertTrue("引导文案应提到选择「老人桌面」", guide.contains("老人桌面"))
    }
}
