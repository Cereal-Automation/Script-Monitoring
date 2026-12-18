package com.cereal.script

import com.cereal.script.commands.ChainContext
import com.cereal.script.commands.Command
import com.cereal.script.commands.RunDecision
import com.cereal.script.interactor.UnrecoverableException
import com.cereal.sdk.ExecutionResult
import com.cereal.sdk.component.ComponentProvider
import com.cereal.sdk.component.notification.Notification
import com.cereal.sdk.component.notification.NotificationComponent
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CommandExecutionScriptStopNotificationTest {
    private val sent = mutableListOf<Notification>()
    private val provider =
        mockk<ComponentProvider>(relaxed = true) {
            every { notification() } returns
                object : NotificationComponent {
                    override suspend fun sendNotification(notification: Notification) {
                        sent += notification
                    }
                }
        }

    @Test
    fun `a task that stops on an error tells the user why`() =
        runTest {
            val result = run(FailingCommand(UnrecoverableException("No product link configured.")))

            assertTrue(result is ExecutionResult.Error)
            assertEquals(listOf("Task stopped"), sent.map { it.title })
            assertTrue(sent.single().message.contains("No product link configured."))
        }

    @Test
    fun `a task that finishes sends no status notification`() =
        runTest {
            val result = run(FailingCommand(null))

            assertTrue(result is ExecutionResult.Success)
            assertEquals(emptyList<Notification>(), sent)
        }

    private suspend fun run(command: Command): ExecutionResult {
        val script = CommandExecutionScript(scriptId = "com.cereal-automation.test", scriptPublicKey = null)
        script.onStart(provider)
        return script.execute(provider, {}, listOf(command), ChainContext())
    }

    private class FailingCommand(
        private val failure: Exception?,
    ) : Command {
        override suspend fun shouldRun(context: ChainContext): RunDecision = RunDecision.RunOnce()

        override suspend fun execute(context: ChainContext) {
            failure?.let { throw it }
        }

        override fun getDescription(): String = "Reading the product"
    }
}
