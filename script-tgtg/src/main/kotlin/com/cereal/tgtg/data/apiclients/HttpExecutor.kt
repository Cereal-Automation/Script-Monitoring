package com.cereal.tgtg.data.apiclients

import com.cereal.script.repository.LogRepository
import com.cereal.tgtg.data.apiclients.exception.TgtgUnauthorizedException
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import java.io.IOException

/**
 * Executes POST requests to the TGTG API with support for a 403 -> DataDome cookie acquisition retry.
 * When a request with an auth header fails, throws [TgtgUnauthorizedException] for a 401 and [IOException] for other statuses.
 */
internal class HttpExecutor(
    private val baseUrl: String,
    private val logRepository: LogRepository,
    private val cookieManager: DataDomeCookieManager,
    private val httpClientFactory: suspend () -> HttpClient,
) {
    suspend fun <T> postWith403Retry(
        path: String,
        authHeader: String? = null,
        bodyBuilder: () -> String,
        decode: (String) -> T,
    ): T? {
        val client = httpClientFactory()
        val response =
            client.post("${baseUrl}$path") {
                authHeader?.let { headers[HttpHeaders.Authorization] = it }
                setBody(bodyBuilder())
            }
        if (response.status.value == 403) {
            logRepository.debug("Received 403 for $path. Attempting DataDome cookie fetch.")
            val cookie = cookieManager.fetch(path)
            if (cookie != null) {
                val retryClient = httpClientFactory() // picks up stored cookie via new storage
                val retryResponse =
                    retryClient.post("${baseUrl}$path") {
                        authHeader?.let { headers[HttpHeaders.Authorization] = it }
                        setBody(bodyBuilder())
                    }
                checkStatus(path, authHeader, retryResponse)
                return decode(retryResponse.bodyAsText())
            }
        }
        checkStatus(path, authHeader, response)
        return decode(response.bodyAsText())
    }

    private fun checkStatus(
        path: String,
        authHeader: String?,
        response: HttpResponse,
    ) {
        // Requests without an auth header (login, PIN, refresh) report failure through missing tokens in the body.
        if (authHeader == null || response.status.isSuccess()) return
        if (response.status == HttpStatusCode.Unauthorized) {
            throw TgtgUnauthorizedException("Too Good To Go rejected the access token for $path")
        }
        throw IOException("Too Good To Go returned HTTP ${response.status.value} for $path")
    }
}
