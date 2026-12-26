package com.danielealbano.androidremotecontrolmcp.mcp.pairing

import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputers
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.ApprovalRequest
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.ApprovalState
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.OAuthApprovalCoordinator
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.OAuthPolicy
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.loggable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Lets a computer ask the user of this device for access, with a 6-digit code to compare on both screens.
 *
 * The code comes from this device's certificate and a random number of each side. The computer first sends only the
 * hash of its number ([start]) and shows it after it has this device's ([confirm]), so nothing between the two can
 * choose a number that makes both screens show the same code: a guess is right once in a million. A guess can still be
 * repeated, so only [MAX_OPEN] requests fit in the time one is open, and [MAX_OPEN_PER_ADDRESS] of one address, so that
 * a single device on the network cannot keep the others from asking.
 *
 * @param certificateHash SHA-256 of the certificate this device serves.
 */
class Pairing(
    private val certificateHash: ByteArray,
    private val approvals: OAuthApprovalCoordinator,
    private val computers: PairedComputers,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** A request of a computer: [approvalId] is set once the user was asked, [token] once they approved. */
    private class Request(
        val computerId: String,
        val computerName: String,
        val clientIp: String?,
        val commitment: ByteArray,
        val deviceNonce: ByteArray,
        var expiresAtMs: Long,
        var approvalId: String? = null,
        var token: String? = null,
    )

    class Started(
        val pairingId: String,
        val deviceNonce: String,
    )

    /** [state] of a request, with the computer's token when it is approved. */
    class Status(
        val state: ApprovalState,
        val token: String? = null,
    )

    private val mutex = Mutex()
    private val requests = HashMap<String, Request>()

    /**
     * Opens a request of a computer, which sent [commitment], the hash of its random number. Null when too many are
     * open, in all or of [clientIp]. Throws [IllegalArgumentException] for values that are not as they should be.
     */
    suspend fun start(
        computerId: String,
        computerName: String,
        commitment: String,
        clientIp: String?,
    ): Started? {
        require(COMPUTER_ID.matches(computerId)) { "computerId must be 16 to 64 hexadecimal digits" }
        val shownName = loggable(computerName).trim()
        require(shownName.isNotEmpty()) { "name must not be empty" }
        val commitmentBytes = nonceFromHex(commitment)
        return mutex.withLock {
            val now = nowMs()
            requests.values.removeIf { now >= it.expiresAtMs }
            val openOfAddress = requests.values.count { it.clientIp == clientIp }
            if (requests.size >= MAX_OPEN || openOfAddress >= MAX_OPEN_PER_ADDRESS) return null
            val deviceNonce = randomBytes()
            val pairingId = randomBytes().toHexString()
            requests[pairingId] =
                Request(
                    computerId = computerId,
                    computerName = shownName,
                    clientIp = clientIp,
                    commitment = commitmentBytes,
                    deviceNonce = deviceNonce,
                    expiresAtMs = now + OAuthPolicy.APPROVAL_WINDOW_MS,
                )
            Started(pairingId, deviceNonce.toHexString())
        }
    }

    /**
     * Asks the user, now that the computer sent its random number. Once per request. False for a request that is not
     * open or was asked already, and for a number other than the one the computer committed to.
     */
    suspend fun confirm(
        pairingId: String,
        computerNonce: String,
    ): Boolean {
        val nonce = nonceFromHex(computerNonce)
        return mutex.withLock {
            val request = requests[pairingId]?.takeIf { it.approvalId == null && nowMs() < it.expiresAtMs }
            if (request == null || !MessageDigest.isEqual(sha256(nonce), request.commitment)) return false
            val approval =
                approvals.createPending(
                    ApprovalRequest(
                        clientName = request.computerName,
                        redirectHost = null,
                        iconUrl = null,
                        clientIp = request.clientIp,
                        clientGeo = null,
                        matchCode = codeOf(certificateHash, nonce, request.deviceNonce),
                    ),
                    nowMs(),
                )
            request.approvalId = approval.id
            request.expiresAtMs = approval.expiresAtMs
            true
        }
    }

    /** What the user decided. The token stays available until the request expires, in case an answer gets lost. */
    suspend fun status(pairingId: String): Status =
        mutex.withLock {
            val now = nowMs()
            val request = requests[pairingId]?.takeIf { now < it.expiresAtMs }
            val approvalId = request?.approvalId ?: return Status(ApprovalState.EXPIRED)
            val state = if (request.token != null) ApprovalState.APPROVED else approvals.stateOf(approvalId, now)
            if (state == ApprovalState.APPROVED && request.token == null) {
                request.token = computers.add(request.computerId, request.computerName, now)
            }
            Status(state, request.token)
        }

    /** Takes back what computers asked an earlier run of the server: nothing would come of approving it now. */
    suspend fun denyLeftover() {
        val fromComputers = approvals.observePending().value.filter { it.redirectHost == null } // a browser has one
        fromComputers.forEach { approvals.deny(it.id) }
    }

    private fun randomBytes(): ByteArray = ByteArray(NONCE_BYTES).also(secureRandom::nextBytes)

    companion object {
        /** How many requests can be open at a time: each is one guess at a code. */
        internal const val MAX_OPEN = 10
        internal const val MAX_OPEN_PER_ADDRESS = 3
        private const val NONCE_BYTES = 32
        private const val CODE_BYTES = 8
        private const val CODE_MODULO = 1_000_000L
        private val COMPUTER_ID = Regex("^[0-9a-f]{16,64}$")
        private val secureRandom = SecureRandom()

        /**
         * The code both screens show: the first 8 bytes of SHA-256(certificate hash, computer's number, device's
         * number) as an unsigned number, modulo a million, with leading zeros. The plugin computes the same.
         */
        internal fun codeOf(
            certificateHash: ByteArray,
            computerNonce: ByteArray,
            deviceNonce: ByteArray,
        ): String {
            val digest = sha256(certificateHash + computerNonce + deviceNonce).copyOf(CODE_BYTES).toHexString()
            return "%06d".format(java.util.Locale.ROOT, (digest.toULong(HEX) % CODE_MODULO.toULong()).toLong())
        }

        private const val HEX = 16

        private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

        private fun nonceFromHex(text: String): ByteArray {
            require(text.length == NONCE_BYTES * 2) { "a random number and its hash have 64 hexadecimal digits" }
            return text.hexToByteArray()
        }
    }
}
