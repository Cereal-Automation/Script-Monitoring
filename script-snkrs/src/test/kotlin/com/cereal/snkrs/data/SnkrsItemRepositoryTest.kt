package com.cereal.snkrs.data

import com.cereal.command.monitor.models.Item
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SnkrsItemRepositoryTest {
    private val apiClient = mockk<SnkrsApiClient>()
    private val repository = SnkrsItemRepository(apiClient, Locale.BE_NL)

    @Test
    fun `continues after a full raw page with fewer filtered items`() =
        runTest {
            givenPage(threadCount = 50, itemCount = 3)

            val page = repository.getItems(null)

            assertEquals("50", page.nextPageToken)
            assertEquals(3, page.items.size)
        }

    @Test
    fun `stops after a short raw page even when it holds 50 items`() =
        runTest {
            givenPage(threadCount = 49, itemCount = 50)

            assertNull(repository.getItems("50").nextPageToken)
        }

    @Test
    fun `stops after five pages when every page is full`() =
        runTest {
            givenPage(threadCount = 50, itemCount = 0)

            assertEquals("200", repository.getItems("150").nextPageToken)
            assertNull(repository.getItems("200").nextPageToken)
        }

    private fun givenPage(
        threadCount: Int,
        itemCount: Int,
    ) {
        coEvery { apiClient.getProducts(any(), any(), any()) } returns
            SnkrsProducts(threadCount, List(itemCount) { mockk<Item>() })
    }
}
