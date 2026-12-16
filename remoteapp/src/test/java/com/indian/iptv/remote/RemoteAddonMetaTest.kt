package com.indian.iptv.remote

import com.indian.iptv.remote.data.parseAddonMetaJson
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteAddonMetaTest {

    @Test
    fun cncOtherEpisodesKeepTheirPlaybackIdAndDetails() {
        val meta = parseAddonMetaJson(
            JSONObject(
                """{
                    "id":"cnc:series","type":"other","addon":"http://tv:8080","count":1,
                    "episodes":[{
                        "id":"cnc:episode-1","title":"Pilot","season":1,"episode":1,
                        "released":"2026-01-02T00:00:00Z",
                        "thumbnail":"https://img.example/pilot.jpg",
                        "overview":"The first episode"
                    }],
                    "sources":[]
                }""".trimIndent(),
            ),
            type = "other",
            id = "cnc:series",
            addonBase = "http://tv:8080",
        )

        assertEquals("other", meta.type)
        assertTrue(meta.sources.isEmpty())
        val episode = meta.episodes.single()
        assertEquals("cnc:episode-1", episode.id)
        assertEquals(1, episode.season)
        assertEquals(1, episode.episode)
        assertEquals("https://img.example/pilot.jpg", episode.thumbnail)
        assertEquals("The first episode", episode.overview)
    }

    @Test
    fun nullOptionalEpisodeFieldsBecomeKotlinNulls() {
        val meta = parseAddonMetaJson(
            JSONObject(
                """{"episodes":[{
                    "id":"episode","title":"One","season":0,"episode":1,
                    "released":null,"thumbnail":null,"overview":null
                }]}""".trimIndent(),
            ),
            type = "other",
            id = "series",
            addonBase = "http://tv:8080",
        )
        val episode = meta.episodes.single()
        assertEquals(null, episode.released)
        assertEquals(null, episode.thumbnail)
        assertEquals(null, episode.overview)
    }
}
