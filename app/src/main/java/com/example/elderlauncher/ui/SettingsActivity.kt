package com.example.elderlauncher.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.core.HomeRole
import com.example.elderlauncher.core.VideoCallManager
import com.example.elderlauncher.ui.settings.AnnounceSection
import com.example.elderlauncher.ui.settings.HomeRoleSection
import com.example.elderlauncher.ui.settings.PermissionSection

/**
 * 设置主页：只负责导航入口、视频状态展示与生命周期编排。
 * 具体功能按关系下沉到 4 个二级页：
 *  - [ContactsActivity] 常用联系人
 *  - [AnnounceActivity] 语音播报
 *  - [HomeRoleActivity] 桌面与默认应用
 *  - [PermissionActivity] 权限与保活
 * 布局为一条列表走到底（去分组卡片、间距统一、入口下沉），由子女代老人配置。
 *
 * 对外保留若干 internal 委托方法作为既有单元测试的驱动入口，签名与行为不变：
 * 这些方法只调用 Section 的纯逻辑（不依赖布局控件），故主页不含对应控件亦可工作。
 */
class SettingsActivity : AppCompatActivity() {

    /**
     * SAF 选提示音：主页已无此入口，保留仅为兼容历史委托；
     * 真实的文件选择发生在 [AnnounceActivity]。
     */
    private val tonePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> announce.onTonePicked(uri) }

    // Section 实例仅供对外委托方法调用；主页布局不含这些控件，故不 bind()。
    private val announce by lazy { AnnounceSection(this, ::pickTone) }
    private val homeRole by lazy { HomeRoleSection(this) }
    private val permission by lazy { PermissionSection(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        // 顶部返回箭头
        findViewById<android.view.View>(R.id.btnSettingsBack).setOnClickListener { finish() }

        // 功能入口 → 二级页
        findViewById<android.view.View>(R.id.rowContacts).setOnClickListener {
            startActivity(Intent(this, ContactsActivity::class.java))
        }
        findViewById<android.view.View>(R.id.rowAnnounce).setOnClickListener {
            startActivity(Intent(this, AnnounceActivity::class.java))
        }
        findViewById<android.view.View>(R.id.rowHomeRole).setOnClickListener {
            startActivity(Intent(this, HomeRoleActivity::class.java))
        }
        findViewById<android.view.View>(R.id.rowPermission).setOnClickListener {
            startActivity(Intent(this, PermissionActivity::class.java))
        }

        // 导出日志：主页直接触发（复用 PermissionSection 的公开入口）
        findViewById<android.view.View>(R.id.rowExportLog).setOnClickListener {
            permission.exportLog()
        }

        // 关于：跳转独立页面显示应用名与版本号
        findViewById<android.view.View>(R.id.rowAbout).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }

        refreshVideoCallStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshVideoCallStatus()
    }

    /** 根据 VideoCallManager 当前状态刷新主页的视频通话状态行。 */
    private fun refreshVideoCallStatus() {
        val statusView = findViewById<TextView>(R.id.tvVideoCallStatus)
        val detailView = findViewById<TextView>(R.id.tvVideoCallDetail)
        when (VideoCallManager.getState()) {
            VideoCallManager.State.LOGGED_IN -> {
                statusView.setText(R.string.video_status_ok)
                detailView.text = getString(
                    R.string.video_status_detail_ok, VideoCallManager.getStateDetail()
                )
            }
            VideoCallManager.State.LOGGING_IN -> {
                statusView.setText(R.string.video_status_checking)
                detailView.text = ""
            }
            VideoCallManager.State.NOT_CONFIGURED -> {
                statusView.setText(R.string.video_status_not_config)
                detailView.setText(R.string.video_status_detail_not_config)
            }
            VideoCallManager.State.FAILED -> {
                statusView.setText(R.string.video_status_failed)
                detailView.text = getString(
                    R.string.video_status_detail_failed, VideoCallManager.getStateDetail()
                )
            }
        }
    }

    /** 兼容历史委托：主页已无选提示音入口，实际选择发生在 AnnounceActivity */
    private fun pickTone() {
        try {
            tonePicker.launch(arrayOf("audio/*"))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.low_tone_failed, Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------
    // 以下 internal 方法为既有单元测试的驱动入口，转发到对应分区，行为不变
    // ------------------------------------------------------------------

    internal fun onTonePicked(uri: Uri?) = announce.onTonePicked(uri)

    internal fun requestDefaultHome(
        isDefault: Boolean = HomeRole.isDefaultHome(this),
        options: List<HomeRole.HomeSetupOption> = HomeRole.defaultHomeSetupOptions(this)
    ): String? = homeRole.requestDefaultHome(isDefault, options)

    internal fun onDefaultHomeStateChanged(nowDefault: Boolean): Boolean =
        homeRole.onDefaultHomeStateChanged(nowDefault)

    internal fun restoreSystemHome(isDefaultHome: Boolean = HomeRole.isDefaultHome(this)) =
        homeRole.restoreSystemHome(isDefaultHome)

    internal fun requestIgnoreBattery(
        alreadyIgnoring: Boolean = isIgnoringBatteryOptimizations(),
        resolvable: (android.content.Intent) -> Boolean = {
            it.resolveActivity(packageManager) != null
        },
        launch: (android.content.Intent) -> Unit = { startActivity(it) }
    ): String? = permission.requestIgnoreBattery(alreadyIgnoring, resolvable, launch)

    private fun isIgnoringBatteryOptimizations(): Boolean = try {
        val pm = getSystemService(android.os.PowerManager::class.java)
        pm?.isIgnoringBatteryOptimizations(packageName) == true
    } catch (_: Throwable) {
        false
    }
}
