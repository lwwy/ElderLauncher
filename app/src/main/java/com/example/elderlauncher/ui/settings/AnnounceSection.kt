package com.example.elderlauncher.ui.settings

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.example.elderlauncher.R
import com.example.elderlauncher.core.LowBatteryAlarmScheduler
import com.example.elderlauncher.core.LowBatterySound
import com.example.elderlauncher.core.TtsManager
import com.example.elderlauncher.data.Prefs
import com.google.android.material.button.MaterialButton

/**
 * 设置页「语音播报」分区：低电量播报开关、试听、TTS 引擎异常引导。
 *
 * 提示音固定使用应用内置音频；不提供 SAF 选音、自定义文件保存或恢复入口。
 */
internal class AnnounceSection(
    private val activity: AppCompatActivity
) {

    /** 绑定低电量播报开关与试听按钮 */
    fun bind() {
        val swLow = activity.findViewById<SwitchCompat>(R.id.swLow)
        swLow.isChecked = Prefs.enabled(activity, Prefs.ANN_LOW)
        swLow.setOnCheckedChangeListener { _, v ->
            Prefs.set(activity, Prefs.ANN_LOW, v)
            // 打开开关时若当前已处于低电量就武装哨兵；关闭时立即取消，不再唤醒
            LowBatteryAlarmScheduler.ensureScheduled(activity)
        }

        activity.findViewById<MaterialButton>(R.id.btnTestLow).setOnClickListener {
            playLowBatteryPreview()
        }
    }

    /**
     * 低电量播报试听：优先播放内置提示音；播放失败时回退 TTS 文案。
     */
    private fun playLowBatteryPreview() {
        if (LowBatterySound.play(activity)) {
            Toast.makeText(activity, R.string.test_playing, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(activity, R.string.tts_unavailable, Toast.LENGTH_LONG).show()
            TtsManager.speakNow(activity, activity.getString(R.string.ann_low_battery))
        }
    }

    /**
     * 播放一次示例播报。
     * TTS 初始化是异步的，HyperOS 等 ROM 首次冷启动可能耗时 3~5 秒，
     * 过早判定会误报「未检测到语音引擎」，所以这里给 5 秒宽限，并且失败时
     * 给出可操作的对话框（去系统设置 / 重试），而不是一句无从下手的 Toast。
     */
    private fun testAnnounce(text: String) {
        if (!TtsManager.hasEngine(activity)) {
            showTtsDialog(activity.getString(R.string.tts_no_engine), text)
            return
        }
        TtsManager.speakNow(activity, text)
        Toast.makeText(activity, R.string.test_playing, Toast.LENGTH_SHORT).show()
        Handler(Looper.getMainLooper()).postDelayed({
            if (!TtsManager.isReady()) {
                val msg = if (TtsManager.langMissing) {
                    activity.getString(R.string.tts_no_lang)
                } else {
                    activity.getString(R.string.tts_unavailable) +
                        (TtsManager.lastError?.let { "\n\n($it)" } ?: "")
                }
                showTtsDialog(msg, text)
            }
        }, 5000)
    }

    private fun showTtsDialog(message: String, retryText: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity)
            .setTitle(R.string.tts_failed_title)
            .setMessage(message)
            .setPositiveButton(R.string.tts_go_settings) { _, _ -> openTtsSettings() }
            .setNeutralButton(R.string.tts_retry) { _, _ ->
                // 释放后重新初始化，避免上次 ERROR 后永久不可用
                TtsManager.shutdown()
                Toast.makeText(activity, R.string.tts_retrying, Toast.LENGTH_SHORT).show()
                testAnnounce(retryText)
            }
            .setNegativeButton(R.string.tts_cancel, null)
            .show()
    }

    private fun openTtsSettings() {
        val candidates = listOf(
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                activity.startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        Toast.makeText(activity, R.string.tts_unavailable, Toast.LENGTH_LONG).show()
    }
}
