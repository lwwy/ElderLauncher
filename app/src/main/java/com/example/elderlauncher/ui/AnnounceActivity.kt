package com.example.elderlauncher.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.ui.settings.AnnounceSection

/**
 * 设置 → 语音播报 二级页。
 * 低电量播报开关、试听、TTS 引导；提示音固定使用应用内置音频。
 */
class AnnounceActivity : AppCompatActivity() {

    private val announce by lazy { AnnounceSection(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_announce)
        findViewById<android.view.View>(R.id.btnAnnounceBack).setOnClickListener { finish() }
        announce.bind()
    }
}
