package com.cereal.script.interactor

import com.cereal.script.commands.ChainContext
import com.cereal.script.commands.Command
import com.cereal.script.commands.RunDecision
import com.cereal.script.repository.LogRepository
import com.cereal.script.repository.StatusNotificationRepository
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class RepeatingCommandFailureTest {
    private val notifications = RecordingStatusNotifications()

    @Test
    fun `a repeating command keeps running after failed runs`() =
        runTest {
            val command = repeatCommand(listOf(null, IllegalStateException("odd page"), null, null))

            interactor().invoke(listOf(command), ChainContext()).collect()

            assertEquals(4, command.runs)
        }

    @Test
    fun `a repeating command waits longer after each failed run`() =
        runTest {
            val command = repeatCommand(listOf(boom(), boom(), boom(), null))

            interactor().invoke(listOf(command), ChainContext()).collect()

            // 1 s before the first run, then backoffs of 1, 2 and 4 minutes (each longer than the 1 s interval).
            assertEquals(listOf(1.seconds, 1.minutes + 1.seconds, 3.minutes + 1.seconds, 7.minutes + 1.seconds), command.startedAt)
        }

    @Test
    fun `the user is told once when runs keep failing, and again when it works`() =
        runTest {
            // Backoffs 1, 2, 4, 8, 15, 15 minutes: the failure streak passes 30 minutes on the sixth failed run.
            val command = repeatCommand(List(8) { boom() } + null)

            interactor().invoke(listOf(command), ChainContext()).collect()

            assertEquals(listOf("Task keeps failing", "Task works again"), notifications.titles)
            assertTrue(notifications.messages.first().contains("'Monitoring' has failed for"))
        }

    @Test
    fun `no one is told about a short failure streak`() =
        runTest {
            val command = repeatCommand(listOf(boom(), boom(), null))

            interactor().invoke(listOf(command), ChainContext()).collect()

            assertEquals(emptyList<String>(), notifications.titles)
        }

    @Test
    fun `a network error that outlasts the quick retries doesn't stop a repeating command`() =
        runTest {
            val failures = List(RETRY_ATTEMPTS_TOTAL + 1) { IOException("no connection") }
            val command = repeatCommand(failures + null)

            interactor().invoke(listOf(command), ChainContext()).collect()

            assertEquals(failures.size + 1, command.runs)
        }

    @Test
    fun `an unrecoverable error still stops a repeating command`() =
        runTest {
            val command = repeatCommand(listOf(null, UnrecoverableException("no such product"), null))

            assertThrows<UnrecoverableException> { interactor().invoke(listOf(command), ChainContext()).collect() }
            assertEquals(2, command.runs)
        }

    @Test
    fun `a command that runs once still stops the chain when it fails`() =
        runTest {
            val command = ScriptedOnceCommand(IllegalStateException("login failed"))

            assertThrows<IllegalStateException> { interactor().invoke(listOf(command), ChainContext()).collect() }
        }

    @Test
    fun `a notification that fails to send doesn't stop the command`() =
        runTest {
            val command = repeatCommand(List(8) { boom() } + null)
            val failing =
                object : StatusNotificationRepository {
                    override suspend fun notifyStatus(
                        title: String,
                        message: String,
                    ) = throw IllegalStateException("Discord is down")
                }

            interactor(failing).invoke(listOf(command), ChainContext()).collect()

            assertEquals(9, command.runs)
        }

    @Test
    fun `backoff doubles from the first wait up to the maximum`() {
        val policy = RepeatFailurePolicy(firstWait = 1.minutes, maxWait = 15.minutes)

        assertEquals(listOf(1, 2, 4, 8, 15, 15).map { it.minutes }, (1..6).map(policy::backoff))
        assertEquals(15.minutes, policy.backoff(1_000))
    }

    private fun TestScope.interactor(notificationRepository: StatusNotificationRepository = notifications) =
        ExecuteCommandsInteractor(
            logRepository = SilentLog,
            statusNotificationRepository = notificationRepository,
            clock = { Instant.fromEpochMilliseconds(testScheduler.currentTime) },
        )

    private fun boom() = IllegalStateException("odd page")

    /** Runs repeatedly, one run per outcome (null succeeds, an exception is thrown), 1 s apart; then it's done. */
    private fun TestScope.repeatCommand(outcomes: List<Exception?>) =
        ScriptedRepeatCommand(outcomes) { testScheduler.currentTime.milliseconds }

    private class ScriptedRepeatCommand(
        private val outcomes: List<Exception?>,
        private val now: () -> Duration,
    ) : Command {
        var runs = 0
        val startedAt = mutableListOf<Duration>()

        override suspend fun shouldRun(context: ChainContext): RunDecision =
            if (runs < outcomes.size) RunDecision.RunRepeat(1.seconds) else RunDecision.Skip

        override suspend fun execute(context: ChainContext) {
            startedAt += now()
            val outcome = outcomes[runs]
            runs += 1
            outcome?.let { throw it }
        }

        override fun getDescription(): String = "Monitoring"
    }

    private class ScriptedOnceCommand(
        private val failure: Exception,
    ) : Command {
        override suspend fun shouldRun(context: ChainContext): RunDecision = RunDecision.RunOnce()

        override suspend fun execute(context: ChainContext) = throw failure

        override fun getDescription(): String = "Logging in"
    }

    private class RecordingStatusNotifications : StatusNotificationRepository {
        val titles = mutableListOf<String>()
        val messages = mutableListOf<String>()

        override suspend fun notifyStatus(
            title: String,
            message: String,
        ) {
            titles += title
            messages += message
        }
    }

    private object SilentLog : LogRepository {
        override suspend fun error(
            message: String,
            throwable: Throwable?,
            args: Map<String, Any>?,
        ) = Unit

        override suspend fun warn(
            message: String,
            args: Map<String, Any>?,
        ) = Unit

        override suspend fun info(
            message: String,
            args: Map<String, Any>?,
        ) = Unit

        override suspend fun debug(
            message: String,
            args: Map<String, Any>?,
        ) = Unit
    }
}
