package com.example.elderlauncher.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.ui.settings.PermissionSection

/**
 * 设置 → 权限与保活 二级页。
 * 自启动权限、忽略电池优化。
 * （导出诊断日志已上移到设置主页直接触发，不在此页。）
 * 复用 [PermissionSection]，布局保留 btnAutostart / btnBattery 两个 id。
 */
class PermissionActivity : AppCompatActivity() {
    private val permission by lazy { PermissionSection(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_permission)
        findViewById<android.view.View>(R.id.btnPermissionBack).setOnClickListener { finish() }
        permission.bind()
    }
}
