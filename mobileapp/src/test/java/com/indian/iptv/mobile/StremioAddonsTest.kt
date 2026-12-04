package com.indian.iptv.mobile

import com.indian.iptv.mobile.data.StremioAddons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StremioAddonsTest {

    @Test
    fun unusableUrlsAreDropped() {
        val addons = StremioAddons(listOf("127.0.0.1:8080", "", "   ", "ftp://nope"))
        assertEquals(1, addons.clients.size)
        assertEquals("http://127.0.0.1:8080", addons.clients.single().baseUrl)
    }

    @Test
    fun duplicateUrlsAreCollapsed() {
        val addons = StremioAddons(
            listOf(
                "http://127.0.0.1:8080/manifest.json",
                "http://127.0.0.1:8080",
                "http://192.168.1.19:8080",
            ),
        )
        assertEquals(2, addons.clients.size)
        assertEquals(
            listOf("http://127.0.0.1:8080", "http://192.168.1.19:8080"),
            addons.clients.map { it.baseUrl },
        )
    }

    @Test
    fun anEmptyListHasNoClients() {
        assertTrue(StremioAddons(emptyList()).isEmpty)
    }
}
