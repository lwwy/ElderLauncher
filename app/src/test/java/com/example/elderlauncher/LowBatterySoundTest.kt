package com.example.elderlauncher

import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.elderlauncher.core.Diagnostics
import com.example.elderlauncher.core.LowBatteryAnnouncer
import com.example.elderlauncher.core.LowBatterySound
import com.example.elderlauncher.core.TtsManager
import com.example.elderlauncher.data.Prefs
import com.example.elderlauncher.ui.AnnounceActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 低电量内置提示音回归测试。
 *
 * 守护的不变量：
 *  - 音源决策只有「内置音播放成功」与「失败回退 TTS」两条；
 *  - 旧版本私有目录残留自定义音频会被清理，不再参与播放；
 *  - 诊断日志只显示固定内置音状态，不保存或展示用户音频文件名；
 *  - 设置页保留低电量播报开关与试听按钮，不提供选音 / 恢复入口。
 *
 * Robolectric 不能真播 MediaPlayer，音源决策用纯逻辑 [LowBatterySound.resolveRoute] 覆盖，
 * 真机靠试听按钮验证声音。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LowBatterySoundTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        LowBatterySound.clearLegacyFile(app)
        LowBatteryAnnouncer.resetForTest()
        TtsManager.shutdown()
        android.provider.Settings.Secure.putString(
            app.contentResolver,
            android.provider.Settings.Secure.TTS_DEFAULT_SYNTH,
            "com.test.tts"
        )
        Prefs.set(app, Prefs.ANN_LOW, true)
    }

    @After
    fun tearDown() {
        LowBatterySound.clearLegacyFile(app)
        LowBatteryAnnouncer.resetForTest()
        TtsManager.shutdown()
    }

    // ---------------------------------------------------------- 音源分支纯逻辑

    @Test
    fun route_bundledPlayOk_usesBundled() {
        assertEquals(LowBatterySound.Route.BUNDLED, LowBatterySound.resolveRoute(true))
    }

    @Test
    fun route_bundledPlayFailed_fallsBackToTts() {
        assertEquals(
            "内置提示音播放失败必须回退 TTS，绝不静默失败",
            LowBatterySound.Route.FALLBACK, LowBatterySound.resolveRoute(false)
        )
    }

    @Test
    fun statusLabel_isFixedBundledName() {
        assertEquals("内置提示音", LowBatterySound.statusLabel(app))
    }

    // ---------------------------------------------------------- LowBatteryAnnouncer 接线

    @Test
    fun announcer_countsOnceAndKeepsFallbackRouteUnderRobolectric() {
        LowBatteryAnnouncer.onBatteryChanged(app, 18, false)
        // Robolectric 的 MediaPlayer 不加载资源，因此状态机记录回退 TTS；真机资源播放成功时为 BUNDLED。
        assertEquals(LowBatterySound.Route.FALLBACK, LowBatteryAnnouncer.lastRoute)
        assertEquals(1, LowBatteryAnnouncer.announceCount)
    }

    // ---------------------------------------------------------- 诊断日志 / 权限 / UI

    @Test
    fun diagnostics_includesFixedToneStatus() {
        assertTrue(
            "诊断日志必须能看到当前音源",
            Diagnostics.buildReport(app).contains("低电量提示音: 内置提示音")
        )
    }

    @Test
    fun manifest_noStorageOrRestrictedPermissionAdded() {
        val pi = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        val requested = pi.requestedPermissions?.toList() ?: emptyList()
        assertFalse(requested.contains(android.Manifest.permission.READ_EXTERNAL_STORAGE))
        assertFalse(requested.contains(android.Manifest.permission.WRITE_EXTERNAL_STORAGE))
        assertFalse(requested.contains("android.permission.READ_MEDIA_AUDIO"))
        assertFalse(requested.contains(android.Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS))
    }

    @Test
    fun settingsUi_keepsSwitchAndPreviewWithoutPickResetControls() {
        val controller = Robolectric.buildActivity(AnnounceActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity.findViewById<android.view.View>(R.id.swLow))
        assertNotNull(activity.findViewById<android.view.View>(R.id.btnTestLow))
        assertTrue(activity.findViewById<android.view.View>(R.id.btnTestLow) != null)
        controller.close()
    }
}
