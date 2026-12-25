package com.cereal.script.utils.configuration

import com.cereal.sdk.ScriptConfiguration
import com.cereal.sdk.ScriptConfigurationItem

interface BaseConfiguration : ScriptConfiguration {
    @ScriptConfigurationItem(
        keyName = KEY_MONITOR_INTERVAL,
        name = "Interval (seconds)",
        description = "How long the script waits between checks, in seconds. Minimum value is 15 seconds.",
        stateModifier = MonitorIntervalStateModifier::class,
    )
    fun monitorInterval(): Int? = 30

    companion object {
        const val KEY_MONITOR_INTERVAL = "monitor_interval"
    }
}
