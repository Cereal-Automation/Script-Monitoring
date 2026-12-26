package com.cereal.tgtg.data.apiclients

import com.cereal.scraping.httpclient.defaultHttpClient
import com.cereal.scraping.json.defaultJson
import com.cereal.script.repository.LogRepository
import com.cereal.sdk.component.preference.PreferenceComponent
import com.cereal.sdk.models.proxy.Proxy
import com.cereal.tgtg.data.TgtgConfig
import com.cereal.tgtg.data.TgtgSession
import com.cereal.tgtg.data.apiclients.exception.TgtgSessionExpiredException
import com.cereal.tgtg.data.apiclients.exception.TgtgUnauthorizedException
import com.cereal.tgtg.data.apiclients.models.AuthByEmailRequest
import com.cereal.tgtg.data.apiclients.models.AuthByEmailResponse
import com.cereal.tgtg.data.apiclients.models.AuthByRequestPinRequest
import com.cereal.tgtg.data.apiclients.models.AuthPollRequest
import com.cereal.tgtg.data.apiclients.models.AuthPollResponse
import com.cereal.tgtg.data.apiclients.models.ListItemsRequest
import com.cereal.tgtg.data.apiclients.models.ListItemsResponse
import com.cereal.tgtg.data.apiclients.models.RefreshTokenRequest
import com.cereal.tgtg.data.apiclients.models.RefreshTokenResponse
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class TgtgApiClient(
    private val logRepository: LogRepository,
    private val preferenceComponent: PreferenceComponent,
    private val playStoreApiClient: PlayStoreApiClient,
    private val httpProxy: Proxy? = null,
    private val timeout: Duration = 30.seconds,
    private val baseUrl: String = "https://api.toogoodtogo.com/api/",
) {
    private val json = defaultJson()

    private val configStore by lazy { TgtgConfigStore(preferenceComponent, json, logRepository) }
    private val dataDomeManager by lazy {
        DataDomeCookieManager(
            baseUrl,
            timeout,
            httpProxy,
            logRepository,
            playStoreApiClient,
            configStore,
            json,
        )
    }
    private val httpExecutor by lazy { HttpExecutor(baseUrl, logRepository, dataDomeManager) { createHttpClient() } }

    private suspend fun getConfig(): TgtgConfig = configStore.get()

    private suspend fun updateConfig(transform: (TgtgConfig) -> TgtgConfig) = configStore.update(transform)

    private suspend fun createHttpClient(): HttpClient {
        val appVersion = playStoreApiClient.getAppVersion()
        val config = getConfig()
        val headers =
            mutableMapOf(
                HttpHeaders.ContentType to ContentType.Application.Json.toString(),
                HttpHeaders.Accept to "application/json",
                HttpHeaders.AcceptLanguage to "en-US",
                HttpHeaders.AcceptEncoding to "gzip",
                HttpHeaders.UserAgent to TgtgConstants.USER_AGENT_TEMPLATE.format(appVersion),
                "x-correlation-id" to config.correlationId,
            )
        val cookieStorage: CookiesStorage = dataDomeManager.createCookieStorage(config)
        return defaultHttpClient(
            timeout = timeout,
            httpProxy = httpProxy,
            defaultHeaders = headers,
            cookieStorage = cookieStorage,
            enableRetryPlugin = false,
            logLevel = LogLevel.BODY,
            logRepository = logRepository,
        )
    }

    suspend fun authByEmail(email: String): AuthByEmailResponse {
        val updatedConfig = updateConfig { it.copy(correlationId = UUID.randomUUID().toString()) }
        val request = AuthByEmailRequest(deviceType = updatedConfig.deviceType, email = email)
        return httpExecutor.postWith403Retry(
            path = "auth/v5/authByEmail",
            bodyBuilder = { json.encodeToString(AuthByEmailRequest.serializer(), request) },
            decode = { body -> json.decodeFromString(AuthByEmailResponse.serializer(), body) },
        ) ?: error("AuthByEmail returned null")
    }

    suspend fun authPoll(
        pollingId: String,
        email: String,
    ): AuthPollResponse? {
        val currentConfig = getConfig()
        val request =
            AuthPollRequest(deviceType = currentConfig.deviceType, email = email, requestPollingId = pollingId)
        val result =
            httpExecutor.postWith403Retry(
                path = "auth/v5/authByRequestPollingId",
                bodyBuilder = { json.encodeToString(AuthPollRequest.serializer(), request) },
                decode = { body -> json.decodeFromString(AuthPollResponse.serializer(), body) },
            )
        // Create session if tokens present
        result?.accessToken?.let { at -> result.refreshToken?.let { rt -> createSession(at, rt) } }
        return result
    }

    suspend fun authByRequestPin(
        pollingId: String,
        pin: String,
        email: String,
    ): AuthPollResponse? {
        val currentConfig = getConfig()
        val request =
            AuthByRequestPinRequest(
                deviceType = currentConfig.deviceType,
                email = email,
                requestPin = pin,
                requestPollingId = pollingId,
            )
        val result =
            httpExecutor.postWith403Retry(
                path = "auth/v5/authByRequestPin",
                bodyBuilder = { json.encodeToString(AuthByRequestPinRequest.serializer(), request) },
                decode = { body -> json.decodeFromString(AuthPollResponse.serializer(), body) },
            )
        // Create session if tokens present
        result?.accessToken?.let { at -> result.refreshToken?.let { rt -> createSession(at, rt) } }
        return result
    }

    suspend fun login(): Boolean {
        updateConfig { it.copy(correlationId = UUID.randomUUID().toString()) }
        val session = getConfig().session
        return if (session?.refreshToken != null) {
            refreshToken()
        } else {
            logRepository.debug("No refresh token available.")
            false
        }
    }

    suspend fun listItems(request: ListItemsRequest): ListItemsResponse? {
        val session = getConfig().session
        if (session?.refreshToken == null) {
            logRepository.warn("You are not logged in to Too Good To Go. Restart the script to log in again.")
            return null
        }
        return try {
            postListItems(request)
        } catch (e: TgtgUnauthorizedException) {
            logRepository.info("TGTG access token expired. Refreshing it...")
            if (!refreshToken()) {
                throw TgtgSessionExpiredException("Your Too Good To Go session has expired. Please log in again.", e)
            }
            // TGTG sometimes rejects a new token for a short while. A second 401 is thrown so the command is retried later.
            postListItems(request)
        }
    }

    private suspend fun postListItems(request: ListItemsRequest): ListItemsResponse? =
        httpExecutor.postWith403Retry(
            path = "item/v8/",
            authHeader = "Bearer ${getConfig().session?.accessToken}",
            bodyBuilder = { json.encodeToString(ListItemsRequest.serializer(), request) },
            decode = { body -> json.decodeFromString(ListItemsResponse.serializer(), body) },
        )

    private suspend fun refreshToken(): Boolean {
        val refreshToken = getConfig().session?.refreshToken ?: return false
        val request = RefreshTokenRequest(refreshToken = refreshToken)
        val tokenResponse =
            httpExecutor.postWith403Retry(
                path = "token/v1/refresh",
                bodyBuilder = { json.encodeToString(RefreshTokenRequest.serializer(), request) },
                decode = { body -> json.decodeFromString(RefreshTokenResponse.serializer(), body) },
            )
        tokenResponse?.accessToken?.let { accessToken ->
            updateSession(accessToken)
            return true
        }
        return false
    }

    private suspend fun createSession(
        accessToken: String,
        refreshToken: String,
    ) {
        updateConfig { current ->
            current.copy(
                session =
                    TgtgSession(
                        accessToken = accessToken,
                        refreshToken = refreshToken,
                    ),
            )
        }
    }

    private suspend fun updateSession(accessToken: String) {
        updateConfig { current ->
            val session = current.session ?: return@updateConfig current
            current.copy(session = session.copy(accessToken = accessToken))
        }
    }
}
