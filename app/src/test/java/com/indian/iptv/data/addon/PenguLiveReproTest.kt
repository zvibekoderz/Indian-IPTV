package com.indian.iptv.data.addon

import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Temporary live reproduction for the pengu.uk add-on report. Not for committing. */
class PenguLiveReproTest {

    private val url = "https://pengu.uk/%7B%22auth_token%22%3A%22rlwyn_SZD9HjDyQEEd8HxEGiSc_GSDUBNXf5a7e2Vlg%22%7D/manifest.json"

    @Test
    fun reproduce() = runBlocking {
        val normalized = StremioAddon.normalize(url)
        println("NORMALIZED: $normalized")
        val addon = StremioAddon.create(url)
        println("ADDON: ${addon != null}")
        if (addon == null) return@runBlocking
        try {
            val manifest = addon.manifest()
            println("MANIFEST OK: ${manifest.name}, catalogs=${manifest.catalogs.size}")
            manifest.catalogs.forEach { println("  catalog ${it.type}/${it.id} '${it.name}' extras=${it.extras}") }
            val catalog = manifest.catalogs.first()
            val metas = addon.catalog(catalog.type, catalog.id)
            println("CATALOG OK: ${metas.size} metas")
            val first = metas.first()
            println("FIRST META: id=${first.id} type=${first.type} name=${first.name} drm=${first.isDrm}")
            val streams = addon.streams(first.type, first.id)
            println("STREAMS: ${streams.size}")
            streams.forEach { println("  stream label=${it.label} drm=${it.isDrm} url=${it.url.take(60)}") }
        } catch (e: Exception) {
            println("FAILED: ${e.javaClass.name}: ${e.message}")
            e.printStackTrace()
        }
        Unit
    }
}
