package com.cereal.script.interactor

import com.cereal.script.commands.ChainContext
import com.cereal.script.commands.Command
import com.cereal.script.commands.RunDecision
import com.cereal.script.exception.InvalidChainContextException
import com.cereal.script.repository.LogRepository
import com.cereal.script.repository.StatusNotificationRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Interactor responsible for executing a chain of commands in sequence.
 *
 * This class handles the execution flow of commands, including:
 * - Sequential execution with context propagation
 * - Command repetition based on RunDecision
 * - Restart capabilities for error recovery
 * - Proper context updates between commands
 * - Repeating commands (monitors) that keep going through failed runs, see [RepeatFailurePolicy]
 *
 * @param statusNotificationRepository Where the user hears that a repeating command keeps failing, and that it works
 *                                     again; nobody is told when it is null.
 */
@OptIn(ExperimentalTime::class)
class ExecuteCommandsInteractor(
    private val logRepository: LogRepository,
    private val statusNotificationRepository: StatusNotificationRepository? = null,
    private val repeatFailurePolicy: RepeatFailurePolicy = RepeatFailurePolicy(),
    private val clock: () -> Instant = { Clock.System.now() },
) {
    companion object {
        private const val CHAIN_RESTART_MAX_ATTEMPTS = 5
    }

    /**
     * Executes a list of commands in sequence, propagating context between them.
     *
     * @param commands The list of commands to execute
     * @param startContext The initial context for command execution
     * @return A flow emitting updated context after each command execution
     */
    operator fun invoke(
        commands: List<Command>,
        startContext: ChainContext,
    ): Flow<ChainContext> {
        // Snapshot the initial context state at invocation time to avoid retaining mutations on restarts
        val initialSnapshot = copyContext(startContext)
        var attemptIndex = 0

        return flow {
            // For the first attempt, use the original startContext instance (preserves existing expectations/tests)
            // For subsequent attempts (after a restart), use a fresh copy of the initial snapshot
            var currentContext = if (attemptIndex == 0) startContext else copyContext(initialSnapshot)

            for (command in commands) {
                val streak = FailureStreak()
                var decision: RunDecision
                do {
                    decision = command.shouldRun(currentContext)
                    if (decision is RunDecision.Skip) break

                    applyDecisionDelay(decision, streak)

                    val startedAt = clock()
                    val failure =
                        try {
                            executeCommand(command, currentContext).collect { emitted -> currentContext = emitted }
                            null
                        } catch (e: Exception) {
                            if (!keepsRepeatingThrough(e, decision)) throw e
                            e
                        }

                    if (failure == null) {
                        emit(currentContext)
                        onRunSucceeded(command, streak)

                        // Log waiting time before next run
                        if (decision is RunDecision.RunRepeat && decision.startDelay.isPositive()) {
                            val seconds = decision.startDelay.inWholeSeconds
                            logRepository.info("Waiting $seconds seconds before running again.")
                        }
                    } else {
                        onRunFailed(command, streak, failure, startedAt)
                    }
                } while (decision is RunDecision.RunRepeat)
            }
        }.retryWhen { cause, _ ->
            when (cause) {
                is CancellationException -> false
                is InvalidChainContextException -> {
                    if (attemptIndex < CHAIN_RESTART_MAX_ATTEMPTS) {
                        logRepository.warn("Restarting command chain due to an error")
                        attemptIndex += 1
                        true
                    } else {
                        logRepository.error("Maximum restarts reached ($CHAIN_RESTART_MAX_ATTEMPTS). Aborting.")
                        false
                    }
                }
                else -> false
            }
        }
    }

    /**
     * Applies appropriate delay based on the run decision. After failed runs of a repeating command it waits at least
     * the [RepeatFailurePolicy.backoff], so a site that is down isn't asked again every few seconds.
     */
    private suspend fun applyDecisionDelay(
        runDecision: RunDecision,
        streak: FailureStreak,
    ) {
        val delayDuration =
            when (runDecision) {
                is RunDecision.RunOnce -> runDecision.startDelay
                is RunDecision.RunRepeat ->
                    if (streak.failures > 0) {
                        maxOf(runDecision.startDelay, repeatFailurePolicy.backoff(streak.failures))
                    } else {
                        runDecision.startDelay
                    }
                is RunDecision.Skip -> Duration.ZERO
            }
        if (delayDuration.isPositive()) delay(delayDuration)
    }

    /**
     * A repeating command keeps going after a failed run, unless the failure says retrying won't help
     * ([UnrecoverableException]), the chain must restart ([InvalidChainContextException]) or the task is stopped.
     * Anything else, unexpected errors included, may be gone on the next run: a site that answers oddly for a while
     * shouldn't stop a monitor for good.
     */
    private fun keepsRepeatingThrough(
        error: Exception,
        decision: RunDecision,
    ): Boolean =
        decision is RunDecision.RunRepeat &&
            error !is CancellationException &&
            error !is UnrecoverableException &&
            error !is InvalidChainContextException

    private suspend fun onRunFailed(
        command: Command,
        streak: FailureStreak,
        error: Exception,
        startedAt: Instant,
    ) {
        streak.failures += 1
        val since = streak.since ?: startedAt.also { streak.since = it }
        val reason = error.message ?: error::class.simpleName ?: "unknown error"
        val wait = repeatFailurePolicy.backoff(streak.failures)
        logRepository.warn("'${command.getDescription()}' failed: $reason. Trying again in $wait.")

        val failingFor = clock() - since
        if (!streak.notified && failingFor >= repeatFailurePolicy.stalledAfter) {
            streak.notified =
                notifyStatus(
                    title = "Task keeps failing",
                    message =
                        "'${command.getDescription()}' has failed for ${failingFor.inWholeMinutes} minutes: $reason. " +
                            "It keeps trying, at most every ${repeatFailurePolicy.maxWait}.",
                )
        }
    }

    private suspend fun onRunSucceeded(
        command: Command,
        streak: FailureStreak,
    ) {
        val since = streak.since ?: return
        val failedFor = clock() - since
        logRepository.info("'${command.getDescription()}' works again after ${streak.failures} failed runs.")
        if (streak.notified) {
            notifyStatus(
                title = "Task works again",
                message = "'${command.getDescription()}' works again after failing for ${failedFor.inWholeMinutes} minutes.",
            )
        }
        streak.reset()
    }

    /** True when the user was told; a notification that can't be sent doesn't stop the task. */
    private suspend fun notifyStatus(
        title: String,
        message: String,
    ): Boolean {
        val repository = statusNotificationRepository ?: return false
        return try {
            repository.notifyStatus(title, message)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logRepository.warn("Could not send the notification '$title': ${e.message}")
            false
        }
    }

    /** The failed runs in a row of one repeating command. */
    private class FailureStreak {
        var failures = 0
        var since: Instant? = null
        var notified = false

        fun reset() {
            failures = 0
            since = null
            notified = false
        }
    }

    /**
     * Executes a given command within a specific context.
     *
     * This function is responsible for running the command's execution logic,
     * emitting the updated context, and handling retries and logging as needed.
     *
     * @param command The command to be executed, which encapsulates the specific logic of the action.
     * @param context The context in which to execute the command
     * @return A flow that emits updated ChainContext after executing the command
     */
    private fun executeCommand(
        command: Command,
        context: ChainContext,
    ): Flow<ChainContext> =
        flow {
            command.execute(context)
            emit(context)
        }.withRetry(command.getDescription(), logRepository)
            .withLogging(command.getDescription(), logRepository)

    /**
     * Create a shallow copy of the given ChainContext.
     * We copy the store list into a new ChainContext to avoid retaining mutations across restarts.
     */
    private fun copyContext(from: ChainContext): ChainContext {
        val copy = ChainContext()
        copy.store.addAll(from.store)
        return copy
    }
}
