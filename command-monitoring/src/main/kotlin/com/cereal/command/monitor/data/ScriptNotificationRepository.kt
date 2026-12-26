package com.cereal.command.monitor.data

import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.models.ItemProperty
import com.cereal.command.monitor.repository.NotificationRepository
import com.cereal.sdk.component.notification.NotificationComponent
import com.cereal.sdk.component.notification.notification
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Repository responsible for handling the notification creation and dispatch process.
 * It utilizes the provided notification component and configures the message format
 * for integration with services like Discord.
 *
 * @param notificationComponent A component responsible for dispatching notifications.
 * @param discordUsername The username displayed in the Discord message.
 * @param discordAvatarUrl The optional avatar URL for the Discord user.
 * @param discordColor The color of the message embed in Discord, expressed as a stringified integer. Defaults to white.
 */
@OptIn(ExperimentalTime::class)
class ScriptNotificationRepository(
    private val notificationComponent: NotificationComponent,
    private val discordUsername: String,
    private val discordAvatarUrl: String? = null,
    private val discordColor: String = "16777215",
    private val discordWebhookUrl: String? = null,
) : NotificationRepository {
    override suspend fun notify(
        message: String,
        item: Item,
    ) {
        val currentTime: Instant = Clock.System.now()

        // The client rejects the whole notification, on every channel, when an embed exceeds Discord's limits.
        val embedTitle =
            (if (item.name in message) message else "${item.name}: $message").truncate(MAX_TITLE_LENGTH)
        var remaining = MAX_EMBED_LENGTH - embedTitle.length - FOOTER_TEXT.length
        val embedFields =
            item.properties
                .map { it.getDiscordFieldName() to it.getDiscordFieldValue().truncate(MAX_FIELD_VALUE_LENGTH) }
                .filter { (name, value) -> name.isNotBlank() && value.isNotBlank() }
                .take(MAX_FIELDS)
                .takeWhile { (name, value) ->
                    remaining -= name.length + value.length
                    remaining >= 0
                }
        val embedDescription = item.description?.truncate(remaining.coerceIn(0, MAX_DESCRIPTION_LENGTH))

        val notification =
            notification(message) {
                title = item.name
                discordMessage {
                    username = discordUsername
                    avatarUrl = discordAvatarUrl
                    webhookUrl = discordWebhookUrl
                    embed {
                        title = embedTitle
                        description = embedDescription
                        url = item.url?.takeIf { it.isHttpUrl() }
                        thumbnail {
                            url = item.imageUrl?.takeIf { it.isHttpUrl() }
                        }
                        color = discordColor
                        footer {
                            text = FOOTER_TEXT
                            iconUrl = "https://cereal-automation.com/assets/logo.png"
                        }
                        timestamp =
                            currentTime.toString() // This gives YYYY-MM-DDTHH:MM:SS.MSSZ which is required by Discord.
                        embedFields.forEach { (fieldName, fieldValue) ->
                            field {
                                name = fieldName
                                value = fieldValue
                            }
                        }
                    }
                }
            }
        notificationComponent.sendNotification(notification)
    }

    private fun ItemProperty.getDiscordFieldName(): String {
        val capitalizedCommonName = commonName.replaceFirstChar { it.uppercaseChar() }
        return listOfNotNull(getDiscordFieldNameIcon(), capitalizedCommonName)
            .joinToString(" ")
            .truncate(MAX_FIELD_NAME_LENGTH)
    }

    private fun ItemProperty.getDiscordFieldNameIcon(): String? =
        when (this) {
            is ItemProperty.Price -> ":moneybag:"
            is ItemProperty.Custom -> null
            is ItemProperty.PublishDate -> ":alarm_clock:"
            is ItemProperty.Stock -> null
        }

    private fun ItemProperty.getDiscordFieldValue(): String =
        when (this) {
            is ItemProperty.Stock -> this.stockValue() ?: this.toString()
            else -> this.toString()
        }

    private fun String.isHttpUrl(): Boolean = startsWith("http://") || startsWith("https://")

    /** Shortens to at most [maxLength] characters, ending in an ellipsis and never splitting an emoji. */
    private fun String.truncate(maxLength: Int): String =
        when {
            length <= maxLength -> this
            maxLength <= 0 -> ""
            else -> take(maxLength - 1).trimEnd { it.isHighSurrogate() } + "…"
        }

    private companion object {
        const val FOOTER_TEXT = "Provided by Cereal"

        // https://discord.com/developers/docs/resources/message#embed-object-embed-limits
        const val MAX_TITLE_LENGTH = 256
        const val MAX_DESCRIPTION_LENGTH = 4096
        const val MAX_FIELDS = 25
        const val MAX_FIELD_NAME_LENGTH = 256
        const val MAX_FIELD_VALUE_LENGTH = 1024
        const val MAX_EMBED_LENGTH = 6000
    }
}
