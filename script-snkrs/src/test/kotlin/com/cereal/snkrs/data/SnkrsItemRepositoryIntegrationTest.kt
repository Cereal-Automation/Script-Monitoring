package com.cereal.snkrs.data

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

class SnkrsItemRepositoryIntegrationTest {
    @Tag("integration")
    @Test
    fun testGetItems() =
        runBlocking<Unit> {
            val repository =
                SnkrsItemRepository(
                    SnkrsApiClient(null),
                    Locale.BE_NL,
                )

            var pages = 0
            var nextPageToken: String? = null
            do {
                nextPageToken = repository.getItems(nextPageToken).nextPageToken
                pages++
            } while (nextPageToken != null)

            assertTrue(pages > 1, "Expected more than one page, got $pages")
        }
}
