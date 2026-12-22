package com.example.elderlauncher

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import java.io.File
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 默认电话应用（InCallService）Manifest 回归：
 *  1. ElderInCallService 注册了 InCallService 系统绑定权限与 intent-filter；
 *  2. 不引入联网 / 摄像头 / 录音 / 通讯录 / 电话状态等音视频或隐私权限；
 *  3. 来电界面 Activity 已声明且不对外导出。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DialerServiceManifestTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun inCallService_registeredWithTelecomBindingPermission() {
        val pm = app.packageManager
        val resolved = pm.queryIntentServices(
            Intent("android.telecom.InCallService"), 0
        )
        val service = resolved.firstOrNull {
            it.serviceInfo?.packageName == app.packageName
        }?.serviceInfo
        assertNotNull("必须注册响应 android.telecom.InCallService 的服务", service)
        assertEquals(
            "服务必须持有系统签名级 BIND_INCALL_SERVICE 绑定权限",
            "android.permission.BIND_INCALL_SERVICE",
            service!!.permission
        )
        val manifestText = File("src/main/AndroidManifest.xml").readText()
        assertTrue("必须声明 InCallService UI 元数据", manifestText.contains("android.telecom.IN_CALL_SERVICE_UI"))
        assertTrue(
            "服务类应为 ElderInCallService",
            service.name.endsWith("ElderInCallService")
        )
    }

    @Test
    fun manifest_noMediaOrContactsPermissionsAdded() {
        val pi = app.packageManager.getPackageInfo(
            app.packageName, PackageManager.GET_PERMISSIONS
        )
        val requested = pi.requestedPermissions?.toList() ?: emptyList()
        for (denied in listOf(
            "android.permission.INTERNET",
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.READ_CONTACTS",
            "android.permission.READ_PHONE_STATE"
        )) {
            assertFalse("不得声明 $denied", requested.contains(denied))
        }
        assertTrue(
            "拨号所需 CALL_PHONE 必须保留",
            requested.contains(android.Manifest.permission.CALL_PHONE)
        )
    }

    @Test
    fun incomingCallActivity_declaredNotExported() {
        val pm = app.packageManager
        val info = pm.getActivityInfo(
            android.content.ComponentName(
                app.packageName,
                "com.example.elderlauncher.ui.IncomingCallActivity"
            ), 0
        )
        assertFalse("来电界面 Activity 不得对外导出", info.exported)
    }

    @Test
    fun dialIntentFilters_coverDefaultDialerRoleQualification() {
        val manifestText = File("src/main/AndroidManifest.xml").readText()
        val homeBlock = manifestText.substringAfter("android:name=\"com.example.elderlauncher.ui.HomeActivity\"")
            .substringBefore("<!-- Telecom 来电界面服务")

        assertTrue(
            "必须声明 ACTION_DIAL + DEFAULT + tel:，这是 ROLE_DIALER 的核心资格条件",
            Regex("""<action\s+android:name="android\.intent\.action\.DIAL"\s*/>.*?<data\s+android:scheme="tel"\s*/>""", RegexOption.DOT_MATCHES_ALL)
                .containsMatchIn(homeBlock)
        )
        assertEquals(
            "必须声明两条 ACTION_DIAL filter（带 tel: 与不带 data），对齐官方示例",
            2,
            Regex("""<action\s+android:name="android\.intent\.action\.DIAL"\s*/>""")
                .findAll(homeBlock).count()
        )
        assertTrue(
            "必须声明 ACTION_CALL + DEFAULT + tel:，兼容国产 ROM 的拨号器候选筛选（自递归由转发防护兜底）",
            Regex("""<action\s+android:name="android\.intent\.action\.CALL"\s*/>.*?<data\s+android:scheme="tel"\s*/>""", RegexOption.DOT_MATCHES_ALL)
                .containsMatchIn(homeBlock)
        )
    }
}
