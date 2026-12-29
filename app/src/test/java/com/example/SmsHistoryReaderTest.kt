package com.example

import com.example.messenger.SmsHistoryReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsHistoryReaderTest {

    @Test
    fun `normalizePhoneKey unifies Iranian mobile formats and Persian digits`() {
        val expected = "9123456789"
        assertEquals(expected, SmsHistoryReader.normalizePhoneKey("+98 912 345 6789"))
        assertEquals(expected, SmsHistoryReader.normalizePhoneKey("00989123456789"))
        assertEquals(expected, SmsHistoryReader.normalizePhoneKey("09123456789"))
        assertEquals(expected, SmsHistoryReader.normalizePhoneKey("9123456789"))
        assertEquals(expected, SmsHistoryReader.normalizePhoneKey("\u202A۰۹۱۲-۳۴۵-۶۷۸۹\u202C"))
    }

    @Test
    fun `normalizePhoneKey keeps shortcodes and alphanumeric senders distinct`() {
        assertEquals("20004000", SmsHistoryReader.normalizePhoneKey("20004000"))
        assertEquals("irancell", SmsHistoryReader.normalizePhoneKey("  Irancell  "))
        assertEquals("bankmelli", SmsHistoryReader.normalizePhoneKey("Bank-Melli"))
        assertEquals("", SmsHistoryReader.normalizePhoneKey("   "))
    }

    @Test
    fun `looksLikePhoneNumber detects numbers and shortcodes while rejecting names`() {
        assertTrue(SmsHistoryReader.looksLikePhoneNumber("+98 912 345 6789"))
        assertTrue(SmsHistoryReader.looksLikePhoneNumber("۰۹۱۲۳۴۵۶۷۸۹"))
        assertTrue(SmsHistoryReader.looksLikePhoneNumber("20004000"))
        assertTrue(SmsHistoryReader.looksLikePhoneNumber("981"))
        assertFalse(SmsHistoryReader.looksLikePhoneNumber("علی رضایی"))
        assertFalse(SmsHistoryReader.looksLikePhoneNumber("Irancell"))
        assertFalse(SmsHistoryReader.looksLikePhoneNumber("12"))
    }
}
