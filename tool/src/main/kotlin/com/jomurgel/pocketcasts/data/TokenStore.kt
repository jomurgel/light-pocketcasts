package com.jomurgel.pocketcasts.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

/** Tokens and account identity persisted between launches. */
data class AuthTokens(
    val accessToken: String,
    val refreshToken: String,
    val email: String,
    val accountUuid: String,
)

interface TokenStore {
    suspend fun read(): AuthTokens?
    suspend fun write(tokens: AuthTokens)

    /**
     * Writes [tokens] only if the stored refresh token is still
     * [expectedRefreshToken], in one atomic step. A token refresh uses this so
     * that a sign-out (or a sign-in to another account) that happened while
     * the refresh was on the network is not undone when it returns.
     */
    suspend fun replaceIfCurrent(expectedRefreshToken: String, tokens: AuthTokens): Boolean

    suspend fun clear()

    /** Drop the tokens but remember whose data is cached on this device. */
    suspend fun expire()

    /** Identity of the account whose data is cached, signed in or not. */
    suspend fun cachedAccount(): String?
}

// Written by versions before tokens were encrypted; migrated on first use.
private val LEGACY_ACCESS = stringPreferencesKey("pc_access_token")
private val LEGACY_REFRESH = stringPreferencesKey("pc_refresh_token")
private val LEGACY_EMAIL = stringPreferencesKey("pc_email")
private val LEGACY_UUID = stringPreferencesKey("pc_account_uuid")

private val KEY_ACCESS = stringPreferencesKey("pc_access_token_enc")
private val KEY_REFRESH = stringPreferencesKey("pc_refresh_token_enc")
private val KEY_EMAIL = stringPreferencesKey("pc_email_enc")
private val KEY_UUID = stringPreferencesKey("pc_account_uuid_enc")

private val LEGACY_TO_ENCRYPTED = listOf(
    LEGACY_ACCESS to KEY_ACCESS,
    LEGACY_REFRESH to KEY_REFRESH,
    LEGACY_EMAIL to KEY_EMAIL,
    LEGACY_UUID to KEY_UUID,
)

/**
 * Stands in for an account whose identity can no longer be decrypted (the
 * key is gone, e.g. data restored onto another device). It never equals a
 * real identity, so the next sign-in wipes that account's leftovers.
 */
internal const val UNREADABLE_ACCOUNT = "\u0000unreadable"

/**
 * DataStore-backed implementation on the tool's shared preferences store.
 * Every value is sealed with [cipher] (an Android Keystore key on device), so
 * the file on its own (a backup, a copy) holds nothing usable.
 */
class DataStoreTokenStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: TokenCipher,
) : TokenStore {

    @Volatile
    private var migrated = false

    override suspend fun read(): AuthTokens? {
        migrateLegacy()
        val prefs = dataStore.data.first()
        val sealedAccess = prefs[KEY_ACCESS] ?: return null
        val sealedRefresh = prefs[KEY_REFRESH] ?: return null
        val access = cipher.decrypt(sealedAccess)
        val refresh = cipher.decrypt(sealedRefresh)
        if (access == null || refresh == null) {
            // Can't be decrypted on this device: treat as signed out.
            expire()
            return null
        }
        return AuthTokens(
            accessToken = access,
            refreshToken = refresh,
            email = prefs[KEY_EMAIL]?.let(cipher::decrypt).orEmpty(),
            accountUuid = prefs[KEY_UUID]?.let(cipher::decrypt).orEmpty(),
        )
    }

    override suspend fun write(tokens: AuthTokens) {
        migrateLegacy()
        dataStore.edit { prefs -> prefs.put(tokens) }
    }

    override suspend fun replaceIfCurrent(expectedRefreshToken: String, tokens: AuthTokens): Boolean {
        migrateLegacy()
        var replaced = false
        dataStore.edit { prefs ->
            val current = prefs[KEY_REFRESH]?.let(cipher::decrypt)
            if (current == expectedRefreshToken) {
                prefs.put(tokens)
                replaced = true
            }
        }
        return replaced
    }

    override suspend fun clear() {
        dataStore.edit { prefs ->
            (LEGACY_TO_ENCRYPTED.map { it.first } + LEGACY_TO_ENCRYPTED.map { it.second })
                .forEach { prefs.remove(it) }
        }
    }

    override suspend fun expire() {
        dataStore.edit { prefs ->
            listOf(KEY_ACCESS, KEY_REFRESH, LEGACY_ACCESS, LEGACY_REFRESH).forEach { prefs.remove(it) }
        }
    }

    override suspend fun cachedAccount(): String? {
        migrateLegacy()
        val prefs = dataStore.data.first()
        val sealedUuid = prefs[KEY_UUID]
        val sealedEmail = prefs[KEY_EMAIL]
        if (sealedUuid == null && sealedEmail == null) return null
        val uuid = sealedUuid?.let { cipher.decrypt(it) ?: return UNREADABLE_ACCOUNT }.orEmpty()
        val email = sealedEmail?.let { cipher.decrypt(it) ?: return UNREADABLE_ACCOUNT }.orEmpty()
        return accountIdentity(uuid, email)
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.put(tokens: AuthTokens) {
        this[KEY_ACCESS] = cipher.encrypt(tokens.accessToken)
        this[KEY_REFRESH] = cipher.encrypt(tokens.refreshToken)
        this[KEY_EMAIL] = cipher.encrypt(tokens.email)
        this[KEY_UUID] = cipher.encrypt(tokens.accountUuid)
    }

    /** Re-seals plaintext values left by an older version, then deletes them. */
    private suspend fun migrateLegacy() {
        if (migrated) return
        dataStore.edit { prefs ->
            LEGACY_TO_ENCRYPTED.forEach { (legacy, encrypted) ->
                val plain = prefs[legacy] ?: return@forEach
                prefs[encrypted] = cipher.encrypt(plain)
                prefs.remove(legacy)
            }
        }
        migrated = true
    }
}

/** The account uuid, falling back to the email when the server sent none. */
fun accountIdentity(accountUuid: String, email: String): String? =
    accountUuid.ifBlank { email }.ifBlank { null }
