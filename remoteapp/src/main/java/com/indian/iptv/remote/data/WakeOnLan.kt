package com.indian.iptv.remote.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Standard 102-byte Wake-on-LAN magic packets, sent by the phone itself. */
object WakeOnLan {

    suspend fun wake(macAddress: String, broadcastAddress: String, host: String) =
        withContext(Dispatchers.IO) {
            val payload = magicPacket(macAddress)
            val target = InetAddress.getByName(broadcastFor(host, broadcastAddress))
            DatagramSocket().use { socket ->
                socket.broadcast = true
                // 9 is the conventional discard port; 7 (echo) is accepted by some TVs.
                listOf(9, 7).forEach { port ->
                    socket.send(DatagramPacket(payload, payload.size, target, port))
                }
            }
        }

    internal fun magicPacket(macAddress: String): ByteArray {
        val hex = macAddress.trim()
            .replace(":", "")
            .replace("-", "")
            .replace(".", "")
        require(hex.length == 12 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "Enter a valid six-byte TV MAC address"
        }
        val mac = ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return ByteArray(102).apply {
            for (i in 0..5) this[i] = 0xff.toByte()
            for (i in 0 until 16) mac.copyInto(this, 6 + i * 6)
        }
    }

    internal fun broadcastFor(host: String, configured: String): String {
        configured.trim().takeIf { it.isNotEmpty() }?.let { return it }
        val address = host.trim().substringAfter("://")
            .substringBefore('/')
            .substringBefore(':')
        val parts = address.split('.')
        return if (parts.size == 4 && parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }) {
            parts.take(3).joinToString(".") + ".255"
        } else {
            "255.255.255.255"
        }
    }
}
