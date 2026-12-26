package com.danielealbano.androidremotecontrolmcp.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.data.model.ServerLogEntry
import com.danielealbano.androidremotecontrolmcp.di.PairedComputersDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A computer the user approved on this device for Auto-discovery.
 *
 * @property id The random ID the computer chose for itself: approving it again replaces its entry.
 * @property tokenHash SHA-256 of its token, in hexadecimal. The token itself is kept only by the computer.
 */
@Serializable
data class PairedComputer(
    val id: String,
    val name: String,
    val tokenHash: String,
    val createdAtMs: Long,
    val lastUsedAtMs: Long,
)

/** The approved computers, each with a token of its own, kept in memory and in a DataStore of their own. */
@Singleton
class PairedComputers
    @Inject
    constructor(
        @PairedComputersDataStore private val dataStore: DataStore<Preferences>,
        private val serverLog: ServerLogRepository,
    ) {
        private val json = Json { ignoreUnknownKeys = true }
        private val snapshot = MutableStateFlow<List<PairedComputer>>(emptyList())
        private val mutex = Mutex()
        private var seeded = false

        fun observe(): Flow<List<PairedComputer>> =
            flow {
                mutex.withLock { seedLocked() }
                emitAll(snapshot)
            }

        /** Adds the computer the user approved, replacing the one with its [id], and returns its new token. */
        suspend fun add(
            id: String,
            name: String,
            nowMs: Long,
        ): String =
            mutex.withLock {
                seedLocked()
                val token = ByteArray(TOKEN_BYTES).also(secureRandom::nextBytes).toHexString()
                val computer = PairedComputer(id, name, hashOf(token), createdAtMs = nowMs, lastUsedAtMs = nowMs)
                persistLocked(snapshot.value.filterNot { it.id == id } + computer)
                token
            }

        /** Whether [token] is the one of an approved computer, which counts as a use of it. */
        suspend fun accepts(
            token: String,
            nowMs: Long,
        ): Boolean =
            mutex.withLock {
                seedLocked()
                val hash = hashOf(token)
                val computer = snapshot.value.firstOrNull { it.tokenHash == hash }
                // Not written to the disk on every request
                if (computer != null && nowMs - computer.lastUsedAtMs >= LAST_USED_STEP_MS) {
                    persistLocked(snapshot.value.map { if (it == computer) it.copy(lastUsedAtMs = nowMs) else it })
                }
                computer != null
            }

        /** Takes the access of a computer away: its token stops working at once. */
        suspend fun remove(id: String) {
            mutex.withLock {
                seedLocked()
                val computer = snapshot.value.firstOrNull { it.id == id } ?: return
                persistLocked(snapshot.value - computer)
                serverLog.log(ServerLogEntry.Type.SERVER, R.string.log_computer_removed, computer.name)
            }
        }

        private suspend fun seedLocked() {
            if (seeded) return
            dataStore.data.first()[COMPUTERS_KEY]?.let { snapshot.value = json.decodeFromString(it) }
            seeded = true
        }

        private suspend fun persistLocked(computers: List<PairedComputer>) {
            dataStore.edit { it[COMPUTERS_KEY] = json.encodeToString(computers) }
            snapshot.value = computers
        }

        private fun hashOf(token: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest(token.toByteArray()).toHexString()
        }

        private companion object {
            const val TOKEN_BYTES = 32
            const val LAST_USED_STEP_MS = 60_000L
            val COMPUTERS_KEY = stringPreferencesKey("paired_computers")
            val secureRandom = SecureRandom()
        }
    }
