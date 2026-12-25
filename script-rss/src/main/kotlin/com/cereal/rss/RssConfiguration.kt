package com.cereal.rss

import com.cereal.script.utils.configuration.BaseConfiguration
import com.cereal.sdk.ScriptConfigurationItem

interface RssConfiguration : BaseConfiguration {
    @ScriptConfigurationItem(
        keyName = KEY_RSS_URL,
        name = "RSS Feed URL",
        description = "The URL of the RSS feed to monitor, e.g. https://example.com/feed.xml",
        isScriptIdentifier = true,
    )
    fun rssUrl(): String

    @ScriptConfigurationItem(
        keyName = KEY_MONITOR_NEW_ITEMS,
        name = "Monitor new items",
        description = "If enabled, send a notification when a new item appears in the feed.",
    )
    fun monitorNewItems(): Boolean

    @ScriptConfigurationItem(
        keyName = KEY_FILTER_KEYWORDS,
        name = "Keywords",
        description =
            "Only notify for items with one of these words in the title or description, comma-separated. " +
                "Items that match any of the keyword, author or category filters are included. Leave empty for no filter.",
    )
    fun filterKeywords(): String?

    @ScriptConfigurationItem(
        keyName = KEY_FILTER_AUTHORS,
        name = "Authors",
        description = "Only notify for items by one of these authors, comma-separated. Leave empty for no filter.",
    )
    fun filterAuthors(): String?

    @ScriptConfigurationItem(
        keyName = KEY_FILTER_CATEGORIES,
        name = "Categories",
        description = "Only notify for items in one of these categories, comma-separated. Leave empty for no filter.",
    )
    fun filterCategories(): String?

    companion object {
        const val KEY_RSS_URL = "rss_url"
        const val KEY_MONITOR_NEW_ITEMS = "monitor_new_items"
        const val KEY_FILTER_KEYWORDS = "filter_keywords"
        const val KEY_FILTER_AUTHORS = "filter_authors"
        const val KEY_FILTER_CATEGORIES = "filter_categories"
    }
}
