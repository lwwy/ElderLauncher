package com.example.elderlauncher.phone.call

import com.example.elderlauncher.data.LocalContacts

/**
 * 来电号码 → 本地常用联系人匹配（纯逻辑，不依赖 Android 框架，便于单元测试）。
 *
 * 隐私口径：只与应用私有目录里保存的 [LocalContacts] 比对，不读取系统通讯录，
 * 因此不需要 READ_CONTACTS 权限；匹配不到时界面兜底显示「有人来电」。
 *
 * 归一化规则：
 *  - 去掉空格、横杠、括号、+ 等分隔符，只保留数字；
 *  - 去掉国家码前缀（0086 / +86 / 86），保证带国际前缀的号码也能对上本地存储；
 *  - 匹配先比完整归一化号码；不等时再比手机号末 11 位后缀，兼容本地存短号、
 *    来电带区号或国家码的情况。
 */
object CallContactMatcher {

    /** 归一化为纯数字（去除分隔符与国家码前缀）；空输入返回空串。 */
    internal fun normalize(raw: String?): String {
        var digits = raw?.filter { it.isDigit() }.orEmpty()
        if (digits.startsWith("0086") && digits.length > 11) {
            digits = digits.substring(4)
        } else if (digits.startsWith("86") && digits.length > 11) {
            digits = digits.substring(2)
        }
        return digits
    }

    /** 两个归一化号码是否匹配：完整相等，或手机号末 11 位后缀相等。 */
    internal fun matches(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val suffixA = a.takeLast(11)
        val suffixB = b.takeLast(11)
        // 后缀至少 7 位才允许后缀匹配，避免短号 / 分机号误命中
        return suffixA.length >= 7 && suffixA == suffixB
    }

    /** 在本地联系人列表里查找匹配项；无匹配或号码为空返回 null。 */
    fun match(contacts: List<LocalContacts.Contact>, number: String): LocalContacts.Contact? {
        val incoming = normalize(number)
        if (incoming.isEmpty()) return null
        return contacts.firstOrNull { matches(incoming, normalize(it.phone)) }
    }

    /**
     * 在「按槽位顺序排列、可含空槽位（null）」的列表里查找匹配项，返回其原始槽位号；
     * 无匹配或号码为空返回 -1。
     *
     * 关键：来电大卡片按原始槽位读取头像文件 contact_N.jpg，因此必须返回原始槽位号，
     * 不能返回「过滤空槽位后的列表下标」。举例：槽位 0 为空、联系人存于槽位 1 时，
     * 过滤后列表只有一个元素、下标为 0，若据此加载头像就会读 contact_0.jpg（空头像），
     * 姓名正确但头像错位。本方法保留空槽位占位，从源头杜绝该错位。
     */
    fun matchSlot(contacts: List<LocalContacts.Contact?>, number: String): Int {
        val incoming = normalize(number)
        if (incoming.isEmpty()) return -1
        for (i in contacts.indices) {
            val c = contacts[i] ?: continue
            if (matches(incoming, normalize(c.phone))) return i
        }
        return -1
    }
}
