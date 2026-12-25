package com.cereal.tgtg.data

import com.cereal.script.exception.InvalidChainContextException
import com.cereal.sdk.component.preference.PreferenceComponent
import com.cereal.tgtg.data.apiclients.DataDomeCookieManager
import com.cereal.tgtg.data.apiclients.TgtgApiClient
import com.cereal.tgtg.data.apiclients.exception.TgtgSessionExpiredException
import com.cereal.tgtg.data.apiclients.exception.TgtgUnauthorizedException
import com.cereal.tgtg.data.apiclients.models.ListItemsRequest
import com.sun.net.httpserver.HttpServer
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class TgtgApiClientErrorResponseTest {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val requests = CopyOnWriteArrayList<String>()
    private var storedConfig = """{"session":{"accessToken":"old","refreshToken":"refresh"}}"""

    // Path and access token of a request -> status and body of the response.
    private var respond: (path: String, token: String?) -> Pair<Int, String> = { _, _ -> UNAUTHORIZED }

    private lateinit var client: TgtgApiClient

    @BeforeEach
    fun setUp() {
        server.createContext("/api/") { exchange ->
            exchange.requestBody.readBytes()
            val path = exchange.requestURI.path.removePrefix("/api/")
            val token = exchange.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer ")
            requests += listOfNotNull(path, token).joinToString(" ")
            val (status, body) = respond(path, token)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, body.toByteArray().size.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        server.start()

        val preferences = mockk<PreferenceComponent>(relaxed = true)
        coEvery { preferences.getString("tgtg_config") } answers { storedConfig }
        coEvery { preferences.setString("tgtg_config", any()) } answers { storedConfig = secondArg() }
        client =
            TgtgApiClient(
                logRepository = mockk(relaxed = true),
                preferenceComponent = preferences,
                playStoreApiClient = mockk(relaxed = true),
                baseUrl = "http://${server.address.hostString}:${server.address.port}/api/",
            )
    }

    @AfterEach
    fun tearDown() = server.stop(0)

    @Test
    fun `refreshes an expired access token once and retries`() =
        runBlocking {
            respond = { path, token ->
                when {
                    path == REFRESH -> 200 to """{"access_token":"new"}"""
                    token == "new" -> 200 to """{"items":[{"item":{"item_id":"1"}}]}"""
                    else -> UNAUTHORIZED
                }
            }

            val response = client.listItems(listItemsRequest)

            assertEquals(listOf("1"), response?.items?.map { it.item.itemId })
            assertEquals(listOf("$ITEMS old", REFRESH, "$ITEMS new"), requests.toList())
        }

    @Test
    fun `restarts the chain when the refresh fails`() {
        val exception = assertThrows<TgtgSessionExpiredException> { runBlocking { client.listItems(listItemsRequest) } }

        assertIs<InvalidChainContextException>(exception)
        assertEquals(listOf("$ITEMS old", REFRESH), requests.toList())
    }

    @Test
    fun `fails instead of returning no items when the refreshed token is rejected too`() {
        respond = { path, _ -> if (path == REFRESH) 200 to """{"access_token":"new"}""" else UNAUTHORIZED }

        assertThrows<TgtgUnauthorizedException> { runBlocking { client.listItems(listItemsRequest) } }

        assertEquals(listOf("$ITEMS old", REFRESH, "$ITEMS new"), requests.toList())
    }

    @Test
    fun `fails without refreshing on other error statuses`() {
        listOf(429, 503).forEach { status ->
            requests.clear()
            respond = { _, _ -> status to "{}" }

            val exception = assertThrows<IOException> { runBlocking { client.listItems(listItemsRequest) } }

            assertContains(exception.message.orEmpty(), "HTTP $status")
            assertEquals(listOf("$ITEMS old"), requests.toList())
        }
    }

    @Test
    fun `fails when a 403 persists after fetching a DataDome cookie`() {
        mockkConstructor(DataDomeCookieManager::class)
        try {
            coEvery { anyConstructed<DataDomeCookieManager>().fetch(any()) } returns "datadome=new"
            coEvery { anyConstructed<DataDomeCookieManager>().createCookieStorage(any()) } returns AcceptAllCookiesStorage()
            respond = { _, _ -> 403 to "{}" }

            val exception = assertThrows<IOException> { runBlocking { client.listItems(listItemsRequest) } }

            assertContains(exception.message.orEmpty(), "HTTP 403")
            assertEquals(listOf("$ITEMS old", "$ITEMS old"), requests.toList())
        } finally {
            unmockkConstructor(DataDomeCookieManager::class)
        }
    }

    @Test
    fun `wrong pin returns no tokens and does not refresh`() =
        runBlocking {
            val response = client.authByRequestPin("polling-id", "0000", "user@example.com")

            assertNull(response?.accessToken)
            assertEquals(listOf("auth/v5/authByRequestPin"), requests.toList())
        }

    @Test
    fun `login returns false when the refresh token is rejected`() =
        runBlocking {
            assertFalse(client.login())
            assertEquals(listOf(REFRESH), requests.toList())
        }

    private companion object {
        const val ITEMS = "item/v8/"
        const val REFRESH = "token/v1/refresh"
        val UNAUTHORIZED = 401 to """{"errors":[{"code":"UNAUTHORIZED"}]}"""
        val listItemsRequest =
            ListItemsRequest(favoritesOnly = true, origin = ListItemsRequest.Origin(latitude = 0.0, longitude = 0.0), radius = 1)
    }
}
