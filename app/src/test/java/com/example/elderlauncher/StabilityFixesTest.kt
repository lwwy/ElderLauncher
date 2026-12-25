package com.example.elderlauncher

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.example.elderlauncher.core.LowBatteryAnnouncer
import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.data.Prefs
import com.example.elderlauncher.phone.call.CallPreview
import com.example.elderlauncher.phone.call.CallUiMode
import com.example.elderlauncher.ui.ContactEditActivity
import com.example.elderlauncher.ui.IncomingCallActivity
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

/**
 * 1.5.7 稳定性修复回归测试：
 *  1. 通话预览不得污染真实来电界面（singleTop 复用时清空 mockMode 与预览任务）；
 *  2. 头像仅在点「保存」后才生效，取消编辑不替换也不留孤立文件；
 *  3. 联系人排序头像与姓名/号码保持对齐，失败不吞异常；
 *  4. 快速拒接后由 onCallEnded 统一清理，不再残留延迟播报；
 *  5. 低电量提醒状态跨进程持久化、时钟回拨钳制；
 *  6. 通话计时使用单调时钟；
 *  7. 低电量哨兵满电/充电不唤醒（在 LowBatteryAlarmSchedulerTest 覆盖）；
 *  8. API 24 兼容：头像移动不依赖 API 26 的 NIO 文件接口。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StabilityFixesTest {

    private lateinit var app: Application

    private companion object {
        /** 1x1 合法 PNG，Robolectric BitmapFactory 能真实解析 */
        val PNG_1X1 = intArrayOf(
            0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4,
            0x89, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x44, 0x41,
            0x54, 0x78, 0xDA, 0x63, 0xFC, 0xCF, 0xC0, 0x50,
            0x0F, 0x00, 0x04, 0x85, 0x01, 0x80, 0x84, 0xA9,
            0x8C, 0x21, 0x00, 0x00, 0x00, 0x00, 0x49, 0x45,
            0x4E, 0x44, 0xAE, 0x42, 0x60, 0x82
        ).map { it.toByte() }.toByteArray()
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        for (i in 0 until LocalContacts.COUNT) LocalContacts.delete(app, i)
        LowBatteryAnnouncer.resetForTest()
        Prefs.set(app, Prefs.ANN_LOW, true)
    }

    @After
    fun tearDown() {
        for (i in 0 until LocalContacts.COUNT) LocalContacts.delete(app, i)
        LowBatteryAnnouncer.resetForTest()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> readField(target: Any, name: String): T {
        val f = target.javaClass.getDeclaredField(name).apply { isAccessible = true }
        return f.get(target) as T
    }

    private fun <T> readStaticField(clazz: Class<*>, name: String): T {
        val f = clazz.getDeclaredField(name).apply { isAccessible = true }
        return f.get(null) as T
    }

    private fun <T> writeStaticField(clazz: Class<*>, name: String, value: T) {
        clazz.getDeclaredField(name).apply { isAccessible = true }.set(null, value)
    }

    private fun fixedNoon(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    // ------------------------------------------------------------------ 1. 预览污染

    @Test
    fun onNewIntent_realCallAfterPreview_resetsMockModeAndPreviewTasks() {
        val previewIntent = Intent(app, IncomingCallActivity::class.java)
            .putExtra(CallPreview.EXTRA_MOCK_PREVIEW, true)
            .putExtra(CallPreview.EXTRA_SCENARIO, CallPreview.SCENARIO_AVATAR)
            .putExtra(CallPreview.EXTRA_MOCK_MODE, CallUiMode.INCOMING)
        val controller = Robolectric.buildActivity(IncomingCallActivity::class.java, previewIntent)
            .create().visible()
        val activity = controller.get()

        assertTrue("初始应处于预览模式", readField<Boolean>(activity, "mockMode"))
        // 模拟预览中已点过接听、开启免提、贴近变暗
        activity.findViewById<View>(R.id.btnAnswer).performClick()
        assertFalse("预览接听后接听按钮会被禁点", activity.findViewById<View>(R.id.btnAnswer).isClickable)
        activity.setMockProximityNear(true)
        assertEquals(0.35f, activity.findViewById<View>(R.id.callRoot).alpha)

        // 预览中途收到真实来电（singleTop 复用同一实例）
        val realIntent = Intent(app, IncomingCallActivity::class.java)
            .putExtra(IncomingCallActivity.EXTRA_NUMBER, "13800138000")
        controller.newIntent(realIntent)

        assertFalse("真实来电必须把 mockMode 复位为 false", readField<Boolean>(activity, "mockMode"))
        assertNull("预览状态必须清空", readField<Any?>(activity, "mockState"))
        assertNull("预览自动接通任务必须取消", readField<Any?>(activity, "mockHangupRunnable"))
        assertNull("预览延迟播报任务必须取消", readField<Any?>(activity, "mockAnnounceRunnable"))
        assertTrue("接听按钮必须恢复可点", activity.findViewById<View>(R.id.btnAnswer).isClickable)
        assertEquals("贴近变暗必须复位", 1f, activity.findViewById<View>(R.id.callRoot).alpha)
        assertTrue("服务无当前通话时，真实来电分支应关闭残留的预览页面",
            activity.isFinishing)
        controller.close()
    }

    // ------------------------------------------------------------------ 2. 头像保存前不生效

    private fun startEdit(slot: Int): ActivityController<ContactEditActivity> {
        val intent = Intent(app, ContactEditActivity::class.java)
            .putExtra(ContactEditActivity.EXTRA_SLOT, slot)
        return Robolectric.buildActivity(ContactEditActivity::class.java, intent)
            .create().visible()
    }

    /** 模拟相册 / 拍照回调：仅写入待提交临时头像 */
    private fun simulatePickAvatar(activity: ContactEditActivity, slot: Int) {
        val method = ContactEditActivity::class.java.getDeclaredMethod("setPendingAvatar", Bitmap::class.java)
            .apply { isAccessible = true }
        method.invoke(activity, Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888))
        assertTrue("应写入待提交临时文件", LocalContacts.pendingAvatarFile(app, slot).isFile)
    }

    @Test
    fun avatar_cancelEdit_leavesExistingAvatarUntouchedAndCleansPending() {
        val slot = 0
        val original = byteArrayOf(1, 2, 3, 4, 5)
        LocalContacts.avatarFile(app, slot).writeBytes(original)
        LocalContacts.set(app, slot, LocalContacts.Contact("甲", "10010"))
        LocalContacts.invalidateAvatarCache()
        // 先确保正式头像能被解码缓存
        LocalContacts.loadAvatar(app, slot)

        val controller = startEdit(slot)
        val activity = controller.get()
        simulatePickAvatar(activity, slot)

        assertArrayEquals("取消前正式头像文件不得被替换", original,
            LocalContacts.avatarFile(app, slot).readBytes())

        // 模拟点返回按钮退出（含清理待提交头像）
        activity.findViewById<View>(R.id.btnEditBack).performClick()
        controller.pause().stop().destroy()
        assertFalse("取消编辑后待提交临时文件必须删除",
            LocalContacts.pendingAvatarFile(app, slot).exists())
        assertArrayEquals("取消编辑后正式头像必须保持原样", original,
            LocalContacts.avatarFile(app, slot).readBytes())
        assertEquals("联系人姓名未被改动", "甲", LocalContacts.get(app, slot)?.name)
        assertEquals("联系人电话未被改动", "10010", LocalContacts.get(app, slot)?.phone)
    }

    @Test
    fun avatar_saveCommitsPendingAvatarAndClearsTemp() {
        val slot = 1
        val controller = startEdit(slot)
        val activity = controller.get()
        activity.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etName)
            .setText("乙")
        activity.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etPhone)
            .setText("10086")
        simulatePickAvatar(activity, slot)

        activity.findViewById<View>(R.id.btnSave).performClick()
        controller.pause().stop().destroy()

        assertEquals("保存后联系人应写入", "乙", LocalContacts.get(app, slot)?.name)
        assertTrue("保存后待提交头像应转正为正式头像", LocalContacts.avatarFile(app, slot).isFile)
        assertFalse("转正后临时文件应删除", LocalContacts.pendingAvatarFile(app, slot).exists())
    }

    @Test
    fun avatar_cancelNewContact_doesNotLeaveOrphanAvatar() {
        val slot = 2
        assertNull("新联系人槽位初始无记录", LocalContacts.get(app, slot))
        val controller = startEdit(slot)
        val activity = controller.get()
        simulatePickAvatar(activity, slot)
        activity.findViewById<View>(R.id.btnEditBack).performClick()
        controller.pause().stop().destroy()
        assertFalse("新增后取消不得留下孤立头像",
            LocalContacts.pendingAvatarFile(app, slot).exists())
        assertFalse("正式头像目录也不得留下文件",
            LocalContacts.avatarFile(app, slot).exists())
    }

    // ------------------------------------------------------------------ 3. 排序错配

    @Test
    fun swap_keepsAvatarAndNumberAligned() {
        val a = 0
        val b = 1
        val avatarA = byteArrayOf(0x41, 0x41, 0x41) // 'A'
        val avatarB = byteArrayOf(0x42, 0x42, 0x42) // 'B'
        LocalContacts.avatarFile(app, a).writeBytes(avatarA)
        LocalContacts.avatarFile(app, b).writeBytes(avatarB)
        LocalContacts.set(app, a, LocalContacts.Contact("甲", "10010"))
        LocalContacts.set(app, b, LocalContacts.Contact("乙", "10086"))
        LocalContacts.invalidateAvatarCache()

        LocalContacts.swap(app, a, b)

        assertEquals("槽位 0 应为乙", "乙", LocalContacts.get(app, a)?.name)
        assertEquals("槽位 0 电话应为 10086", "10086", LocalContacts.get(app, a)?.phone)
        assertArrayEquals("槽位 0 头像必须随乙移动", avatarB, LocalContacts.avatarFile(app, a).readBytes())
        assertEquals("槽位 1 应为甲", "甲", LocalContacts.get(app, b)?.name)
        assertEquals("槽位 1 电话应为 10010", "10010", LocalContacts.get(app, b)?.phone)
        assertArrayEquals("槽位 1 头像必须随甲移动", avatarA, LocalContacts.avatarFile(app, b).readBytes())
    }

    @Test
    fun swap_withEmptySlots_keepsAvatarAndNumberAligned() {
        val a = 0
        val b = 1
        val avatarA = byteArrayOf(0x41)
        LocalContacts.avatarFile(app, a).writeBytes(avatarA)
        LocalContacts.set(app, a, LocalContacts.Contact("甲", "10010"))
        LocalContacts.invalidateAvatarCache()

        LocalContacts.swap(app, a, b)

        assertNull("槽位 0 应为空", LocalContacts.get(app, a))
        assertFalse("槽位 0 不应残留头像", LocalContacts.avatarFile(app, a).exists())
        assertEquals("槽位 1 应为甲", "甲", LocalContacts.get(app, b)?.name)
        assertArrayEquals("槽位 1 应有甲的头像", avatarA, LocalContacts.avatarFile(app, b).readBytes())
    }

    // ------------------------------------------------------------------ 4. 拒接清理

    @Test
    fun rejectCurrent_leavesCleanupToOnCallEnded() {
        val service = File("src/main/java/com/example/elderlauncher/phone/call/ElderInCallService.kt").readText()
        val rejectBody = service.substringAfter("fun rejectCurrent()")
            .substringBefore("override fun onCreate()")
        assertFalse("rejectCurrent 不得提前把 current 置 null，否则 onCallEnded 不会执行",
            rejectBody.contains("current = null"))
        assertTrue("disconnect 抛异常时必须兜底调用 onCallEnded",
            rejectBody.contains("onCallEnded(call)"))
        assertTrue("通话结束必须取消延迟播报并停 TTS",
            service.contains("announceRunnable?.let(handler::removeCallbacks)") &&
                service.contains("TtsManager.stopSpeaking()"))
    }

    // ------------------------------------------------------------------ 5. 低电量状态持久化

    private fun switchAnnouncerToProductionStore() {
        val clazz = LowBatteryAnnouncer::class.java
        writeStaticField<Any?>(clazz, "store", null)
        writeStaticField(clazz, "loaded", false)
        writeStaticField(clazz, "lastAnnounceAt", 0L)
        writeStaticField(clazz, "quietPending", false)
        app.getSharedPreferences("elder_prefs", Application.MODE_PRIVATE).edit()
            .remove("low_battery_last_announce_at")
            .remove("low_battery_quiet_pending")
            .commit()
    }

    @Test
    fun lowBatteryState_survivesProcessRestart() {
        switchAnnouncerToProductionStore()
        try {
            val fixed = fixedNoon()
            LowBatteryAnnouncer.clock = { fixed }
            assertTrue("首次低电量应播报", LowBatteryAnnouncer.onBatteryChanged(app, 18, false))

            // 模拟进程被杀：内存状态归零，但 SharedPreferences 保留
            val clazz = LowBatteryAnnouncer::class.java
            writeStaticField(clazz, "loaded", false)
            writeStaticField(clazz, "lastAnnounceAt", 0L)
            writeStaticField(clazz, "quietPending", false)

            assertFalse("进程重启后 30 分钟内不得重复播报",
                LowBatteryAnnouncer.onBatteryChanged(app, 18, false))

            LowBatteryAnnouncer.clock = { fixed + LowBatteryAnnouncer.REPEAT_INTERVAL_MS }
            assertTrue("满 30 分钟后应恢复提醒",
                LowBatteryAnnouncer.onBatteryChanged(app, 18, false))
        } finally {
            switchAnnouncerToProductionStore()
        }
    }

    @Test
    fun lowBatteryState_clockRollback_doesNotAnnounceImmediately() {
        switchAnnouncerToProductionStore()
        try {
            val fixed = fixedNoon()
            LowBatteryAnnouncer.clock = { fixed }
            assertTrue("首次低电量应播报", LowBatteryAnnouncer.onBatteryChanged(app, 18, false))

            LowBatteryAnnouncer.clock = { fixed - 60_000L }
            assertFalse("系统时间被回拨时不得立即重复播报",
                LowBatteryAnnouncer.onBatteryChanged(app, 18, false))
        } finally {
            switchAnnouncerToProductionStore()
        }
    }

    // ------------------------------------------------------------------ 6. 单调计时

    @Test
    fun callTimer_usesMonotonicClock() {
        val activitySrc = File("src/main/java/com/example/elderlauncher/ui/IncomingCallActivity.kt").readText()
        assertTrue("界面计时必须使用 SystemClock.elapsedRealtime()",
            activitySrc.contains("SystemClock.elapsedRealtime()"))
        assertFalse("界面计时不得再使用墙钟 System.currentTimeMillis()",
            activitySrc.contains("System.currentTimeMillis()"))
        val serviceSrc = File("src/main/java/com/example/elderlauncher/phone/call/ElderInCallService.kt").readText()
        assertTrue("服务必须用单调时钟记录接通起点",
            serviceSrc.contains("startedAtForActive()") && serviceSrc.contains("SystemClock.elapsedRealtime()"))
        assertTrue("接通起点需在 Companion 中保留以抗服务重建",
            serviceSrc.contains("@Volatile") && serviceSrc.contains("activeStartedAtMillis"))
    }

    // ------------------------------------------------------------------ 7. API 24 兼容

    @Test
    fun localContacts_moveAtomic_isCompatibleWithApi24() {
        val src = File("src/main/java/com/example/elderlauncher/data/LocalContacts.kt").readText()
        assertFalse("不得导入 API 26 才有的 java.nio.file",
            src.contains("import java.nio.file."))
        assertFalse("不得调用 Files.move", src.contains("Files.move("))
        assertFalse("不得使用 StandardCopyOption", src.contains("StandardCopyOption"))
        assertFalse("不得捕获 AtomicMoveNotSupportedException",
            src.contains("AtomicMoveNotSupportedException"))
        assertFalse("不得调用 File.toPath()", src.contains(".toPath("))
        assertTrue("应使用 API 24+ 可用的 File.renameTo 完成同目录原子移动",
            src.contains("from.renameTo(to)"))
    }
}
