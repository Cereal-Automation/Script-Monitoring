package com.cereal.tgtg.data.apiclients.exception

/**
 * Exception thrown when TGTG rejects the access token of an authenticated request (HTTP 401).
 */
class TgtgUnauthorizedException(
    message: String,
) : Exception(message)
