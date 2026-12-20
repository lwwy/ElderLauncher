package com.example.elderlauncher.core

import android.app.role.RoleManager
import android.content.Context
import android.os.Build

/**
 * 默认电话应用（ROLE_DIALER）角色判定的统一入口。
 * 抽离到 core 层供设置引导页与诊断日志复用，避免判定口径分散。
 */
object DialerRole {

    /** 当前是否持有 ROLE_DIALER；低版本（API < 29）或系统异常返回 false。 */
    fun holdsDialerRole(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) false
        else try {
            val rm = ctx.getSystemService(RoleManager::class.java)
            rm?.isRoleHeld(RoleManager.ROLE_DIALER) == true
        } catch (_: Throwable) {
            false
        }
}
