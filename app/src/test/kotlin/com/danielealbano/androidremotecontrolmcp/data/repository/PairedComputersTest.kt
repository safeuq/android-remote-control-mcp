package com.danielealbano.androidremotecontrolmcp.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.danielealbano.androidremotecontrolmcp.testutil.RecordingServerLogRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@DisplayName("PairedComputers")
class PairedComputersTest {
    @TempDir
    lateinit var folder: File

    private val scope = TestScope(UnconfinedTestDispatcher())
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope.backgroundScope) { File(folder, "computers.preferences_pb") }
    }
    private lateinit var computers: PairedComputers

    @BeforeEach
    fun setUp() {
        computers = PairedComputers(dataStore, RecordingServerLogRepository())
    }

    @Test
    fun `only the token given to a computer is accepted, also after a restart, and it is not stored`() =
        scope.runTest {
            val token = computers.add("a", "Laptop", nowMs = 1)
            val restarted = PairedComputers(dataStore, RecordingServerLogRepository())

            assertTrue(restarted.accepts(token, nowMs = 2))
            assertFalse(restarted.accepts("", nowMs = 2))
            assertFalse(restarted.accepts(token.reversed(), nowMs = 2))
            assertFalse(
                dataStore.data
                    .first()
                    .toString()
                    .contains(token),
            )
        }

    @Test
    fun `approving a computer again replaces its token`() =
        scope.runTest {
            val first = computers.add("a", "Laptop", nowMs = 1)
            val second = computers.add("a", "New name", nowMs = 2)

            assertFalse(computers.accepts(first, nowMs = 3))
            assertTrue(computers.accepts(second, nowMs = 3))
            assertEquals(listOf("New name"), computers.observe().first().map { it.name })
        }

    @Test
    fun `a removed computer loses access and the others keep theirs`() =
        scope.runTest {
            val removed = computers.add("a", "Laptop", nowMs = 1)
            val kept = computers.add("b", "Desktop", nowMs = 1)

            computers.remove("a")

            assertFalse(computers.accepts(removed, nowMs = 2))
            assertTrue(computers.accepts(kept, nowMs = 2))
        }

    @Test
    fun `the last use is kept to the minute`() =
        scope.runTest {
            val token = computers.add("a", "Laptop", nowMs = 0)

            computers.accepts(token, nowMs = 59_999)
            assertEquals(
                0,
                computers
                    .observe()
                    .first()
                    .single()
                    .lastUsedAtMs,
            )
            computers.accepts(token, nowMs = 60_000)
            assertEquals(
                60_000,
                computers
                    .observe()
                    .first()
                    .single()
                    .lastUsedAtMs,
            )
        }
}
