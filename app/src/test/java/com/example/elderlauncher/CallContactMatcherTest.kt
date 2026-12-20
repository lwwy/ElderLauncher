package com.example.elderlauncher

import com.example.elderlauncher.data.LocalContacts
import com.example.elderlauncher.phone.call.CallContactMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 来电号码归一化与匹配的纯逻辑回归：分隔符 / 国家码前缀去除、完整号码与
 * 手机号后缀匹配、无匹配兜底 null。不依赖 Android 框架。
 */
class CallContactMatcherTest {

    private fun contact(phone: String, name: String = "张阿姨") =
        LocalContacts.Contact(name = name, phone = phone)

    @Test
    fun normalize_stripsSeparatorsAndCountryCode() {
        assertEquals("13800138000", CallContactMatcher.normalize(" 138-0013-8000 "))
        assertEquals("13800138000", CallContactMatcher.normalize("+86 138 0013 8000"))
        assertEquals("13800138000", CallContactMatcher.normalize("008613800138000"))
        assertEquals("", CallContactMatcher.normalize(null))
        assertEquals("", CallContactMatcher.normalize(""))
    }

    @Test
    fun match_exactNormalizedNumberHits() {
        val contacts = listOf(contact("13800138000"))
        val matched = CallContactMatcher.match(contacts, "13800138000")
        assertEquals("13800138000", matched?.phone)
    }

    @Test
    fun match_formattedIncomingNumberHitsStoredContact() {
        val contacts = listOf(contact("13800138000"))
        val matched = CallContactMatcher.match(contacts, "+86 138-0013-8000")
        assertEquals("张阿姨", matched?.name)
    }

    @Test
    fun match_mobileSuffixHitsWhenStoredWithoutCountryCode() {
        val contacts = listOf(contact("13800138000"))
        // 来电带国家码、本地存裸号：末 11 位后缀应命中
        val matched = CallContactMatcher.match(contacts, "8613800138000")
        assertEquals("13800138000", matched?.phone)
    }

    @Test
    fun match_noMatchReturnsNull() {
        val contacts = listOf(contact("13800138000"))
        assertNull(CallContactMatcher.match(contacts, "13911112222"))
        assertNull(CallContactMatcher.match(emptyList(), "13800138000"))
        assertNull(CallContactMatcher.match(contacts, ""))
    }

    @Test
    fun match_shortNumbersDoNotFalsePositiveOnSuffix() {
        val contacts = listOf(contact("123456"))
        // 短号后缀不足 7 位，不允许后缀误命中
        assertNull(CallContactMatcher.match(contacts, "999123456"))
    }
}
