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
 * 守护的不变量（对齐 1.5 之前验证可用的标准路径）：
 *  1. 已是默认电话应用时不启动任何入口，只提示；
 *  2. 首选 RoleManager.createRequestRoleIntent(ROLE_DIALER) 弹系统角色申请框，
 *     兼容原生 Android 与多数品牌 ROM；
 *  3. 启动入口后给出可操作的 Toast 引导；
 *  4. 角色申请不可用时顺延系统默认应用设置页，再兜底应用详情页；
 *  5. 全都不可用也明确提示，绝不静默失败。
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

    private fun roleIntent(): Intent = Intent("android.app.role.action.REQUEST_ROLE")

    @Test
    fun alreadyDefaultOnlyShowsHintAndStartsNothing() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val used = a.requestDefaultDialer(isDialer = true, roleIntent = roleIntent())

        assertNull("已是默认电话应用时不应启动任何入口", used)
        assertTrue("已是默认电话应用时不应启动 Activity", drainIntents(a).isEmpty())
        assertEquals(
            app.getString(R.string.dialer_already),
            ShadowToast.getTextOfLatestToast()
        )
    }

    @Test
    fun firstClickUsesRoleManagerRequestAndGuidesUser() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val role = roleIntent()
        val used = a.requestDefaultDialer(isDialer = false, roleIntent = role)

        assertEquals("首选应发起 ROLE_DIALER 角色申请", "role", used)
        assertEquals(role, drainIntents(a).single())
        assertEquals(
            "启动后必须给出可操作的引导提示",
            app.getString(R.string.set_default_dialer_guide),
            ShadowToast.getTextOfLatestToast()
        )
    }

    @Test
    fun roleUnavailableFallsBackToDefaultAppsSettings() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val used = a.requestDefaultDialer(isDialer = false, roleIntent = null)

        assertEquals("角色申请不可用应打开系统默认应用设置页", "default_apps", used)
        assertTrue(
            "应启动 ACTION_MANAGE_DEFAULT_APPS_SETTINGS",
            drainIntents(a).any { it.action == Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS }
        )
        assertEquals(
            app.getString(R.string.set_default_dialer_guide),
            ShadowToast.getTextOfLatestToast()
        )
    }

    @Test
    fun roleLaunchFailureFallsBackToDefaultAppsSettings() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val used = a.requestDefaultDialer(
            isDialer = false,
            roleIntent = roleIntent()
        ) { intent ->
            if (intent.action == "android.app.role.action.REQUEST_ROLE") {
                throw android.content.ActivityNotFoundException("role blocked by rom")
            }
            a.startActivity(intent)
        }

        assertEquals("角色申请被 ROM 拦截应顺延默认应用设置页", "default_apps", used)
        assertTrue(
            "兜底应启动 ACTION_MANAGE_DEFAULT_APPS_SETTINGS",
            drainIntents(a).any { it.action == Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS }
        )
    }

    @Test
    fun allSettingsEntriesFailFallsBackToAppDetails() {
        val a = activity()
        drainIntents(a)
        ShadowToast.reset()

        val used = a.requestDefaultDialer(
            isDialer = false,
            roleIntent = null,
            defaultAppsAction = "test.action.UNRESOLVABLE"
        ) { intent ->
            if (intent.action == "test.action.UNRESOLVABLE") {
                throw android.content.ActivityNotFoundException("no activity")
            }
            a.startActivity(intent)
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

        val used = a.requestDefaultDialer(
            isDialer = false,
            roleIntent = null,
            defaultAppsAction = "test.action.X"
        ) {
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
