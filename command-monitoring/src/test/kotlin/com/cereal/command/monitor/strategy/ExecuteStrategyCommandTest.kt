package com.cereal.command.monitor.strategy

import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.repository.NotificationRepository
import com.cereal.script.repository.LogRepository
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

class ExecuteStrategyCommandTest {
    private lateinit var notificationRepository: NotificationRepository
    private lateinit var logRepository: LogRepository
    private lateinit var strategy: MonitorStrategy
    private lateinit var executeStrategyCommand: ExecuteStrategyCommand

    @BeforeEach
    fun setup() {
        notificationRepository = mockk()
        logRepository = mockk(relaxed = true)
        strategy = mockk()
    }

    @Test
    fun `execute should send notification when shouldNotify returns true`() =
        runBlocking {
            val item = Item("1", "url", "TestItem", properties = emptyList())
            val message = "Notify Message"

            coEvery { strategy.shouldNotify(item, any()) } returns MonitorStrategy.NotifyResult.Notify(message)
            coJustRun { notificationRepository.notify(message, item) }

            executeStrategyCommand =
                ExecuteStrategyCommand(notificationRepository, logRepository, strategy, item, null)
            executeStrategyCommand.execute()

            coVerify { notificationRepository.notify(message, item) }
        }

    @Test
    fun `execute should log error when notification creation fails`() =
        runBlocking {
            val item = Item("1", "url", "TestItem", properties = emptyList())
            val message = "Notify Message"
            val exceptionMessage = "Notification Exception"

            coEvery { strategy.shouldNotify(item, any()) } returns MonitorStrategy.NotifyResult.Notify(message)
            coEvery { notificationRepository.notify(any(), any()) } throws RuntimeException(exceptionMessage)

            executeStrategyCommand =
                ExecuteStrategyCommand(notificationRepository, logRepository, strategy, item, null)
            executeStrategyCommand.execute()

            coVerify {
                logRepository.error(
                    "Could not send a notification for 'TestItem': Notification Exception",
                    any<RuntimeException>(),
                )
            }
        }

    @Test
    fun `execute should not send notification when shouldNotify returns false`() =
        runBlocking {
            val item = Item("TestItem", "url", "item", properties = emptyList())

            every { strategy.name } returns "Test strategy"
            coEvery { strategy.shouldNotify(item, any()) } returns MonitorStrategy.NotifyResult.Skip("no reason")
            coJustRun { logRepository.debug(any()) }

            executeStrategyCommand =
                ExecuteStrategyCommand(notificationRepository, logRepository, strategy, item, null)
            executeStrategyCommand.execute()

            coVerify(exactly = 0) { notificationRepository.notify(any(), any()) }
            coVerify {
                logRepository.debug(
                    match {
                        it.startsWith("No notification for 'item'") &&
                            it.contains("Test strategy") &&
                            it.contains("no reason")
                    },
                )
            }
        }

    @Test
    fun `cancellation is not swallowed`() {
        val item = Item("1", "url", "TestItem", properties = emptyList())
        val strategy = mockk<MonitorStrategy>()
        coEvery { strategy.shouldNotify(any(), any()) } throws CancellationException("stopped")
        val command = ExecuteStrategyCommand(mockk(), mockk(), strategy, item, null)

        assertFailsWith<CancellationException> { runBlocking { command.execute() } }
    }
}
