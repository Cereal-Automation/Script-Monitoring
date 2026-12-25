package com.cereal.snkrs.data

import com.cereal.command.monitor.models.Page
import com.cereal.command.monitor.repository.ItemRepository

private const val PAGE_COUNT = 50

// The feed is sorted newest first and holds 50 (BE) to 133 (US) pages, nearly all of them old, sold out products.
// The first pages contain most of what is available. The API also answers HTTP 400 for anchors above 1000.
private const val MAX_PAGES = 5

class SnkrsItemRepository(
    private val snkrsApiClient: SnkrsApiClient,
    private val locale: Locale,
) : ItemRepository {
    override val name: String = "Nike SNKRS"

    override suspend fun getItems(nextPageToken: String?): Page {
        val anchor = nextPageToken?.toInt() ?: 0

        val result = snkrsApiClient.getProducts(locale, anchor, PAGE_COUNT)

        val nextAnchor = anchor + PAGE_COUNT
        val hasNextPage = result.threadCount >= PAGE_COUNT && nextAnchor < MAX_PAGES * PAGE_COUNT

        return Page(if (hasNextPage) nextAnchor.toString() else null, result.items)
    }
}
