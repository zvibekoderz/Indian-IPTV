package com.indian.iptv.remote

import com.indian.iptv.remote.data.WakeOnLan
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WakeOnLanTest {

    @Test
    fun magicPacketHasHeaderAndSixteenMacCopies() {
        val packet = WakeOnLan.magicPacket("AA:BB:CC:DD:EE:FF")
        assertEquals(102, packet.size)
        assertTrue(packet.take(6).all { it == 0xff.toByte() })
        val mac = byteArrayOf(0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte(), 0xdd.toByte(), 0xee.toByte(), 0xff.toByte())
        for (copy in 0 until 16) {
            assertArrayEquals(mac, packet.copyOfRange(6 + copy * 6, 12 + copy * 6))
        }
    }

    @Test
    fun macSeparatorsAreOptional() {
        assertArrayEquals(
            WakeOnLan.magicPacket("00-11-22-33-44-55"),
            WakeOnLan.magicPacket("001122334455"),
        )
    }

    @Test
    fun invalidMacIsRejectedInsteadOfSendingAWrongPacket() {
        try {
            WakeOnLan.magicPacket("not-a-mac")
            fail("Expected invalid MAC to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun broadcastUsesConfiguredValueOrHostSubnet() {
        assertEquals("192.168.1.255", WakeOnLan.broadcastFor("192.168.1.19:8766", ""))
        assertEquals("10.0.0.255", WakeOnLan.broadcastFor("http://10.0.0.8/", ""))
        assertEquals("192.168.50.255", WakeOnLan.broadcastFor("192.168.1.19", "192.168.50.255"))
        assertEquals("255.255.255.255", WakeOnLan.broadcastFor("tv.local", ""))
    }
}
