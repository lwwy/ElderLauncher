package com.example.elderlauncher.core

import android.content.Context
import com.example.elderlauncher.R
import com.example.elderlauncher.data.Prefs
import java.util.Calendar

/**
 * 低电量播报的统一判定与节奏控制。
 *
 * 背景：ACTION_BATTERY_LOW 不在 Android 8.0+ 的「隐式广播豁免清单」内，
 * Manifest 静态注册的接收器在多数 ROM 上会被系统拦截（Background execution not allowed），
 * 因此不能只靠静态广播触发播报。
 *
 * 两条触发路径共用这里的状态，避免同一次低电量被播多次：
 * 1. 主路径：桌面动态注册的 ACTION_BATTERY_CHANGED，由 [onBatteryChanged] 按
 *    百分比 + 充电状态判定；桌面时钟每整分 tick 也会带着缓存电量再调用一次
 *    （见 HomeActivity.clockRunnable），用来把「每 30 分钟」和免打扰边界按点触发，
 *    不依赖系统恰好在那一刻投递电量广播；
 * 2. 兼容路径：少数仍会投递 ACTION_BATTERY_LOW / BATTERY_OKAY 的 ROM，
 *    由 [onSystemLowBattery] / [onSystemBatteryOkay] 处理。
 *
 * 系统级定时哨兵（AlarmManager）也复用本状态机，见 [LowBatteryAlarmScheduler]。
 * [onBatteryChanged] / [onSystemLowBattery] 返回「本次是否真的播出了声音」，
 * 供调用方决定 wakelock 持有长短，生产逻辑不依赖测试计数器。
 *
 * 用户拍板的节奏：
 * - 跌破 20% 立即播一次，之后**每 30 分钟**再提醒一次，直到条件解除；
 * - 插上充电器 / 电量回升到 25% 以上 → 本轮清零、停止重复提醒；
 * - 固定免打扰时段 22:00–07:00（跨午夜）内不播，且**不占用次数**；
 *   离开时段后若仍低电量、未充电，**补播一次**，之后回到 30 分钟节奏；
 * - 免打扰时段写死在代码里，不进设置页、不提供开关、不需要任何权限。
 *
 * 阈值带迟滞：低于 LOW_THRESHOLD 才开启新一轮，回升到 RESET_THRESHOLD 以上才复位，
 * 防止电量在临界值上下抖动时反复打扰老人。注意迟滞带内**不是终止本轮**：
 * 已开播的轮次仍要按 30 分钟节奏继续，否则哨兵在 20~25% 区间每 30 分钟空转、
 * 漏掉重复提醒（v1.2.17 修复）。
 */
object LowBatteryAnnouncer {

    /** 与桌面电量卡片变红的阈值保持一致（updateBattery 用 pct < 20） */
    private const val LOW_THRESHOLD = 20
    internal const val RESET_THRESHOLD = 25

    /** 低电量期间的重复提醒间隔：30 分钟 */
    internal const val REPEAT_INTERVAL_MS = 30L * 60L * 1000L

    /** 固定免打扰时段 22:00–07:00（距零点的分钟数，跨午夜）——免打扰边界的唯一真值源 */
    internal const val QUIET_START_MIN = 22 * 60
    internal const val QUIET_END_MIN = 7 * 60

    /** 供定时哨兵对齐触发时刻的两个边界（小时*60+分钟），避免调度器另写一份 7/22 */
    internal fun quietBoundaryMinutes(): List<Int> = listOf(QUIET_START_MIN, QUIET_END_MIN)

    /**
     * 可替换的时钟，仅供单元测试精确驱动时间与模拟跨夜。
     * 生产永远是系统时间；[resetForTest] 会把它固定到白天 12:00，
     * 避免测试恰好在免打扰时段运行而全部被跳过。
     */
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /** 持久化存储抽象：生产用 SharedPreferences，单元测试用内存桩避免跨用例污染 */
    internal interface StateStore {
        fun load(): Pair<Long, Boolean>
        fun save(lastAnnounceAt: Long, quietPending: Boolean)
    }

    private const val PREF_LAST_ANNOUNCE_AT = "low_battery_last_announce_at"
    private const val PREF_QUIET_PENDING = "low_battery_quiet_pending"

    private var store: StateStore? = null
    private var loaded = false

    private fun store(ctx: Context): StateStore = store ?: run {
        val sp = ctx.getSharedPreferences("elder_prefs", Context.MODE_PRIVATE)
        object : StateStore {
            override fun load(): Pair<Long, Boolean> =
                sp.getLong(PREF_LAST_ANNOUNCE_AT, 0L) to sp.getBoolean(PREF_QUIET_PENDING, false)

            override fun save(lastAnnounceAt: Long, quietPending: Boolean) {
                sp.edit()
                    .putLong(PREF_LAST_ANNOUNCE_AT, lastAnnounceAt)
                    .putBoolean(PREF_QUIET_PENDING, quietPending)
                    .commit()
            }
        }.also { store = it }
    }

    /** 进程启动后惰性加载一次，避免进程被杀导致 30 分钟去重 / 免打扰补播状态丢失 */
    private fun ensureLoaded(ctx: Context) {
        if (loaded) return
        val (last, pending) = store(ctx).load()
        lastAnnounceAt = last
        quietPending = pending
        loaded = true
    }

    private fun persist(ctx: Context) {
        if (loaded) store(ctx).save(lastAnnounceAt, quietPending)
    }

    /** 上次真正播出声音的时间戳（0 = 本轮还没播过，持久化） */
    private var lastAnnounceAt: Long = 0L

    /** 免打扰时段内本该播但被跳过，离开时段后补播一次（持久化） */
    private var quietPending = false

    /** 供定时哨兵读取免打扰待补播状态，决定是否需要继续保持周期唤醒 */
    internal fun hasQuietPending(ctx: Context): Boolean {
        ensureLoaded(ctx)
        return quietPending
    }

    /** 仅供单元测试观测播报次数（生产逻辑不依赖它） */
    internal var announceCount = 0
        private set

    /** 仅供单元测试观测本次播报实际走的音源分支（生产逻辑不依赖它） */
    internal var lastRoute: LowBatterySound.Route = LowBatterySound.Route.FALLBACK
        private set

    /**
     * 当前分钟是否落在固定免打扰窗口内。
     * 跨午夜（start > end）时命中「22:00 之后」或「07:00 之前」两段。
     */
    internal fun isInQuietWindow(minuteOfDay: Int): Boolean {
        val m = Math.floorMod(minuteOfDay, 24 * 60)
        return if (QUIET_START_MIN < QUIET_END_MIN) {
            m in QUIET_START_MIN until QUIET_END_MIN
        } else {
            m >= QUIET_START_MIN || m < QUIET_END_MIN
        }
    }

    private fun minuteOfDay(nowMillis: Long): Int {
        val c = Calendar.getInstance()
        c.timeInMillis = nowMillis
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    /** 本轮还没播过，或距上次播报已满 30 分钟 */
    private fun shouldAnnounce(now: Long): Boolean =
        lastAnnounceAt == 0L || now - lastAnnounceAt >= REPEAT_INTERVAL_MS

    /** 结束本轮：充电、电量回升、系统 BATTERY_OKAY 时调用 */
    private fun resetCycle(ctx: Context) {
        lastAnnounceAt = 0L
        quietPending = false
        persist(ctx)
    }

    /**
     * 由 ACTION_BATTERY_CHANGED（以及桌面整分 tick / 系统级定时哨兵）驱动。
     * @param pct 当前电量百分比，无法取得时为负
     * @param charging 是否正在充电（EXTRA_PLUGGED != 0）
     * @return 本次是否真的播出了声音
     */
    @Synchronized
    fun onBatteryChanged(ctx: Context, pct: Int, charging: Boolean): Boolean {
        if (pct < 0) return false
        ensureLoaded(ctx)
        val now = clock()
        if (charging || pct >= RESET_THRESHOLD) {
            // 插上充电器 / 电量回升：停止重复提醒，本轮清零
            resetCycle(ctx)
            return false
        }
        // 迟滞带 [20,25)：只有「本轮从未播过、也没有待补播」时才拦截首次触发，
        // 因为 22% 不该开启新一轮。已开播的轮次必须继续走 evaluate，
        // 让 30 分钟节奏与免打扰补照常推进 —— 旧实现在这里无条件 return，
        // 导致哨兵在该区间每 30 分钟空转、重复提醒停摆。
        val inHysteresisBand = pct in LOW_THRESHOLD until RESET_THRESHOLD
        if (inHysteresisBand && lastAnnounceAt == 0L && !quietPending) return false
        return evaluate(ctx, now)
    }

    /** 系统 ACTION_BATTERY_LOW（仅部分 ROM 会投递到静态接收器） */
    @Synchronized
    fun onSystemLowBattery(ctx: Context): Boolean {
        ensureLoaded(ctx)
        return evaluate(ctx, clock())
    }

    /** 系统 ACTION_BATTERY_OKAY：电量已恢复，本轮结束 */
    @Synchronized
    fun onSystemBatteryOkay(ctx: Context) {
        ensureLoaded(ctx)
        resetCycle(ctx)
    }

    /**
     * 免打扰 + 补播 + 30 分钟节奏的统一判定。
     * @return 本次是否真的播出了声音
     */
    private fun evaluate(ctx: Context, now: Long): Boolean {
        if (now < lastAnnounceAt) {
            // 系统时间被回拨：钳制锚点到当前时刻，既不立即重复播报，也不会永远卡住
            lastAnnounceAt = now
            persist(ctx)
            return false
        }
        if (isInQuietWindow(minuteOfDay(now))) {
            // 时段内静音：不播、不占用时间戳；记下待补播，离开后补一次
            if (shouldAnnounce(now)) {
                quietPending = true
                persist(ctx)
            }
            return false
        }
        if (quietPending) {
            // 免打扰结束后补播一次，补完回到正常 30 分钟节奏
            quietPending = false
            if (speak(ctx)) {
                lastAnnounceAt = now
                persist(ctx)
                return true
            }
            persist(ctx)
            return false
        }
        if (shouldAnnounce(now) && speak(ctx)) {
            lastAnnounceAt = now
            persist(ctx)
            return true
        }
        return false
    }

    /**
     * @return 是否真的播报了（开关关闭时不播，也不占用本轮标记）
     *
     * 音源：优先播放应用内置提示音；内置音播放失败时回退系统 TTS 念固定文案。
     * 阈值、迟滞、节奏状态一律不受影响 —— 只要「播出了声音」（无论哪种音源），就照常占用本轮标记。
     */
    private fun speak(ctx: Context): Boolean {
        if (!Prefs.enabled(ctx, Prefs.ANN_LOW)) return false
        val playOk = LowBatterySound.play(ctx)
        val route = LowBatterySound.resolveRoute(playOk)
        lastRoute = route
        if (route == LowBatterySound.Route.FALLBACK) {
            // 内置提示音播放失败 → 回退系统语音，绝不静默失败
            TtsManager.speakNow(ctx, ctx.getString(R.string.ann_low_battery))
        }
        CrashLogger.trace("低电量播报：音源=${route.name}")
        announceCount++
        return true
    }

    /** 仅供单元测试复位进程内状态，切换到内存存储桩，避免污染真实偏好与用例间互相影响 */
    internal fun resetForTest() {
        store = object : StateStore {
            private var last = 0L
            private var pending = false
            override fun load(): Pair<Long, Boolean> = last to pending
            override fun save(lastAnnounceAt: Long, quietPending: Boolean) {
                last = lastAnnounceAt
                pending = quietPending
            }
        }
        loaded = true
        lastAnnounceAt = 0L
        quietPending = false
        announceCount = 0
        lastRoute = LowBatterySound.Route.FALLBACK
        // 固定到本地白天 12:00：让既有断言与免打扰窗口解耦，任何时刻跑测试结果一致
        val fixed = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        clock = { fixed }
    }
}
