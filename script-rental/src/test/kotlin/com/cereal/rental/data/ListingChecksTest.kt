package com.cereal.rental.data

import com.cereal.command.monitor.MonitorCommand
import com.cereal.command.monitor.models.Currency
import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.models.ItemProperty
import com.cereal.command.monitor.repository.NotificationRepository
import com.cereal.command.monitor.strategy.NewItemAvailableMonitorStrategy
import com.cereal.rental.withBlockedSites
import com.cereal.script.commands.ChainContext
import com.cereal.script.fixtures.FakeLogRepository
import dev.kdriver.core.browser.Browser
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration.Companion.minutes

/** Runs the real monitor against a fake site, one check at a time. */
class ListingChecksTest {
    private val site = FakeSite()
    private val blockedSites = mutableListOf<String>()
    private val repository = FakeSiteRepository(site) { blockedSites += it }
    private val announced = mutableListOf<String>()
    private val monitor =
        MonitorCommand(
            itemRepositories = listOf(repository),
            notificationRepository =
                object : NotificationRepository {
                    override suspend fun notify(
                        message: String,
                        item: Item,
                    ) {
                        announced += item.id
                    }
                },
            logRepository = FakeLogRepository(),
            delayBetweenScrapes = 5.minutes,
            strategies = listOf(NewItemAvailableMonitorStrategy()),
        )
    private val context = ChainContext()

    private suspend fun check(): List<String> {
        site.opened.clear()
        monitor.execute(context)
        return site.opened.toList()
    }

    @Test
    fun `the temporary browser profile is deleted after a check`() =
        runTest {
            val profile = createTempDirectory("profile_").toFile()
            profile.resolve("Default").mkdir()
            profile.resolve("Default/Cookies").writeText("x")
            every { repository.browser.config.userDataDir } returns Path(profile.path)

            check()

            assertFalse(profile.exists())
        }

    @Test
    fun `only the search page and new listings are opened`() =
        runTest {
            site.listings += listOf("a", "b")
            assertEquals(listOf("search"), check())

            site.listings += "c"
            assertEquals(listOf("search", "c"), check())
            assertEquals(listOf("search"), check())
            assertEquals(listOf("c"), announced)
        }

    @Test
    fun `a listing that failed to load is opened again and still announced`() =
        runTest {
            check()
            site.listings += "a"
            site.broken += "a"
            check()
            assertTrue(announced.isEmpty())

            site.broken.clear()
            assertEquals(listOf("search", "a"), check())
            assertEquals(listOf("a"), announced)
        }

    @Test
    fun `a listing without a price is opened again`() =
        runTest {
            check()
            site.listings += "a"
            site.withoutPrice += "a"
            check()
            assertEquals(listOf("search", "a"), check())
        }

    @Test
    fun `listings found after a blocked first check are not all announced`() =
        runTest {
            site.listings += listOf("a", "b")
            site.blocked = true
            check()
            site.blocked = false
            check()
            assertTrue(announced.isEmpty())

            site.listings += "c"
            check()
            assertEquals(listOf("c"), announced)
        }

    @Test
    fun `a blocked site is left alone until the next check`() =
        runTest {
            site.listings += "a"
            site.blocked = true

            assertEquals(listOf("search"), check())
            assertTrue(repository.isBlocked)

            site.blocked = false
            check()
            assertFalse(repository.isBlocked)
        }

    @Test
    fun `a block on a listing page stops the check and keeps the listing for later`() =
        runTest {
            check()
            site.listings += listOf("a", "b")
            site.blockedListings += "a"
            assertEquals(listOf("search", "a"), check())
            assertTrue(repository.isBlocked)

            site.blockedListings.clear()
            check()
            assertEquals(listOf("a", "b"), announced)
        }

    @Test
    fun `a lasting block is reported once, and again after a recovery`() =
        runTest {
            site.blocked = true
            repeat(2) { check() }
            assertTrue(blockedSites.isEmpty())
            repeat(5) { check() }
            assertEquals(1, blockedSites.size)

            site.blocked = false
            check()
            site.blocked = true
            repeat(3) { check() }
            assertEquals(2, blockedSites.size)
        }

    @Test
    fun `the status names the blocked sites`() {
        assertEquals("Waiting.", withBlockedSites("Waiting.", emptyList()))
        assertEquals("Funda is blocking checks. Waiting.", withBlockedSites("Waiting.", listOf("Funda")))
        assertEquals(
            "Pararius and Funda are blocking checks. Waiting.",
            withBlockedSites("Waiting.", listOf("Pararius", "Funda")),
        )
    }

    private class FakeSite {
        val listings = mutableListOf<String>()
        val broken = mutableSetOf<String>()
        val withoutPrice = mutableSetOf<String>()
        val blockedListings = mutableSetOf<String>()
        var blocked = false
        val opened = mutableListOf<String>()

        fun open(url: String): String {
            opened += url
            return when {
                blocked -> "<title>Je bent bijna op de pagina die je zoekt [funda]</title>"
                url in blockedListings -> "<title>Access Denied</title>"
                url in broken -> error("Page did not load")
                url == "search" -> "<title>For rent</title>" + listings.joinToString("") { "<a>$it</a>" }
                else -> "<title>$url</title>"
            }
        }
    }

    private class FakeSiteRepository(
        private val site: FakeSite,
        onBlocked: suspend (String) -> Unit,
    ) : BrowserBasedItemRepository(listOf("amsterdam"), FakeLogRepository(), onBlocked) {
        override val name: String = "Fake site"

        val browser = mockk<Browser>(relaxed = true)

        override suspend fun startBrowser(scope: CoroutineScope): Browser = browser

        override suspend fun fetchWithBrowser(
            url: String,
            browser: Browser,
        ): String = site.open(url)

        override fun buildCityUrl(city: String): String = "search"

        override fun parseListingUrls(searchPage: Document): List<String> = searchPage.select("a").map { it.text() }

        override fun parseListing(
            html: String,
            url: String,
            city: String,
        ): Item =
            Item(
                id = url,
                url = url,
                name = Jsoup.parse(html).title(),
                properties =
                    if (url in site.withoutPrice) {
                        emptyList()
                    } else {
                        listOf(ItemProperty.Price(1000.toBigDecimal(), Currency.EUR))
                    },
            )
    }
}
