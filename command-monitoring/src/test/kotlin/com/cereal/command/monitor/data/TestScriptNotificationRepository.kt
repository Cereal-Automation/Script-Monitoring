package com.cereal.command.monitor.data

import com.cereal.command.monitor.models.Currency
import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.models.ItemProperty
import com.cereal.sdk.component.notification.Notification
import com.cereal.sdk.component.notification.NotificationComponent
import com.cereal.sdk.component.notification.discord.model.DiscordEmbed
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlin.time.ExperimentalTime::class)
class TestScriptNotificationRepository {
    private val mockNotificationComponent = mockk<NotificationComponent>(relaxed = true)
    private val repository =
        ScriptNotificationRepository(
            notificationComponent = mockNotificationComponent,
            discordUsername = "TestBot",
            discordAvatarUrl = "https://example.com/avatar.png",
            discordColor = "123456",
        )

    @Test
    fun `notify should call sendNotification with a notification`() =
        runBlocking {
            // Given
            val message = "Test notification"
            val item = createTestItem()

            // When
            repository.notify(message, item)

            // Then
            coVerify { mockNotificationComponent.sendNotification(any()) }
        }

    @Test
    fun `an oversized item still produces an embed within the limits of Discord`() =
        runBlocking {
            val item =
                createTestItem().copy(
                    url = "not a url",
                    imageUrl = "",
                    name = "😀".repeat(200),
                    description = "d".repeat(10_000),
                    properties =
                        listOf(ItemProperty.Custom("empty", " ")) +
                            List(40) { ItemProperty.Custom("category", "c".repeat(if (it == 0) 2_000 else 20)) },
                )

            val embed = notifyAndCaptureEmbed("Variant M is in stock", item)
            val fields = embed.fields.orEmpty()

            assertTrue(embed.title!!.length <= 256)
            assertTrue(embed.title!!.endsWith("😀…"))
            assertTrue(embed.description!!.length <= 4096)
            assertEquals(25, fields.size)
            assertTrue(fields.all { it.value.isNotBlank() && it.value.length <= 1024 })
            val total =
                embed.title!!.length + embed.description!!.length + embed.footer!!.text!!.length +
                    fields.sumOf { it.name.length + it.value.length }
            assertTrue(total <= 6000, "Embed is $total characters")
            assertNull(embed.url)
            assertNull(embed.thumbnail?.url)
        }

    @Test
    fun `the embed title names the item exactly once`() =
        runBlocking {
            val item = createTestItem()

            assertEquals("Test Item: Variant M is in stock", notifyAndCaptureEmbed("Variant M is in stock", item).title)
            assertEquals("Test Item is in stock!", notifyAndCaptureEmbed("Test Item is in stock!", item).title)
        }

    @Test
    fun `stock without amount or level is shown as yes or no`() =
        runBlocking {
            val item = createTestItem().copy(properties = listOf(ItemProperty.Stock(true, null, null)))

            assertEquals("yes", notifyAndCaptureEmbed("Test Item", item).fields?.single()?.value)
        }

    private suspend fun notifyAndCaptureEmbed(
        message: String,
        item: Item,
    ): DiscordEmbed {
        val notification = slot<Notification>()
        coEvery { mockNotificationComponent.sendNotification(capture(notification)) } returns Unit
        repository.notify(message, item)
        return notification.captured.discordMessage!!
            .embeds!!
            .single()
    }

    private fun createTestItem(): Item =
        Item(
            id = "test-id",
            url = "https://example.com/item",
            name = "Test Item",
            description = "Test Description",
            imageUrl = "https://example.com/image.jpg",
            variants = emptyList(),
            properties =
                listOf(
                    ItemProperty.Price(BigDecimal("99.99"), Currency.USD),
                    ItemProperty.Stock(true, 5, null),
                ),
        )
}
