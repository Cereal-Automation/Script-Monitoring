package com.cereal.rental.data

import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.models.ItemProperty
import com.cereal.command.monitor.models.Page
import com.cereal.command.monitor.models.getValue
import com.cereal.command.monitor.repository.ItemRepository
import com.cereal.script.exception.ChromeNotInstalledException
import com.cereal.script.repository.LogRepository
import dev.kdriver.core.browser.Browser
import dev.kdriver.core.browser.createBrowser
import dev.kdriver.core.exceptions.BrowserExecutableNotFoundException
import dev.kdriver.core.exceptions.NoBrowserExecutablePathException
import dev.kdriver.core.tab.ReadyState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.File
import java.math.BigDecimal

/**
 * Reads rental listings from a site through a headless browser.
 *
 * One instance lives as long as the script runs. A check opens the search page of each city, plus the listings that
 * were added since the script started. Listings that were already there are neither opened nor returned, and a listing
 * is read once, so a later price change is not seen.
 */
abstract class BrowserBasedItemRepository(
    protected val cities: List<String>,
    protected val logRepository: LogRepository,
    private val onBlocked: suspend (siteName: String) -> Unit = {},
    private val coroutineDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ItemRepository {
    private val knownListings = mutableMapOf<String, Item>()
    private val citiesWithBaseline = mutableSetOf<String>()
    private val baselineUrls = mutableSetOf<String>()
    private var blockedChecks = 0

    /** How many listings were already there when we started watching. */
    internal val baselineSize: Int get() = baselineUrls.size

    /** Whether the site answered the last check with its bot check instead of listings. */
    val isBlocked: Boolean get() = blockedChecks > 0

    override suspend fun getItems(nextPageToken: String?): Page {
        val items = mutableListOf<Item>()
        val browserScope = CoroutineScope(coroutineDispatcher + SupervisorJob())
        val browser =
            try {
                withTimeout(BROWSER_START_TIMEOUT_MS) {
                    startBrowser(browserScope)
                }
            } catch (e: TimeoutCancellationException) {
                browserScope.coroutineContext[Job]?.cancel()
                logRepository.warn("$name: browser startup timed out, skipping run: ${e.message}")
                return Page(nextPageToken = null, items = items)
            } catch (e: CancellationException) {
                browserScope.coroutineContext[Job]?.cancel()
                throw e
            } catch (e: NoBrowserExecutablePathException) {
                browserScope.coroutineContext[Job]?.cancel()
                throw ChromeNotInstalledException(e)
            } catch (e: BrowserExecutableNotFoundException) {
                browserScope.coroutineContext[Job]?.cancel()
                throw ChromeNotInstalledException(e)
            } catch (e: Exception) {
                // Browser startup can fail transiently (e.g. a stale Chrome process or profile lock).
                // Skip this run instead of killing the script; the next scheduled run starts fresh.
                browserScope.coroutineContext[Job]?.cancel()
                logRepository.warn(
                    "$name: browser failed to start, skipping run: ${e.message ?: e::class.simpleName}",
                )
                return Page(nextPageToken = null, items = items)
            }

        try {
            for ((index, city) in cities.withIndex()) {
                logRepository.info("$name: scraping city ${index + 1}/${cities.size}: '$city'")
                try {
                    fetchCity(city, browser, items)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SiteBlockedException) {
                    throw e
                } catch (e: Exception) {
                    logRepository.info("$name: failed to fetch listings for city '$city': ${e.message}")
                }
            }
            blockedChecks = 0
        } catch (_: SiteBlockedException) {
            // Leave the site alone until the next check instead of asking for more pages.
            blockedChecks++
            logRepository.warn("$name: no listings read. Trying again at the next check.")
            if (blockedChecks == BLOCKED_CHECKS_BEFORE_NOTIFYING) onBlocked(name)
        } finally {
            // Also when the user stops the script, or Chrome keeps running.
            withContext(NonCancellable) {
                runCatching {
                    withTimeout(BROWSER_STOP_TIMEOUT_MS) { browser.stop() }
                }.onFailure { e ->
                    logRepository.warn("$name: browser failed to stop cleanly: ${e.message}")
                }
                runCatching { deleteProfile(File(browser.config.userDataDir.toString())) }
            }
            browserScope.coroutineContext[Job]?.cancel()
        }

        return Page(nextPageToken = null, items = items)
    }

    protected open suspend fun startBrowser(scope: CoroutineScope): Browser = createBrowser(scope) { headless = true }

    protected abstract fun buildCityUrl(city: String): String

    protected abstract fun parseListingUrls(searchPage: Document): List<String>

    protected abstract fun parseListing(
        html: String,
        url: String,
        city: String,
    ): Item

    private suspend fun fetchCity(
        city: String,
        browser: Browser,
        items: MutableList<Item>,
    ) {
        val searchUrl = buildCityUrl(city)
        val urls = parseListingUrls(Jsoup.parse(fetchPage(searchUrl, browser), searchUrl))

        val isFirstRead = citiesWithBaseline.add(city)

        if (urls.isEmpty()) {
            logRepository.info("$name: no listings found for city '$city' at $searchUrl")
            return
        }

        // The first time a city can be read, everything on the page was there before we started watching.
        if (isFirstRead) {
            baselineUrls += urls
            logRepository.info("$name: watching '$city' for new listings, ${urls.size} already there")
            return
        }

        val (known, unknown) = (urls - baselineUrls).partition { it in knownListings }
        items += known.map { knownListings.getValue(it) }
        logRepository.info("$name: ${unknown.size} new listing(s) for city '$city'")

        unknown.forEachIndexed { index, url ->
            if (index > 0 && index % LISTING_PROGRESS_EVERY == 0) {
                logRepository.info("$name: processed $index/${unknown.size} listings for '$city'")
            }
            try {
                val item = parseListing(fetchPage(url, browser), url, city)
                items += item
                // Without a price the page probably didn't load fully, so open it again at the next check.
                if (item.getValue<ItemProperty.Price>() != null) knownListings[url] = item
            } catch (e: CancellationException) {
                throw e
            } catch (e: SiteBlockedException) {
                throw e
            } catch (e: Exception) {
                logRepository.info("$name: failed to fetch listing '$url': ${e.message}")
            }
        }
    }

    private suspend fun fetchPage(
        url: String,
        browser: Browser,
    ): String {
        val html = fetchWithBrowser(url, browser)
        val title = Jsoup.parse(html).title()
        if (BLOCKED_TITLES.any { title.contains(it, ignoreCase = true) }) throw SiteBlockedException()
        return html
    }

    protected open suspend fun fetchWithBrowser(
        url: String,
        browser: Browser,
    ): String {
        var lastError: Throwable? = null
        repeat(5) {
            try {
                return withTimeout(PAGE_FETCH_TIMEOUT_MS) {
                    val page = browser.get(url)
                    page.waitForReadyState(ReadyState.COMPLETE, timeout = READY_STATE_TIMEOUT_MS)
                    page.getContent()
                }
            } catch (e: TimeoutCancellationException) {
                lastError = e
                delay(500)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                delay(500)
            }
        }
        throw IllegalStateException("Could not get page from browser: $url", lastError)
    }

    /** Every check gets a new Chrome profile of about 20 MB, and kdriver 0.5.11 never deletes them. */
    private suspend fun deleteProfile(directory: File) {
        // Chrome can still write to its profile for a moment after it was told to stop.
        repeat(PROFILE_DELETE_ATTEMPTS) {
            if (directory.deleteRecursively()) return
            delay(500)
        }
        logRepository.warn("$name: could not delete the temporary browser profile $directory")
    }

    private class SiteBlockedException : Exception()

    companion object {
        /** A single blocked check often clears by itself, so only a lasting block is worth a notification. */
        const val BLOCKED_CHECKS_BEFORE_NOTIFYING: Int = 3

        /** Page titles that mean we are refused: Funda's bot check and error page, and Cloudflare's check (Pararius). */
        private val BLOCKED_TITLES = listOf("Je bent bijna op de pagina die je zoekt", "Access Denied", "Just a moment")

        const val BROWSER_START_TIMEOUT_MS: Long = 60_000
        const val BROWSER_STOP_TIMEOUT_MS: Long = 10_000
        const val PROFILE_DELETE_ATTEMPTS: Int = 10
        const val PAGE_FETCH_TIMEOUT_MS: Long = 30_000
        const val READY_STATE_TIMEOUT_MS: Long = 10_000
        const val LISTING_PROGRESS_EVERY: Int = 10

        /** City name as used in listing URLs, e.g. "den haag" becomes "den-haag". */
        fun citySlug(city: String): String = city.trim().lowercase().replace(Regex("\\s+"), "-")

        fun parsePrice(raw: String): BigDecimal? {
            if (raw.isBlank()) return null
            val digits = raw.replace(Regex("[^\\d]"), "")
            return digits.toBigDecimalOrNull()
        }

        fun parseSizeM2(raw: String): Int? {
            if (raw.isBlank()) return null
            return Regex("""\d+""").find(raw)?.value?.toIntOrNull()
        }

        fun parseRooms(raw: String): Int? {
            if (raw.isBlank()) return null
            return raw
                .trim()
                .split(" ")
                .firstOrNull()
                ?.toIntOrNull()
        }
    }
}
