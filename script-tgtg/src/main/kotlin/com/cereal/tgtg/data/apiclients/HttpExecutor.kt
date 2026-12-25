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

/**
 * Executes POST requests to the TGTG API with support for a 403 -> DataDome cookie acquisition retry.
 * Throws [TgtgUnauthorizedException] when a request with an auth header is answered with a 401.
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
                checkAuthorized(path, authHeader, retryResponse)
                return decode(retryResponse.bodyAsText())
            }
        }
        checkAuthorized(path, authHeader, response)
        return decode(response.bodyAsText())
    }

    private fun checkAuthorized(
        path: String,
        authHeader: String?,
        response: HttpResponse,
    ) {
        if (authHeader != null && response.status == HttpStatusCode.Unauthorized) {
            throw TgtgUnauthorizedException("Too Good To Go rejected the access token for $path")
        }
    }
}
