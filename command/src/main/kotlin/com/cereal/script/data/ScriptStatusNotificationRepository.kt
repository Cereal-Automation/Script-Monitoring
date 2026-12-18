package com.cereal.script.data

import com.cereal.script.repository.StatusNotificationRepository
import com.cereal.sdk.component.notification.NotificationComponent
import com.cereal.sdk.component.notification.notification

/** Sends task status through the client's notification channels, like any other script notification. */
class ScriptStatusNotificationRepository(
    private val notificationComponent: NotificationComponent,
) : StatusNotificationRepository {
    override suspend fun notifyStatus(
        title: String,
        message: String,
    ) {
        notificationComponent.sendNotification(
            notification(message) {
                this.title = title
            },
        )
    }
}
