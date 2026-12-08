package com.jomurgel.pocketcasts

import com.jomurgel.pocketcasts.data.isAllowedAudioUrl
import com.jomurgel.pocketcasts.data.isSafeEpisodeId
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioUrlsTest {
    @Test
    fun `only http and https urls with a host are allowed`() {
        assertTrue(isAllowedAudioUrl("https://cdn.example.com/ep.mp3"))
        assertTrue(isAllowedAudioUrl("HTTPS://cdn.example.com/ep.mp3?x=1"))
        assertTrue(isAllowedAudioUrl("http://cdn.example.com/ep.mp3"))
        listOf(
            null, "", "  ", "ftp://cdn.example.com/ep.mp3", "http:///no-host.mp3",
            "file:///data/data/com.jomurgel.pocketcasts/files/datastore/x",
            "content://media/external/audio/1", "data:audio/mp3;base64,AAAA",
            "asset:///x.mp3", "https:///no-host.mp3", "not a url",
        ).forEach { assertFalse(isAllowedAudioUrl(it), "allowed: $it") }
    }

    @Test
    fun `episode ids must be plain ids`() {
        assertTrue(isSafeEpisodeId("3f2a9c1e-7b4d-4e0a-9c55-0a1b2c3d4e5f"))
        listOf("", "../secrets", "a/b", "a.b", "x".repeat(65)).forEach {
            assertFalse(isSafeEpisodeId(it), "allowed: $it")
        }
    }
}
