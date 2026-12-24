package com.example.elderlauncher.data

import android.content.Context
import android.content.SharedPreferences

/** 应用偏好（播报开关等）的持久化存储 */
object Prefs {
    private const val NAME = "elder_prefs"

    const val ANN_LOW = "ann_lowbattery"      // 低电量播报
    const val HIDE_HOME_SETTINGS = "hide_home_settings" // 隐藏首页右上角设置入口（默认 false=显示）
    const val LOW_BATTERY_NEXT_ALARM_AT = "low_battery_next_alarm_at" // 低电量哨兵下次触发时刻（墙钟毫秒）

    private fun sp(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun enabled(ctx: Context, key: String, def: Boolean = true): Boolean =
        sp(ctx).getBoolean(key, def)

    fun set(ctx: Context, key: String, value: Boolean) =
        sp(ctx).edit().putBoolean(key, value).apply()

    fun getLong(ctx: Context, key: String, def: Long = 0L): Long =
        sp(ctx).getLong(key, def)

    fun setLong(ctx: Context, key: String, value: Long) =
        sp(ctx).edit().putLong(key, value).apply()

}
