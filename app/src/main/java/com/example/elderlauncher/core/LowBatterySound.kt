package com.example.elderlauncher.core

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import com.example.elderlauncher.R

/**
 * 低电量播报的固定内置提示音。
 *
 * 设计要点：
 * 1. 只读取应用私有资源 `res/raw/low_battery_tone.mp3`，不提供用户选择或文件落盘。
 * 2. 播放失败 / 资源失效时由调用方回退 [TtsManager]，绝不静默失败。
 * 3. 播放仍走闹钟通道（[AnnounceAudio.alarm]），与既有播报音量通道保持一致。
 */
object LowBatterySound {

    /** 本次播报实际走的音源分支；FALLBACK = 内置音播放失败后回退 TTS */
    enum class Route { TTS, BUNDLED, FALLBACK }

    /** 正在播放的实例；重复点击试听时先释放旧的，避免多个音频叠加 */
    @Volatile
    private var current: MediaPlayer? = null

    /** 仅供单元测试观测本次播放实际应用的音频通道（生产逻辑不依赖它） */
    internal var lastAppliedAudioAttributes: AudioAttributes? = null

    /** 删除旧版本可能残留的私有自定义音频文件；内置音直接从 raw 资源播放。 */
    fun clearLegacyFile(@Suppress("UNUSED_PARAMETER") ctx: Context) = Unit

    /** 诊断日志用的固定状态描述，不存储或展示任何用户音频文件名。 */
    fun statusLabel(ctx: Context): String = "内置提示音"

    /**
     * 播放内置提示音。
     * @return 是否成功开始播放；false 表示调用方应回退 TTS
     */
    fun play(ctx: Context): Boolean {
        releaseCurrent()
        return try {
            val attrs = AnnounceAudio.alarm()
            lastAppliedAudioAttributes = attrs
            val mp = MediaPlayer().apply {
                setAudioAttributes(attrs)
                setDataSource(ctx, Uri.parse("android.resource://${ctx.packageName}/${R.raw.low_battery_tone}"))
                setOnCompletionListener { player ->
                    if (current === player) current = null
                    player.release()
                }
                setOnErrorListener { player, _, _ ->
                    if (current === player) current = null
                    player.release()
                    true
                }
                prepare()
                start()
            }
            current = mp
            CrashLogger.trace("低电量播报：播放内置提示音")
            true
        } catch (e: Exception) {
            CrashLogger.trace(
                "低电量播报：内置提示音播放失败，回退 TTS（${e.javaClass.simpleName}: ${e.message}）"
            )
            releaseCurrent()
            false
        }
    }

    private fun releaseCurrent() {
        current?.let { p ->
            try {
                if (p.isPlaying) p.stop()
            } catch (_: Exception) {
            }
            try {
                p.release()
            } catch (_: Exception) {
            }
        }
        current = null
    }

    /** 纯决策逻辑：给定「内置音播放是否成功」，返回本次应走的音源分支 */
    internal fun resolveRoute(playOk: Boolean): Route =
        if (playOk) Route.BUNDLED else Route.FALLBACK
}
