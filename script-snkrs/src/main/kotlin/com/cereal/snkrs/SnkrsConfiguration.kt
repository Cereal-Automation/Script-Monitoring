package com.cereal.snkrs

import com.cereal.script.utils.configuration.BaseConfiguration
import com.cereal.sdk.ScriptConfigurationItem
import com.cereal.sdk.models.proxy.RandomProxy
import com.cereal.snkrs.data.Locale

interface SnkrsConfiguration : BaseConfiguration {
    @ScriptConfigurationItem(
        keyName = KEY_LOCATION,
        name = "Location",
        description = "The country and language of the SNKRS store to monitor.",
    )
    fun locale(): Locale

    @ScriptConfigurationItem(
        keyName = KEY_MONITOR_PRICE,
        name = "Monitor price drops",
        description = "If enabled, send a notification when the price of a product drops.",
    )
    fun monitorPriceDrops(): Boolean

    @ScriptConfigurationItem(
        keyName = KEY_MONITOR_IN_STOCK,
        name = "Monitor restocks",
        description =
            "If enabled, send a notification when a product, or one of its sizes, comes back in stock.",
    )
    fun monitorStockChanges(): Boolean

    @ScriptConfigurationItem(
        keyName = KEY_RANDOM_PROXY,
        name = "Proxies",
        description =
            "The proxy to use when accessing the SNKRS API. If multiple proxies are available, they will " +
                "be rotated at each request.",
    )
    fun proxy(): RandomProxy?

    companion object {
        const val KEY_LOCATION = "location"
        const val KEY_MONITOR_PRICE = "monitor_price"
        const val KEY_MONITOR_IN_STOCK = "monitor_in_stock"
        const val KEY_RANDOM_PROXY = "random_proxy"
    }
}
