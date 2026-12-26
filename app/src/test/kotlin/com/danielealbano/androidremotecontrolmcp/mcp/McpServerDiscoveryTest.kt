package com.danielealbano.androidremotecontrolmcp.mcp

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.danielealbano.androidremotecontrolmcp.data.model.BindingAddress
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputers
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.OAuthApprovalCoordinatorImpl
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.OAuthServerDeps
import com.danielealbano.androidremotecontrolmcp.mcp.pairing.DiscoveryAccess
import com.danielealbano.androidremotecontrolmcp.mcp.pairing.Pairing
import com.danielealbano.androidremotecontrolmcp.testutil.RecordingServerActivity
import com.danielealbano.androidremotecontrolmcp.testutil.RecordingServerLogRepository
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyStore
import java.security.MessageDigest

/** The main listener with Auto-discovery: approved computers only, and the routes they get approved through. */
@DisplayName("McpServer with Auto-discovery")
class McpServerDiscoveryTest {
    @TempDir
    lateinit var folder: File

    private val held =
        HeldCertificate
            .Builder()
            .ecdsa256()
            .addSubjectAlternativeName(LOOPBACK)
            .build()
    private val trusting = HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build()
    private val client =
        OkHttpClient
            .Builder()
            .sslSocketFactory(trusting.sslSocketFactory(), trusting.trustManager)
            .build()
    private val ports =
        List(2) { ServerSocket(0, 1, InetAddress.getByName(LOOPBACK)) }.map { it.use(ServerSocket::getLocalPort) }
    private val main = "https://$LOOPBACK:${ports[0]}"
    private val tunnel = "http://$LOOPBACK:${ports[1]}"
    private val serverLog = RecordingServerLogRepository()
    private val approvals = OAuthApprovalCoordinatorImpl(serverLog)
    private val computers by lazy {
        val dataStore = PreferenceDataStoreFactory.create { File(folder, "computers.preferences_pb") }
        PairedComputers(dataStore, serverLog)
    }
    private var server: McpServer? = null

    @AfterEach
    fun tearDown() {
        server?.stop(0, STOP_TIMEOUT_MS)
    }

    private fun newServer(
        sharedAuthentication: Boolean,
        https: Boolean = true,
    ): McpServer {
        val password = "password".toCharArray()
        val keyStore =
            KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry(CertificateManager.KEY_ALIAS, held.keyPair.private, password, arrayOf(held.certificate))
            }
        return McpServer(
            ServerConfig(
                port = ports[0],
                bindingAddress = BindingAddress.AUTO_DISCOVERY,
                bearerToken = SHARED_TOKEN,
                bearerTokenEnabled = sharedAuthentication,
                oauthEnabled = sharedAuthentication,
                httpsEnabled = https,
            ),
            HttpsMaterial(keyStore, password),
            mockk(relaxed = true),
            mockk(relaxed = true),
            OAuthServerDeps(
                mockk(relaxed = true),
                mockk(relaxed = true),
                mockk(relaxed = true),
                approvals,
                mockk(relaxed = true),
                mockk(relaxed = true),
            ),
            serverLog,
            InFlightToolCalls(),
            RecordingServerActivity(),
            ports[1],
            { true },
            DiscoveryAccess(
                deviceId = "device",
                deviceName = "Phone",
                pairing = Pairing(keyStore.serverCertificateHash(), approvals, computers),
                computers = computers,
                addresses = { listOf("192.168.0.2", "100.64.0.1") },
            ),
        ).also { server = it }
    }

    private fun send(
        url: String,
        body: String? = null,
        token: String? = null,
    ): Pair<Int, String> {
        val request =
            Request
                .Builder()
                .url(url)
                .apply {
                    token?.let { header("Authorization", "Bearer $it") }
                    body?.let { post(it.toRequestBody("application/json".toMediaType())) }
                }.build()
        return client.newCall(request).execute().use { it.code to it.body.string() }
    }

    private fun pair(
        step: String,
        body: String,
    ): JsonObject {
        val (status, answer) = send("$main/pair/$step", body)
        assertEquals(HTTP_OK, status, answer)
        return Json.parseToJsonElement(answer).jsonObject
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun pairComputer(): String {
        val nonce = ByteArray(32) { 5 }
        val commitment = MessageDigest.getInstance("SHA-256").digest(nonce).toHexString()
        val started = pair("start", """{"computerId":"0123456789abcdef","name":"Laptop","commitment":"$commitment"}""")
        assertEquals("device", started.text("deviceId"))
        assertEquals("Phone", started.text("deviceName"))
        val pairingId = started.text("pairingId")
        pair("confirm", """{"pairingId":"$pairingId","computerNonce":"${nonce.toHexString()}"}""")
        assertEquals("pending", pair("status", """{"pairingId":"$pairingId"}""").text("state"))

        val approval = approvals.observePending().value.single()
        runBlocking { approvals.approve(approval.id, System.currentTimeMillis()) }
        return pair("status", """{"pairingId":"$pairingId"}""").text("token")
    }

    @Test
    fun `only an approved computer gets in, until it is removed`() {
        for (sharedAuthentication in listOf(true, false)) {
            newServer(sharedAuthentication).start()
            assertEquals(HTTP_OK, send("$main/health").first)
            for (token in listOf(null, "", SHARED_TOKEN)) {
                assertEquals(HTTP_UNAUTHORIZED, send("$main/mcp", token = token).first, "$token")
                assertEquals(HTTP_UNAUTHORIZED, send("$main/device", token = token).first, "$token")
            }
            assertEquals(HTTP_UNAUTHORIZED, send("$main/register", "{}").first)

            val token = pairComputer()
            assertEquals(HTTP_METHOD_NOT_ALLOWED, send("$main/mcp", token = token).first)
            assertEquals(
                HTTP_OK to """{"id":"device","name":"Phone","addresses":["192.168.0.2","100.64.0.1"]}""",
                send("$main/device", token = token),
            )

            runBlocking { computers.remove("0123456789abcdef") }
            assertEquals(HTTP_UNAUTHORIZED, send("$main/mcp", token = token).first)
            server?.stop(0, STOP_TIMEOUT_MS)
        }
    }

    @Test
    fun `a tunnel keeps the shared token and cannot be used to ask for approval`() {
        newServer(sharedAuthentication = true).start()
        val token = pairComputer()

        assertEquals(HTTP_METHOD_NOT_ALLOWED, send("$tunnel/mcp", token = SHARED_TOKEN).first)
        assertEquals(HTTP_UNAUTHORIZED, send("$tunnel/mcp", token = token).first)
        assertEquals(HTTP_UNAUTHORIZED, send("$tunnel/pair/start", "{}").first)
        assertEquals(HTTP_NOT_FOUND, send("$tunnel/pair/start", "{}", SHARED_TOKEN).first)
    }

    @Test
    fun `requests for approval that are not as they should be are refused`() {
        newServer(sharedAuthentication = true).start()

        for (body in listOf("", "[]", "{", "{}", """{"computerId":"x","name":"x","commitment":"x"}""")) {
            assertEquals(HTTP_BAD_REQUEST, send("$main/pair/start", body).first, body)
        }
        assertEquals(HTTP_TOO_LARGE, send("$main/pair/start", "x".repeat(5000)).first)
        val unknown = """{"pairingId":"x","computerNonce":"${"0".repeat(64)}"}"""
        assertEquals(HTTP_CONFLICT, send("$main/pair/confirm", unknown).first)
        assertEquals("expired", pair("status", """{"pairingId":"x"}""").text("state"))
    }

    @Test
    fun `it does not start without HTTPS`() {
        val server = newServer(sharedAuthentication = true, https = false)
        assertThrows<IllegalStateException> { server.start() }
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val SHARED_TOKEN = "shared"
        const val STOP_TIMEOUT_MS = 1000L
        const val HTTP_OK = 200
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_NOT_FOUND = 404
        const val HTTP_METHOD_NOT_ALLOWED = 405
        const val HTTP_CONFLICT = 409
        const val HTTP_TOO_LARGE = 413
    }
}
