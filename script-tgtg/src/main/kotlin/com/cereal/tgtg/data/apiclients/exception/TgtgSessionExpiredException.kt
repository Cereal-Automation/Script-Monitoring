package com.cereal.tgtg.data.apiclients.exception

import com.cereal.script.exception.InvalidChainContextException

/**
 * Exception thrown when the TGTG session can't be refreshed anymore. Restarts the command chain so the user can log in again.
 */
class TgtgSessionExpiredException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause),
    InvalidChainContextException
