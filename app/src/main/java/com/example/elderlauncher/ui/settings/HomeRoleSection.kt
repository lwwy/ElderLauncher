package com.example.elderlauncher.ui.settings

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.example.elderlauncher.R
import com.example.elderlauncher.core.CrashLogger
import com.example.elderlauncher.core.DialerRole
import com.example.elderlauncher.core.HomeRole
import com.google.android.material.button.MaterialButton
import com.example.elderlauncher.data.Prefs

/**
 * 设置页「桌面入口」+「默认应用」两个分区：隐藏设置齿轮开关、设为默认桌面、恢复系统桌面。
 *
 * 从 [com.example.elderlauncher.ui.SettingsActivity] 拆出的独立职责块，行为与原实现一致。
 * [wasDefaultHome] 等状态由本类持有，Activity 通过同名 internal 方法做薄委托，
 * 以保证既有的单元测试驱动入口不变。
 */
internal class HomeRoleSection(private val activity: AppCompatActivity) {

    /** 进入设置页时的默认桌面状态，用于从系统设置返回后判断是否设置成功 */
    private var wasDefaultHome = false

    /** 绑定隐藏入口开关、设为默认桌面、恢复系统桌面三个控件 */
    fun bind() {
        val swHideSettings = activity.findViewById<SwitchCompat>(R.id.swHideSettings)
        swHideSettings.isChecked = Prefs.enabled(activity, Prefs.HIDE_HOME_SETTINGS, false)
        swHideSettings.setOnCheckedChangeListener { _, v ->
            Prefs.set(activity, Prefs.HIDE_HOME_SETTINGS, v)
        }

        activity.findViewById<MaterialButton>(R.id.btnDefault).setOnClickListener {
            requestDefaultHome()
        }
        activity.findViewById<MaterialButton>(R.id.btnRestoreHome).setOnClickListener {
            restoreSystemHome()
        }
        activity.findViewById<MaterialButton>(R.id.btnDefaultDialer).setOnClickListener {
            requestDefaultDialer()
        }

        wasDefaultHome = HomeRole.isDefaultHome(activity)
    }

    /** 每次回到设置页检测默认桌面是否设置成功（由 Activity.onResume 转发） */
    fun onResume() {
        onDefaultHomeStateChanged(HomeRole.isDefaultHome(activity))
    }

    /**
     * 「设为默认桌面」主流程。
     *
     * 历史：v1.0.9 ~ v1.2.2 一直直接跳 ACTION_HOME_SETTINGS，连续 5 个版本工作正常；
     * v1.2.3 改成优先 RoleManager 角色申请后，在 HyperOS 上因 ROM 静默拦截变成
     * 「点了没反应」（异常被空 catch 吞掉、兜底又退到系统设置首页）。
     *
     * 现在每次点击都打开与老版本相同的系统「默认主屏幕」设置页；该页不可解析时
     * 顺延到应用详情页；所有入口都不可用也明确提示手动路径，绝不静默失败。
     *
     * 参数可注入，便于单元测试驱动各分支。返回实际启动的分支 key，未启动返回 null。
     */
    internal fun requestDefaultHome(
        isDefault: Boolean = HomeRole.isDefaultHome(activity),
        options: List<HomeRole.HomeSetupOption> = HomeRole.defaultHomeSetupOptions(activity)
    ): String? {
        if (isDefault) {
            Toast.makeText(activity, R.string.default_home_already, Toast.LENGTH_SHORT).show()
            CrashLogger.trace("设为默认桌面：当前已是默认桌面，无需操作")
            return null
        }

        // 每次都从首选开始：能勾选桌面的只有「默认主屏幕应用」页，重复点击即重试该页
        for (opt in options) {
            try {
                activity.startActivity(opt.intent)
                CrashLogger.trace("设为默认桌面：已启动 ${opt.key} 分支")
                Toast.makeText(activity, R.string.default_home_guide, Toast.LENGTH_LONG).show()
                return opt.key
            } catch (e: Exception) {
                CrashLogger.trace(
                    "设为默认桌面：${opt.key} 启动失败 ${e.javaClass.simpleName}: ${e.message}"
                )
            }
        }

        Toast.makeText(activity, R.string.default_home_manual, Toast.LENGTH_LONG).show()
        CrashLogger.trace("设为默认桌面：所有候选入口均不可用，已提示手动设置路径")
        return null
    }

    /**
     * 从系统设置返回时刷新默认桌面状态：由「非默认」变为「默认」时给出成功反馈。
     * 显式传参便于单元测试直接驱动，不依赖测试环境的 HOME 解析结果。
     */
    internal fun onDefaultHomeStateChanged(nowDefault: Boolean): Boolean {
        val becameDefault = !wasDefaultHome && nowDefault
        if (becameDefault) {
            Toast.makeText(activity, R.string.default_home_success, Toast.LENGTH_LONG).show()
            CrashLogger.trace("设为默认桌面成功：检测到默认桌面角色已生效")
        }
        wasDefaultHome = nowDefault
        return becameDefault
    }

    /**
     * 恢复系统桌面（引导式，不再尝试自动取消）。
     *
     * Android 10 (API 29) 起默认桌面由 RoleManager.ROLE_HOME 独占管理，应用无法自行放弃；
     * 且**绝不能再发 ACTION_MAIN + CATEGORY_HOME intent**：本应用仍声明 HOME，该 intent
     * 可能被解析回自己，导致切回系统桌面时界面闪回、Activity 反复重建。
     */
    internal fun restoreSystemHome(isDefaultHome: Boolean = HomeRole.isDefaultHome(activity)) {
        if (isDefaultHome) {
            Toast.makeText(activity, R.string.restore_system_home_guide, Toast.LENGTH_LONG).show()
            try {
                activity.startActivity(HomeRole.homeSettingsIntent())
            } catch (_: Exception) {
                try {
                    activity.startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Exception) {
                }
            }
            CrashLogger.trace("恢复系统桌面：当前仍是默认，已引导至系统设置手动切换")
        } else {
            Toast.makeText(
                activity, R.string.restore_system_home_already, Toast.LENGTH_SHORT
            ).show()
            CrashLogger.trace("恢复系统桌面：当前已不是默认，无需操作（未发 HOME intent）")
        }
    }

    /** 当前是否持有 ROLE_DIALER（默认电话应用）；判定口径统一走 [DialerRole]。 */
    internal fun holdsDialerRole(ctx: Context): Boolean = DialerRole.holdsDialerRole(ctx)

    /**
     * 「设为默认电话应用」主流程：对齐 1.5 之前（1.0.x）验证可用的标准路径。
     *
     * 历史：
     *  - 1.5 之前（82349bd）走 RoleManager.createRequestRoleIntent(ROLE_DIALER) 弹系统
     *    角色申请框，原生 Android 与各品牌 ROM 通用；manifest 补齐 ACTION_DIAL 两条 filter
     *    作为 ROLE_DIALER 候选资格（未恢复当年的 ACTION_CALL，避免自解析回归）。
     *  - v1.5.3 因 HyperOS 上角色申请被静默拦截，去掉该入口改成直接跳默认应用设置页；
     *    但国产 ROM 的「默认应用 → 电话应用」列表筛选口径更严，manifest 候选资格不足时
     *    该列表里根本不会出现「老人桌面」，于是表现为「列表里没有选项」。
     *
     * 现在按官方标准恢复多机型通用路径：首选 RoleManager 角色申请（API 29+），
     * 无论成功与否都给出 Toast 引导；不可用时顺延系统「默认应用」设置页、再兜底应用详情页；
     * 全都不可用也明确提示手动路径，绝不静默失败。显式传入参数便于单元测试驱动各分支。
     *
     * @return 实际启动的分支 key（role / default_apps / app_details）；已持有或全部失败返回 null。
     */
    internal fun requestDefaultDialer(
        isDialer: Boolean = holdsDialerRole(activity),
        roleIntent: Intent? = createDialerRoleIntent(),
        defaultAppsAction: String = Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
        launch: (Intent) -> Unit = { activity.startActivity(it) }
    ): String? {
        if (isDialer) {
            Toast.makeText(activity, R.string.dialer_already, Toast.LENGTH_SHORT).show()
            CrashLogger.trace("默认电话应用：当前已是默认电话应用，无需操作")
            return null
        }

        // 首选：官方标准 RoleManager 角色申请（原生 Android / 多数 ROM 直接弹确认框）。
        if (roleIntent != null) {
            try {
                launch(roleIntent)
                Toast.makeText(activity, R.string.set_default_dialer_guide, Toast.LENGTH_LONG).show()
                CrashLogger.trace("默认电话应用：已发起 ROLE_DIALER 角色申请")
                return "role"
            } catch (e: Exception) {
                CrashLogger.trace(
                    "默认电话应用：角色申请启动失败 ${e.javaClass.simpleName}: ${e.message}"
                )
            }
        }

        // 兜底 1：系统「默认应用」设置页（含「电话应用」条目，供角色申请被 ROM 拦截时手动勾选）
        try {
            launch(Intent(defaultAppsAction))
            Toast.makeText(activity, R.string.set_default_dialer_guide, Toast.LENGTH_LONG).show()
            CrashLogger.trace("默认电话应用：已打开系统默认应用设置页，引导用户勾选电话应用")
            return "default_apps"
        } catch (e: Exception) {
            CrashLogger.trace(
                "默认电话应用：默认应用设置页启动失败 ${e.javaClass.simpleName}: ${e.message}"
            )
        }

        // 兜底 2：本应用详情页，至少让用户看到界面并知道去哪设置
        try {
            launch(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${activity.packageName}")
                )
            )
            CrashLogger.trace("默认电话应用：默认应用页不可用，兜底打开应用详情页")
            return "app_details"
        } catch (_: Exception) {
            Toast.makeText(activity, R.string.dialer_request_failed, Toast.LENGTH_LONG).show()
            CrashLogger.trace("默认电话应用：所有入口均不可用，已提示手动设置路径")
            return null
        }
    }

    /** API 29+ 构造 ROLE_DIALER 角色申请 intent；不可用 / 异常时返回 null 触发兜底。 */
    internal fun createDialerRoleIntent(): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val rm = activity.getSystemService(RoleManager::class.java) ?: return null
            if (!rm.isRoleAvailable(RoleManager.ROLE_DIALER)) return null
            rm.createRequestRoleIntent(RoleManager.ROLE_DIALER)
        } catch (e: Exception) {
            CrashLogger.trace(
                "默认电话应用：角色接口不可用 ${e.javaClass.simpleName}: ${e.message}"
            )
            null
        }
    }
}
