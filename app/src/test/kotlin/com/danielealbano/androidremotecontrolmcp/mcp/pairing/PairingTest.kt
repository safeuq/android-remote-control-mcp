package com.danielealbano.androidremotecontrolmcp.mcp.pairing

import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputers
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.ApprovalState
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.OAuthApprovalCoordinatorImpl
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.OAuthPolicy
import com.danielealbano.androidremotecontrolmcp.testutil.RecordingServerLogRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.security.MessageDigest

@DisplayName("Pairing")
class PairingTest {
    private val approvals = OAuthApprovalCoordinatorImpl(RecordingServerLogRepository())
    private val computers = mockk<PairedComputers> { coEvery { add(any(), any(), any()) } returns "token" }
    private var now = 0L
    private val pairing = Pairing(CERTIFICATE_HASH, approvals, computers) { now }

    private suspend fun start(name: String = "Laptop") = requireNotNull(pairing.start(COMPUTER_ID, name, COMMITMENT))

    private suspend fun ask(): String {
        val started = start()
        assertTrue(pairing.confirm(started.pairingId, NONCE.toHexString(), "192.168.0.5"))
        return started.pairingId
    }

    /** The same values are in the plugin's test, so both sides show the same code. */
    @Test
    fun `the code is the one the plugin computes`() {
        val code = Pairing.codeOf(ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(32) { 3 })

        assertEquals("414213", code)
    }

    @Test
    fun `the user sees the code that comes from the certificate and both numbers`() =
        runTest {
            val started = start()
            pairing.confirm(started.pairingId, NONCE.toHexString(), "192.168.0.5")

            val approval = approvals.observePending().value.single()
            assertEquals(
                Pairing.codeOf(CERTIFICATE_HASH, NONCE, started.deviceNonce.hexToByteArray()),
                approval.matchCode,
            )
            assertEquals("Laptop", approval.clientName)
            assertEquals("192.168.0.5", approval.clientIp)
            assertNull(approval.redirectHost)
        }

    @Test
    fun `an approved computer gets one token, again when it asks again`() =
        runTest {
            val pairingId = ask()
            assertEquals(ApprovalState.PENDING, pairing.status(pairingId).state)
            assertNull(pairing.status(pairingId).token)

            approvals.approve(
                approvals
                    .observePending()
                    .value
                    .single()
                    .id,
                now,
            )

            repeat(2) { assertEquals("token", pairing.status(pairingId).token) }
            coVerify(exactly = 1) { computers.add(COMPUTER_ID, "Laptop", any()) }
        }

    @Test
    fun `a denied computer gets no token`() =
        runTest {
            val pairingId = ask()

            approvals.deny(
                approvals
                    .observePending()
                    .value
                    .single()
                    .id,
            )

            assertEquals(ApprovalState.DENIED, pairing.status(pairingId).state)
            assertNull(pairing.status(pairingId).token)
        }

    @Test
    fun `the user is not asked for a number other than the committed one, nor twice`() =
        runTest {
            val started = start()
            assertFalse(pairing.confirm(started.pairingId, OTHER_NONCE.toHexString(), null))
            assertFalse(pairing.confirm("unknown", NONCE.toHexString(), null))
            assertTrue(approvals.observePending().value.isEmpty())

            assertTrue(pairing.confirm(started.pairingId, NONCE.toHexString(), null))
            assertFalse(pairing.confirm(started.pairingId, NONCE.toHexString(), null))
            assertEquals(1, approvals.observePending().value.size)
        }

    @Test
    fun `only so many requests are open at a time, so the code cannot be guessed by trying`() =
        runTest {
            repeat(Pairing.MAX_OPEN) { start() }
            assertNull(pairing.start(COMPUTER_ID, "Laptop", COMMITMENT))

            now = OAuthPolicy.APPROVAL_WINDOW_MS
            assertNotNull(pairing.start(COMPUTER_ID, "Laptop", COMMITMENT))
        }

    @Test
    fun `a request that was not answered in time is over`() =
        runTest {
            val pairingId = ask()
            now = OAuthPolicy.APPROVAL_WINDOW_MS

            assertEquals(ApprovalState.EXPIRED, pairing.status(pairingId).state)
        }

    @Test
    fun `values that are not as they should be are refused`() =
        runTest {
            assertThrows<IllegalArgumentException> { pairing.start("../x", "Laptop", COMMITMENT) }
            assertThrows<IllegalArgumentException> { pairing.start(COMPUTER_ID, "\n", COMMITMENT) }
            assertThrows<IllegalArgumentException> { pairing.start(COMPUTER_ID, "Laptop", "ab") }
            assertThrows<IllegalArgumentException> { pairing.confirm("x", "z".repeat(64), null) }
        }

    private companion object {
        const val COMPUTER_ID = "0123456789abcdef"
        val CERTIFICATE_HASH = ByteArray(32) { 9 }
        val NONCE = ByteArray(32) { 7 }
        val OTHER_NONCE = ByteArray(32) { 8 }
        val COMMITMENT = MessageDigest.getInstance("SHA-256").digest(NONCE).toHexString()
    }
}
