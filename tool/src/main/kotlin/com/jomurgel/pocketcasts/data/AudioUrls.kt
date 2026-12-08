package com.jomurgel.pocketcasts.data

import java.net.URI

/**
 * Episode audio URLs come from the podcast feed and from other devices'
 * Up Next. Only http and https are ever fetched or handed to the player:
 * anything else (file:, content:, data:, asset:...) could point the player
 * at files on the phone. Plain http stays allowed because many feeds still
 * publish their audio that way.
 */
fun isAllowedAudioUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val uri = try {
        URI(url.trim())
    } catch (_: Exception) {
        return false
    }
    val scheme = uri.scheme?.lowercase()
    return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
}

private val EPISODE_ID = Regex("^[A-Za-z0-9-]{1,64}$")

/** Episode ids name download files, so they must be plain ids, never paths. */
fun isSafeEpisodeId(uuid: String): Boolean = EPISODE_ID.matches(uuid)
