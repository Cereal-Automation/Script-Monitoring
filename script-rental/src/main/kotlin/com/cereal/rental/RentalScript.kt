package com.cereal.rental

import com.cereal.command.monitor.MonitorCommandFactory
import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.models.ItemFilter
import com.cereal.command.monitor.repository.NotificationRepository
import com.cereal.command.monitor.strategy.MonitorStrategyFactory
import com.cereal.rental.data.BrowserBasedItemRepository
import com.cereal.rental.data.FundaItemRepository
import com.cereal.rental.data.ParariusItemRepository
import com.cereal.script.CommandExecutionScript
import com.cereal.script.commands.Command
import com.cereal.script.repository.LogRepository
import com.cereal.sdk.ExecutionResult
import com.cereal.sdk.Script
import com.cereal.sdk.component.ComponentProvider
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class RentalScript : Script<RentalConfiguration> {
    private val commandExecutionScript =
        CommandExecutionScript(
            scriptId = "com.cereal-automation.monitor.rental",
            scriptPublicKey = null,
        )

    override suspend fun onStart(
        configuration: RentalConfiguration,
        provider: ComponentProvider,
    ): Boolean = commandExecutionScript.onStart(provider)

    override suspend fun execute(
        configuration: RentalConfiguration,
        provider: ComponentProvider,
        statusUpdate: suspend (message: String) -> Unit,
    ): ExecutionResult {
        val repositories = mutableListOf<BrowserBasedItemRepository>()
        // Later messages, such as the waiting time, would otherwise push a block out of the task's status.
        val statusUpdateWithBlocks: suspend (String) -> Unit = { message ->
            statusUpdate(withBlockedSites(message, repositories.filter { it.isBlocked }.map { it.name }))
        }
        val factory = MonitorCommandFactory(provider)
        val logRepository = factory.logRepository(statusUpdateWithBlocks)
        val notificationRepository = factory.notificationRepository("Dutch Rental Monitor")
        repositories += buildRepositories(configuration, logRepository, notificationRepository)

        val command = buildCommand(configuration, factory, repositories, logRepository, notificationRepository)
        return commandExecutionScript.execute(provider, statusUpdateWithBlocks, listOf(command))
    }

    override suspend fun onFinish(
        configuration: RentalConfiguration,
        provider: ComponentProvider,
    ) {
        commandExecutionScript.onFinish()
    }

    private fun buildRepositories(
        configuration: RentalConfiguration,
        logRepository: LogRepository,
        notificationRepository: NotificationRepository,
    ): List<BrowserBasedItemRepository> {
        val cities = parseCities(configuration.cities())
        val furnishing = configuration.furnishing()
        val propertyType = configuration.propertyType()
        val onBlocked: suspend (String) -> Unit = { siteName ->
            try {
                notificationRepository.notify(
                    "$siteName is blocking checks, so you may miss new listings there. The script keeps trying.",
                    Item(id = "blocked-$siteName", url = null, name = "$siteName is blocking checks"),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logRepository.error("Unable to send a notification that $siteName is blocking checks", e)
            }
        }

        return buildList {
            if (configuration.enablePararius()) {
                add(ParariusItemRepository(cities, furnishing, propertyType, logRepository, onBlocked))
            }
            if (configuration.enableFunda()) {
                add(FundaItemRepository(cities, furnishing, propertyType, logRepository, onBlocked))
            }
        }
    }

    private fun buildCommand(
        configuration: RentalConfiguration,
        factory: MonitorCommandFactory,
        repositories: List<BrowserBasedItemRepository>,
        logRepository: LogRepository,
        notificationRepository: NotificationRepository,
    ): Command {
        val strategy =
            MonitorStrategyFactory.newItemAvailableMonitorStrategy(Clock.System.now(), requiresBaseline = true)
        val filters =
            buildList<ItemFilter> {
                configuration.maxPrice()?.let { add(ItemFilter.PriceAtMost(it.toBigDecimal())) }
                configuration.minSizeM2()?.let { add(ItemFilter.CustomValueAtLeast("Size", it.toDouble())) }
                configuration.minRooms()?.let { add(ItemFilter.CustomValueAtLeast("Rooms", it.toDouble())) }
            }

        return factory.monitorCommand(
            itemRepositories = repositories,
            logRepository = logRepository,
            notificationRepository = notificationRepository,
            strategies = listOf(strategy),
            filters = filters,
            scrapeInterval = configuration.monitorInterval()?.let { it * 60 }?.seconds,
        )
    }

    private fun parseCities(input: String): List<String> = input.split(",").map { it.trim().lowercase() }.filter { it.isNotBlank() }
}

internal fun withBlockedSites(
    message: String,
    blockedSites: List<String>,
): String =
    when (blockedSites.size) {
        0 -> message
        1 -> "${blockedSites.single()} is blocking checks. $message"
        else -> "${blockedSites.joinToString(" and ")} are blocking checks. $message"
    }
