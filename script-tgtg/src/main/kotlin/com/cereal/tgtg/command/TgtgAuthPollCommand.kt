package com.cereal.tgtg.command

import com.cereal.script.commands.ChainContext
import com.cereal.script.commands.Command
import com.cereal.script.commands.RunDecision
import com.cereal.script.interactor.UnrecoverableException
import com.cereal.script.repository.LogRepository
import com.cereal.sdk.component.userinteraction.UserInteractionComponent
import com.cereal.tgtg.TgtgConfiguration
import com.cereal.tgtg.command.context.TgtgAuthState
import com.cereal.tgtg.domain.TgtgAuthRepository
import kotlin.time.ExperimentalTime

/**
 * Command that waits for the user to complete TGTG authentication.
 */
@OptIn(ExperimentalTime::class)
class TgtgAuthPollCommand(
    private val tgtgAuthRepository: TgtgAuthRepository,
    private val logRepository: LogRepository,
    private val configuration: TgtgConfiguration,
    private val userInteractionComponent: UserInteractionComponent,
) : Command {
    companion object {
        const val AUTHENTICATION_INSTRUCTIONS: String =
            "Too Good To Go is sending a login code to the email address in your configuration. " +
                "Enter the code in the dialog to continue."
    }

    override suspend fun shouldRun(context: ChainContext): RunDecision {
        // Only run if we have authentication state (email was sent)
        context.get<TgtgAuthState>()
            ?: // No auth state means either auth never started or already completed. Skip running.
            return RunDecision.Skip

        // Allow the user to try again by repeating until authentication succeeds.
        return RunDecision.RunRepeat()
    }

    override suspend fun execute(context: ChainContext) {
        val authState =
            context.get<TgtgAuthState>()
                ?: throw UnrecoverableException("Authentication state not found")

        if (!authState.instructionsShown) {
            logRepository.info(AUTHENTICATION_INSTRUCTIONS)
            context.put(authState.copy(instructionsShown = true))
        }

        // Request the code from the user
        val pin =
            try {
                userInteractionComponent.requestInput(
                    "Too Good To Go login code",
                    "Enter the code from the Too Good To Go email. If you don't see it, check your spam folder.",
                )
            } catch (e: Exception) {
                throw UnrecoverableException("Could not ask for the login code: ${e.message}", e)
            }

        // Authenticate with the PIN
        try {
            val isAuthenticated = tgtgAuthRepository.authByRequestPin(authState.pollingId, pin, configuration.email())
            if (isAuthenticated) {
                logRepository.info("Logged in to Too Good To Go.")
                context.store.removeIf { it is TgtgAuthState }
                return
            } else {
                // Let the user try again on the next iteration.
                logRepository.info(
                    "That code was not accepted. Check the code and try again.",
                )
                return
            }
        } catch (e: UnrecoverableException) {
            throw e
        } catch (e: Exception) {
            throw UnrecoverableException("Could not log in with this code: ${e.message}", e)
        }
    }

    override fun getDescription(): String = "Waiting for your Too Good To Go login code"
}
