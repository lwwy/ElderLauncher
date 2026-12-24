package com.example.elderlauncher.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.widget.Toast
import com.example.elderlauncher.R
import com.example.elderlauncher.core.CrashLogger

/**
 * 通话相关工具：发起呼出。
 *
 * 旧实现里的「SIM 账号选择 + TelecomManager.placeCall」分支恒不可达，
 * 每次拨号还会写一条误导性的「未授予 READ_PHONE_STATE」轨迹（真机日志实证）。
 * 该死代码已整套删除，现在只有两条真实拨号路径：
 *  - [placeCall]：已授予 CALL_PHONE 时直接拨出（ACTION_CALL）；
 *  - [dial]：未授予或用户拒绝 CALL_PHONE 时降级打开系统拨号盘（ACTION_DIAL，免权限）；
 *    号码自动预填，用户按一下拨打键即可 —— 绝不出现「拒绝权限就完全打不了电话」。
 *
 * 隐私：写日志一律用 [maskNumber] 只留末 4 位；异常 message 可能自带 tel: URI，
 * 再过一层 [CrashLogger.redactPhoneNumbers] 兜底，绝不落完整号码。
 */
object TelecomHelper {

    const val EXTRA_FALLBACK_DIAL = "extra_fallback_dial"

    /**
     * 日志脱敏：只保留号码末 4 位（例如 13800138000 → ****8000）。
     * 先滤掉 +、-、空格等分隔符再取末 4 位，保证带格式存储的号码也不会被完整带出；
     * 不足 4 位（110 / 120 短号）全部打码，绝不回显完整号码。
     */
    internal fun maskNumber(number: String): String {
        val digits = number.filter { it.isDigit() }
        return if (digits.length >= 4) "****" + digits.takeLast(4) else "****"
    }

    private fun telUri(number: String): Uri = Uri.fromParts("tel", number, null)

    /**
     * 已授予 CALL_PHONE 时直接拨出；任何失败都降级到 [dial]，绝不静默失败。
     *
     * 本应用为默认电话候选声明了 ACTION_CALL + tel:，因此发出的 ACTION_CALL 必须
     * 显式排除自身包，否则系统会把它解析回本应用（号码丢失 / 自递归，见 P1FixesTest）。
     * 若设备上找不到第二个拨号器（external 为 null）且本应用已是默认电话应用，
     * 先走 TelecomManager 系统通道兜底；仍不可用时才交给系统默认路由。
     */
    fun placeCall(context: Context, number: String) {
        if (number.isBlank()) return
        try {
            val extras = Bundle().apply {
                // 官方免提参数，交给系统在通话建立时自动开免提
                putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true)
            }
            val intent = Intent(Intent.ACTION_CALL, telUri(number)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtras(extras)
            }
            val external = externalCallHandler(context, intent)
            if (external == null && placeCallAsDefaultDialer(context, number, extras)) return
            external?.let(intent::setPackage)
            context.startActivity(intent)
            CrashLogger.trace("ACTION_CALL 直拨发起，拨打号码：${maskNumber(number)}")
        } catch (e: Exception) {
            CrashLogger.trace(
                CrashLogger.redactPhoneNumbers(
                    "ACTION_CALL 不可用，降级 ACTION_DIAL：${e.javaClass.name}: ${e.message}"
                )
            )
            dial(context, number)
        }
    }

    /**
     * 一键拨号兜底：没有外部拨号器时，隐式 ACTION_CALL 在「本应用是默认电话应用」
     * 场景下会解析回自身而被转发逻辑拦住。此时应用本身已具备系统默认拨号身份，
     * 直接经 TelecomManager 交给系统电信服务即可，无需再依赖另一款拨号器。
     * 仅在该边缘分支调用；正常路径仍显式转发外部拨号器，行为不变。
     */
    private fun placeCallAsDefaultDialer(context: Context, number: String, extras: Bundle): Boolean {
        if (context.checkSelfPermission(android.Manifest.permission.CALL_PHONE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val telecom = context.getSystemService(TelecomManager::class.java) ?: return false
        if (telecom.defaultDialerPackage != context.packageName) return false
        return try {
            telecom.placeCall(telUri(number), extras)
            CrashLogger.trace("无外部拨号器，默认电话应用经 TelecomManager 拨出：${maskNumber(number)}")
            true
        } catch (e: Exception) {
            CrashLogger.trace(
                CrashLogger.redactPhoneNumbers(
                    "TelecomManager 兜底拨号失败：${e.javaClass.name}: ${e.message}"
                )
            )
            false
        }
    }

    /**
     * 处理外部 ACTION_CALL + tel: 解析回本应用的情况：转交系统外部拨号器真实拨出，
     * 而不是再次启动本应用造成自递归；无外部拨号器时明确提示，绝不静默失败。
     */
    fun forwardIncomingCallIntent(context: Context, intent: Intent) {
        val number = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() }
        if (number.isNullOrBlank()) return
        val external = externalCallHandler(context, Intent(Intent.ACTION_CALL, telUri(number)))
        if (external == null) {
            try {
                Toast.makeText(context, R.string.call_no_dialer, Toast.LENGTH_LONG).show()
            } catch (_: Throwable) {
            }
            CrashLogger.trace("外部 ACTION_CALL 落回本应用，但无其他拨号器可用，已提示")
            return
        }
        try {
            context.startActivity(
                Intent(Intent.ACTION_CALL, telUri(number)).apply {
                    setPackage(external)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            CrashLogger.trace("外部 ACTION_CALL 已转交外部拨号器，号码：${maskNumber(number)}")
        } catch (e: Exception) {
            CrashLogger.trace(
                CrashLogger.redactPhoneNumbers(
                    "外部 ACTION_CALL 转交失败：${e.javaClass.name}: ${e.message}"
                )
            )
            dial(context, number)
        }
    }

    /**
     * 免权限降级：打开其他拨号盘并预填号码。
     * ACTION_DIAL 不需要 CALL_PHONE；本应用自身也是默认拨号器，因此降级时必须排除自身，
     * 否则 ACTION_DIAL 会重新解析回本应用，形成递归启动。
     */
    fun dial(context: Context, number: String) {
        if (number.isBlank()) return
        val intent = Intent(Intent.ACTION_DIAL, telUri(number)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(EXTRA_FALLBACK_DIAL, true)
        }
        val external = externalDialer(context, intent)
        external?.activityInfo?.packageName?.let(intent::setPackage)
        try {
            context.startActivity(intent)
            CrashLogger.trace("ACTION_DIAL 降级拨号盘，预填号码：${maskNumber(number)}")
        } catch (e: Exception) {
            CrashLogger.trace(
                CrashLogger.redactPhoneNumbers(
                    "ACTION_DIAL 也失败：${e.javaClass.name}: ${e.message}"
                )
            )
        }
        // 本应用是默认拨号器、且设备上没有第二个拨号 App 时，external 为 null：
        // ACTION_DIAL 会解析回本应用，handleDialIntent 又用 EXTRA_FALLBACK_DIAL 挡住递归，
        // 表现为「点了拒绝权限后没反应」。给出明确提示，避免老人以为手机坏了。
        // 真机多数设备有系统拨号盘，此分支属边缘场景，仅作兜底提示。
        if (external == null) {
            try {
                Toast.makeText(context, R.string.call_no_dialer, Toast.LENGTH_LONG).show()
            } catch (_: Throwable) {
            }
        }
    }

    private fun externalDialer(context: Context, intent: Intent): ResolveInfo? {
        return context.packageManager
            .queryIntentActivities(intent, 0)
            .firstOrNull { it.activityInfo.packageName != context.packageName }
    }

    /** 查找能处理 ACTION_CALL 的外部拨号器包名（排除自身，避免自解析） */
    private fun externalCallHandler(context: Context, intent: Intent): String? =
        externalDialer(context, intent)?.activityInfo?.packageName
}
