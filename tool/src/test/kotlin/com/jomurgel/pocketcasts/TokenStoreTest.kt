package com.jomurgel.pocketcasts

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.jomurgel.pocketcasts.data.AuthTokens
import com.jomurgel.pocketcasts.data.DataStoreTokenStore
import com.jomurgel.pocketcasts.data.TokenCipher
import com.jomurgel.pocketcasts.data.UNREADABLE_ACCOUNT
import java.util.Base64
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reversible stand-in for the Keystore cipher; [broken] simulates a lost key. */
private class FakeCipher : TokenCipher {
    var broken = false
    override fun encrypt(plain: String) = "sealed:" + Base64.getEncoder().encodeToString(plain.reversed().toByteArray())
    override fun decrypt(sealed: String): String? {
        if (broken || !sealed.startsWith("sealed:")) return null
        return String(Base64.getDecoder().decode(sealed.removePrefix("sealed:"))).reversed()
    }
}

class TokenStoreTest {
    private val dir = createTempDirectory("tokens").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dir.resolve("test.preferences_pb") }
    private val cipher = FakeCipher()
    private val store = DataStoreTokenStore(dataStore, cipher)
    private val tokens = AuthTokens("access-1", "refresh-1", "jo@example.com", "user-uuid-1")

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private suspend fun rawValues(): List<String> = dataStore.data.first().asMap().values.map { it.toString() }

    @Test
    fun `tokens round-trip and nothing is stored in plaintext`() = runTest {
        store.write(tokens)

        assertEquals(tokens, store.read())
        val raw = rawValues()
        listOf("access-1", "refresh-1", "jo@example.com", "user-uuid-1").forEach { secret ->
            assertFalse(raw.any { secret in it }, "$secret stored in plaintext")
        }
    }

    @Test
    fun `plaintext tokens from an older version are encrypted and removed`() = runTest {
        dataStore.edit {
            it[stringPreferencesKey("pc_access_token")] = "access-1"
            it[stringPreferencesKey("pc_refresh_token")] = "refresh-1"
            it[stringPreferencesKey("pc_email")] = "jo@example.com"
            it[stringPreferencesKey("pc_account_uuid")] = "user-uuid-1"
        }

        assertEquals(tokens, store.read())
        assertFalse(rawValues().any { "refresh-1" in it })
        assertEquals(4, dataStore.data.first().asMap().size)
    }

    @Test
    fun `tokens that can no longer be decrypted read as signed out`() = runTest {
        store.write(tokens)
        cipher.broken = true

        assertNull(store.read())
        assertEquals(UNREADABLE_ACCOUNT, store.cachedAccount())
    }

    @Test
    fun `replaceIfCurrent refuses once the tokens were cleared or replaced`() = runTest {
        store.write(tokens)
        val refreshed = tokens.copy(accessToken = "access-2", refreshToken = "refresh-2")

        assertTrue(store.replaceIfCurrent("refresh-1", refreshed))
        assertEquals(refreshed, store.read())

        store.clear()
        assertFalse(store.replaceIfCurrent("refresh-2", refreshed.copy(accessToken = "access-3")))
        assertNull(store.read())
        assertNull(store.cachedAccount())
    }

    @Test
    fun `expire keeps the account identity but drops the tokens`() = runTest {
        store.write(tokens)
        store.expire()

        assertNull(store.read())
        assertEquals("user-uuid-1", store.cachedAccount())
    }
}
