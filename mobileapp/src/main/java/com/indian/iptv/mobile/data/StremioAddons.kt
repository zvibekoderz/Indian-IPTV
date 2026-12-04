package com.indian.iptv.mobile.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One add-on together with the result of reading its manifest.
 *
 * A failure is kept next to the add-on instead of aborting the whole connect:
 * one unreachable add-on must not hide the catalogues of the others.
 */
data class AddonConnection(
    val addon: StremioAddon,
    val manifest: StremioAddon.Manifest?,
    val error: String? = null,
) {
    val name: String get() = manifest?.name ?: addon.baseUrl
    val isReady: Boolean get() = manifest != null
}

/** A catalogue published by one of the connected add-ons. */
data class CatalogEntry(
    val addon: StremioAddon,
    val addonName: String,
    val catalog: StremioAddon.Catalog,
) {
    val key: String get() = "${addon.baseUrl}|${catalog.type}|${catalog.id}"
    val label: String get() = catalog.name
}

/** A stream offered by one of the connected add-ons. */
data class StreamEntry(
    val addon: StremioAddon,
    val stream: StremioAddon.Stream,
)

/**
 * Several Stremio-compatible add-ons, connected at the same time.
 *
 * The user can add as many add-on URLs as they like. Their catalogues are
 * merged into one browsable list, and a title that one add-on cannot resolve
 * is looked up in the others — so one dead or limited add-on no longer hides
 * the rest of the content.
 */
class StremioAddons(urls: List<String>) {

    /** The add-on clients, one per usable URL, in the order the user added them. */
    val clients: List<StremioAddon> = urls
        .mapNotNull { StremioAddon.create(it) }
        .distinctBy { it.baseUrl }

    val isEmpty: Boolean get() = clients.isEmpty()

    /**
     * Reads the manifest of every add-on.
     *
     * Never throws: an add-on that is down comes back with an [AddonConnection]
     * that carries the error message.
     */
    suspend fun connect(): List<AddonConnection> = withContext(Dispatchers.IO) {
        clients.map { addon ->
            runCatching { addon.manifest() }
                .fold(
                    onSuccess = { AddonConnection(addon, it) },
                    onFailure = {
                        AddonConnection(addon, null, it.message ?: "Couldn't reach the add-on")
                    },
                )
        }
    }

    /** Every catalogue of every connected add-on, in add-on order. */
    fun catalogs(connections: List<AddonConnection>): List<CatalogEntry> =
        connections.flatMap { connection ->
            val manifest = connection.manifest ?: return@flatMap emptyList()
            manifest.catalogs.map { catalog ->
                CatalogEntry(connection.addon, connection.name, catalog)
            }
        }

    /**
     * The streams for a title, newest add-on first.
     *
     * The add-on the title came from is asked first; the others are only used
     * when it has nothing to offer. Streams are ranked so a link with an
     * expired signature comes last — it is likely to be refused with a 403.
     */
    suspend fun streams(
        type: String,
        id: String,
        preferred: StremioAddon? = null,
    ): List<StreamEntry> = withContext(Dispatchers.IO) {
        val ordered = if (preferred != null && clients.any { it.baseUrl == preferred.baseUrl }) {
            listOf(preferred) + clients.filter { it.baseUrl != preferred.baseUrl }
        } else {
            clients
        }
        val found = mutableListOf<StreamEntry>()
        for (addon in ordered) {
            val streams = runCatching { addon.streams(type, id) }.getOrDefault(emptyList())
            if (streams.isNotEmpty()) {
                found += streams.map { StreamEntry(addon, it) }
                // The add-on that owns the title answered — the others would only
                // return the same content with a different id.
                break
            }
        }
        found.sortedWith(
            compareBy<StreamEntry> { it.stream.isDrm }
                .thenBy { StremioAddon.isExpiredUrl(it.stream.url) },
        )
    }
}
