package com.example.elderlauncher.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.ui.settings.AnnounceSection

/**
 * 设置 → 语音播报 二级页。
 * 低电量播报开关、试听、自定义提示音、TTS 引导。
 * 复用 [AnnounceSection]；SAF 的 ActivityResult 注册必须留在 Activity 字段初始化阶段，
 * 故把 pickTone 回调传给 Section，Section 反向调用本 Activity 的 launcher。
 */
class AnnounceActivity : AppCompatActivity() {

    private val tonePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> announce.onTonePicked(uri) }

    private val announce by lazy { AnnounceSection(this, ::pickTone) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_announce)
        findViewById<android.view.View>(R.id.btnAnnounceBack).setOnClickListener { finish() }
        announce.bind()
    }

    private fun pickTone() {
        try {
            tonePicker.launch(arrayOf("audio/*"))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.low_tone_failed, Toast.LENGTH_LONG).show()
        }
    }
}
