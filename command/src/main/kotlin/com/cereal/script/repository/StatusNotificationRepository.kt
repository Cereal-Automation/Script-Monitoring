package com.cereal.script.repository

/**
 * Tells the user how the task itself is doing (it keeps failing, it works again, it stopped), apart from what the
 * script reports through its own notifications.
 */
interface StatusNotificationRepository {
    suspend fun notifyStatus(
        title: String,
        message: String,
    )
}
