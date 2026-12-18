package com.example.elderlauncher.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.ui.settings.HomeRoleSection

/**
 * 设置 → 桌面与默认应用 二级页。
 * 隐藏设置入口开关、设为默认桌面、恢复系统桌面。
 * 复用 [HomeRoleSection]，布局保留 swHideSettings / btnDefault / btnRestoreHome 三个 id。
 */
class HomeRoleActivity : AppCompatActivity() {
    private val homeRole by lazy { HomeRoleSection(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home_role)
        findViewById<android.view.View>(R.id.btnHomeRoleBack).setOnClickListener { finish() }
        homeRole.bind()
    }

    override fun onResume() {
        super.onResume()
        homeRole.onResume()
    }
}
