package com.example.elderlauncher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.elderlauncher.core.CrashLogger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 1.5.9 全仓复核修复回归测试：
 *  1. 贴近保护 WakeLock 带超时并随通话续期；
 *  2. 自启动直达不再用 resolveActivity 预检（Android 11+ 包可见性）；
 *  3. 联系人保存同步落盘，避免头像已转正而记录丢失；
 *  4. 开关 thumb 资源完全本地化，不依赖 Material 私有资源；
 *  5. TTS 初始化与播报并发串行化；
 *  6. 崩溃文件数量受上限约束，不无限累积。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StabilityFixes1_5_9Test {

    private fun src(relative: String): String = File("src/main/$relative").readText()

    /** 源码断言只看代码行，不把注释中的历史说明（如旧 API 名）算成真实引用。 */
    private fun codeOnly(relative: String): String = src(relative).lines()
        .filterNot { line ->
            val t = line.trimStart()
            t.startsWith("*") || t.startsWith("//") || t.startsWith("<!--") || t.startsWith("/*")
        }
        .joinToString("\n")

    @Test
    fun proximityWakeLock_hasTimeoutAndRenewal() {
        val s = codeOnly("java/com/example/elderlauncher/ui/IncomingCallActivity.kt")
        val acquire = s.substringAfter("private fun acquireProximityLock()")
            .substringBefore("private fun renewProximityLock()")
        assertTrue("接近锁必须带超时 acquire，避免异常路径长期黑屏",
            acquire.contains("acquire(PROXIMITY_LOCK_TIMEOUT_MS)"))
        assertTrue("接近锁必须关闭引用计数，否则每分钟续期会叠加引用，挂断后仍持续熄屏",
            acquire.contains("setReferenceCounted(false)"))
        val renew = s.substringAfter("private fun renewProximityLock()")
            .substringBefore("private fun releaseProximityLock()")
        assertTrue("续期必须重新 acquire 带超时的接近锁，避免超时释放后贴近保护失效",
            renew.contains("lock.acquire(PROXIMITY_LOCK_TIMEOUT_MS)"))
        assertFalse("续期不得用 isHeld 拦截：上一次超时已自动释放时就再也获取不到",
            renew.contains("isHeld"))
    }

    @Test
    fun autostart_doesNotPrecheckWithResolveActivity() {
        val body = codeOnly("java/com/example/elderlauncher/ui/settings/PermissionSection.kt")
            .substringAfter("private fun openAutostart()")
            .substringBefore("internal fun requestIgnoreBattery")
        assertFalse("Android 11+ 包可见性会让预检恒为 null，不得用 resolveActivity 拦掉直达入口",
            body.contains("resolveActivity"))
        assertTrue("仍须直接尝试启动显式组件", body.contains("activity.startActivity(intent)"))
    }

    @Test
    fun localContactsSet_commitsSynchronously() {
        val s = src("java/com/example/elderlauncher/data/LocalContacts.kt")
        val body = s.substringAfter("fun set(ctx: Context, i: Int, c: Contact)")
            .substringBefore("fun delete(")
        assertTrue("联系人保存须同步 commit，与头像转正保持一致",
            body.contains(".commit()") && !body.contains(".apply()"))
    }

    @Test
    fun switchThumbResources_areSelfContained() {
        val selector = codeOnly("res/drawable/settings_switch_thumb_selector.xml")
        assertFalse("不得引用 Material 私有 drawable", selector.contains("@drawable/mtrl_switch_thumb_"))
        for (name in listOf(
            "elder_switch_thumb_checked.xml",
            "elder_switch_thumb_unchecked.xml",
            "elder_switch_thumb_unchecked_checked.xml",
            "elder_switch_thumb_checked_unchecked.xml"
        )) {
            assertTrue("缺少本地化 drawable $name",
                File("src/main/res/drawable/$name").isFile)
        }
        assertTrue("缺少本地化插值器",
            File("src/main/res/interpolator/elder_switch_morph.xml").isFile)
    }

    @Test
    fun ttsManager_serializesInitAndSpeak() {
        val s = src("java/com/example/elderlauncher/core/TtsManager.kt")
        for (sig in listOf(
            "fun init(context: Context)",
            "fun speak(text: String)",
            "fun speakNow(context: Context, text: String)",
            "fun stopSpeaking()",
            "fun shutdown()"
        )) {
            val body = s.substringAfter(sig).take(80)
            assertTrue("$sig 必须同步，避免并发创建多个 TextToSpeech 实例",
                body.contains("@Synchronized") || s.substringBefore(sig).takeLast(40).contains("@Synchronized"))
        }
    }

    @Test
    fun crashLogger_capsCrashFileCount() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val dir = CrashLogger.dirFor(app)
        dir.listFiles()?.filter { it.name.startsWith("crash-") }?.forEach { it.delete() }
        repeat(12) { i ->
            File(dir, "crash-20260101-00%02d00.txt".format(i)).writeText("dummy $i")
        }
        assertEquals("造数：应有 12 个崩溃文件", 12,
            dir.listFiles()?.count { it.name.startsWith("crash-") })

        CrashLogger.exportPendingCrashes(app)

        val remain = dir.listFiles()?.count { it.name.startsWith("crash-") } ?: 0
        assertTrue("崩溃文件应受 8 个上限约束，实际剩余 $remain", remain <= 8)
        dir.listFiles()?.filter { it.name.startsWith("crash-") }?.forEach { it.delete() }
    }
}
