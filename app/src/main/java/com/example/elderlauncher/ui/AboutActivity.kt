package com.example.elderlauncher.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.BuildConfig
import com.example.elderlauncher.R

/**
 * 关于页面：显示应用名、版本号与简介。
 * 版本号从 PackageManager 读取，跟随 build.gradle 的 versionName/versionCode，
 * 每次发版自动更新，无需手改。浅色主题，与设置页风格一致。
 */
class AboutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)

        // 顶部返回箭头
        findViewById<android.view.View>(R.id.btnAboutBack).setOnClickListener { finish() }

        // 版本号：PackageManager 优先，失败回退 BuildConfig
        val pi = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        @Suppress("DEPRECATION")
        val versionName = pi?.versionName ?: BuildConfig.VERSION_NAME
        @Suppress("DEPRECATION")
        val versionCode = (pi?.versionCode ?: BuildConfig.VERSION_CODE).toLong()

        findViewById<android.widget.TextView>(R.id.tvAboutVersion).text =
            getString(R.string.about_version, versionName, versionCode)
    }
}
