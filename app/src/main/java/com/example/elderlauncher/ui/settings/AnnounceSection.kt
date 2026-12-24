package com.example.elderlauncher.ui.settings

import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.example.elderlauncher.R
import com.example.elderlauncher.core.LowBatteryAlarmScheduler
import com.example.elderlauncher.core.LowBatterySound
import com.example.elderlauncher.core.TtsManager
import com.example.elderlauncher.data.Prefs
import com.google.android.material.button.MaterialButton

/**
 * 设置页「语音播报」分区：低电量播报开关与试听。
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
            // 打开开关时若当前已处于低电量就幂等重排哨兵；关闭时立即取消，不再唤醒
            if (v) LowBatteryAlarmScheduler.scheduleNext(activity)
            else LowBatteryAlarmScheduler.cancel(activity)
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
}
