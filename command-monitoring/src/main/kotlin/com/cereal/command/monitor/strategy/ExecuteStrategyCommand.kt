package com.cereal.command.monitor.strategy

import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.repository.NotificationRepository
import com.cereal.script.repository.LogRepository
import kotlinx.coroutines.CancellationException

/**
 * The `ExecuteStrategyCommand` class is responsible for executing a monitoring strategy on a given item.
 * If the strategy determines that a notification should be sent, this class will handle the notification process
 * and log relevant messages.
 *
 * @property notificationRepository Repository responsible for managing notifications.
 * @property logRepository Repository used for logging messages and errors.
 * @property strategy The monitoring strategy to be executed.
 */
class ExecuteStrategyCommand(
    private val notificationRepository: NotificationRepository,
    private val logRepository: LogRepository,
    private val strategy: MonitorStrategy,
    private val item: Item,
    private val previousItem: Item?,
) {
    suspend fun execute(): Boolean {
        val result =
            try {
                strategy.shouldNotify(item, previousItem)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logRepository.error(
                    "Could not check '${item.name}' for changes${e.reason()}",
                    e,
                )
                null
            }

        return when (result) {
            is MonitorStrategy.NotifyResult.Notify -> {
                try {
                    logRepository.info(
                        "Notification triggered for item '${item.name}': ${result.message}",
                    )
                    notificationRepository.notify(result.message, item)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logRepository.error("Could not send a notification for '${item.name}'${e.reason()}", e)
                    false
                }
            }
            is MonitorStrategy.NotifyResult.Skip -> {
                logRepository.debug("No notification for '${item.name}' using strategy '${strategy.name}': ${result.reason}")
                false
            }
            null -> false
        }
    }

    private fun Exception.reason(): String = message?.let { ": $it" }.orEmpty()
}
