package com.example.elderlauncher.phone.call

/**
 * 设置页「通话界面预览」测试入口的数据映射。
 *
 * 仅用于本地模拟来电 / 通话中界面：不绑定 Telecom、不调用 [ElderInCallService]、
 * 不触发真实接听、挂断或音频路由切换。Activity 按 [incomingState] 返回的
 * [CallUiState] 直接渲染，接听后在本地把状态切到 [CallUiMode.ACTIVE]。
 *
 * 三种预览场景：
 *  - [SCENARIO_AVATAR]：本地第一个常用联系人槽位，头像按槽位加载；
 *  - [SCENARIO_NO_AVATAR]：本地联系人姓名 / 号码，不显示头像占位图；
 *  - [SCENARIO_UNKNOWN]：陌生来电，只显示号码，不显示姓名和头像占位图。
 */
object CallPreview {
    /** Intent extra：true 表示本次为本地预览模式，跳过真实服务注册。 */
    const val EXTRA_MOCK_PREVIEW = "extra_mock_preview"

    /** Intent extra：预览场景编号，取值 [SCENARIO_AVATAR] / [SCENARIO_NO_AVATAR] / [SCENARIO_UNKNOWN]。 */
    const val EXTRA_SCENARIO = "extra_mock_scenario"

    /** Intent extra：预览初始界面模式，取值 [CallUiMode.INCOMING] 或 [CallUiMode.DIALING]。 */
    const val EXTRA_MOCK_MODE = "extra_mock_mode"

    /** 有头像：本地第一个常用联系人槽位，头像按槽位加载。 */
    const val SCENARIO_AVATAR = 0

    /** 无头像：本地联系人姓名 / 号码，头像槽位置 -1，界面隐藏头像占位图。 */
    const val SCENARIO_NO_AVATAR = 1

    /** 陌生来电：姓名为空，只显示号码；头像槽位置 -1，界面隐藏头像占位图。 */
    const val SCENARIO_UNKNOWN = 2

    /** 预览使用的本地联系人槽位（第一个常用联系人）。 */
    const val CONTACT_SLOT = 0

    /**
     * 按场景构造预览初始界面状态。纯数据映射，不接触 Android 框架，便于单元测试。
     *
     * @param scenario 三种场景之一；未知编号按 [SCENARIO_UNKNOWN] 处理。
     * @param contactName 本地联系人姓名；无联系人或空串时传 null。
     * @param contactNumber 本地联系人号码；无联系人时传 null。
     * @param mode 预览初始模式：来电或去电拨号中。
     */
    fun incomingState(
        scenario: Int,
        contactName: String?,
        contactNumber: String?,
        mode: Int = CallUiMode.INCOMING
    ): CallUiState {
        val name = contactName?.takeIf { it.isNotBlank() }
        return when (scenario) {
            SCENARIO_AVATAR -> CallUiState(
                mode = mode,
                number = contactNumber.orEmpty(),
                name = name,
                avatarSlot = CONTACT_SLOT
            )
            SCENARIO_NO_AVATAR -> CallUiState(
                mode = mode,
                number = contactNumber.orEmpty(),
                name = name,
                avatarSlot = -1
            )
            else -> CallUiState(
                mode = mode,
                number = "13800138000",
                name = null,
                avatarSlot = -1
            )
        }
    }
}
