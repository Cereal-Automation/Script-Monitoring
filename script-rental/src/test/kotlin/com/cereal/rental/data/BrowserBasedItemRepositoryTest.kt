package com.cereal.rental.data

import com.cereal.command.monitor.models.Item
import com.cereal.script.exception.ChromeNotInstalledException
import com.cereal.script.fixtures.FakeLogRepository
import dev.kdriver.core.browser.Browser
import dev.kdriver.core.exceptions.NoBrowserExecutablePathException
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BrowserBasedItemRepositoryTest {
    private class StartupFailureRepository(
        private val startupError: Exception,
    ) : BrowserBasedItemRepository(
            cities = listOf("amsterdam"),
            logRepository = FakeLogRepository(),
        ) {
        override val name: String = "Test"

        override suspend fun startBrowser(scope: CoroutineScope): Browser = throw startupError

        override suspend fun fetchCity(
            city: String,
            browser: Browser,
        ): List<Item> = error("Should not be reached when browser startup fails")
    }

    @Test
    fun `runtime exception during browser startup skips the run instead of throwing`() =
        runTest {
            val repository = StartupFailureRepository(IllegalStateException())

            val page = repository.getItems(null)

            assertTrue(page.items.isEmpty())
        }

    @Test
    fun `missing browser executable still throws ChromeNotInstalledException`() =
        runTest {
            val repository = StartupFailureRepository(NoBrowserExecutablePathException())

            assertThrows<ChromeNotInstalledException> {
                repository.getItems(null)
            }
        }

    @Test
    fun `cancelling while a city is fetched stops the run`() =
        runTest {
            val fetched = mutableListOf<String>()
            val repository =
                object : BrowserBasedItemRepository(listOf("amsterdam", "utrecht"), FakeLogRepository()) {
                    override val name = "Test"

                    override suspend fun startBrowser(scope: CoroutineScope): Browser = mockk(relaxed = true)

                    override suspend fun fetchCity(
                        city: String,
                        browser: Browser,
                    ): List<Item> {
                        fetched += city
                        throw CancellationException("stopped")
                    }
                }

            assertTrue(runCatching { repository.getItems(null) }.exceptionOrNull() is CancellationException)
            assertEquals(listOf("amsterdam"), fetched)
        }

    @Test
    fun `citySlug turns a typed city name into its listing url segment`() {
        assertEquals("den-haag", BrowserBasedItemRepository.citySlug(" Den  Haag "))
        assertEquals("amsterdam", BrowserBasedItemRepository.citySlug("amsterdam"))
    }
}
