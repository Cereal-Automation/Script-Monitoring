package com.cereal.rental.data

import com.cereal.command.monitor.models.Currency
import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.models.ItemProperty
import com.cereal.script.repository.LogRepository
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

class FundaItemRepository(
    cities: List<String>,
    private val furnishing: Furnishing? = null,
    private val propertyType: PropertyType? = null,
    logRepository: LogRepository,
    onBlocked: suspend (siteName: String) -> Unit = {},
) : BrowserBasedItemRepository(cities, logRepository, onBlocked) {
    override val name: String = "Funda"

    override fun parseListingUrls(searchPage: Document): List<String> {
        val jsonLd = searchPage.selectFirst("script[data-hid=result-list-metadata]")?.data()
        val jsonLinks =
            if (jsonLd != null) {
                Regex(""""url":"([^"]+)"""").findAll(jsonLd).map { it.groupValues[1] }.toList()
            } else {
                emptyList()
            }

        val domLinks =
            searchPage
                .select("a[data-object-url-tracking]")
                .map { it.attr("abs:href") }

        return (jsonLinks + domLinks)
            .filter { it.isNotBlank() && it.contains("/detail/") }
            .distinct()
    }

    override fun parseListing(
        html: String,
        url: String,
        city: String,
    ): Item {
        val page = Jsoup.parse(html, url)

        val title =
            page.selectFirst("h1.object-header__title")?.text()?.trim()
                ?: page.title().substringBefore(" - ").trim()

        // Funda migrated to Nuxt 3 with randomized tailwind classes.
        // Old CSS selectors like 'object-header__subtitle' no longer exist in the DOM.
        // We parse values directly from the raw HTML/JSON string payloads that are present in the SSR response.
        val address = title.substringAfter(": ").substringBefore(" |").trim()
        val rawPrice =
            Regex("""€\s*([\d.,]+)\s*(?:/mnd|per maand)""", RegexOption.IGNORE_CASE)
                .find(html)
                ?.groupValues
                ?.get(1)
                ?.trim() ?: ""
        val rawSize =
            Regex("""(\d+)\s*m²""", RegexOption.IGNORE_CASE)
                .find(html)
                ?.groupValues
                ?.get(1)
                ?.trim() ?: ""
        val rawRooms =
            Regex("""(\d+)\s*(?:kamer|kamers|slaapkamers?)""", RegexOption.IGNORE_CASE)
                .find(html)
                ?.groupValues
                ?.get(1)
                ?.trim() ?: ""
        val available =
            Regex("""Aanvaarding["',:\s]+([^"'{]+)""", RegexOption.IGNORE_CASE)
                .find(html)
                ?.groupValues
                ?.get(1)
                ?.trim() ?: ""
        val energyLabel =
            Regex("""Energielabel["',:\s]+([A-G][\+\d]{0,3})(?=["',:\s])""", RegexOption.IGNORE_CASE)
                .find(html)
                ?.groupValues
                ?.get(1)
                ?.trim() ?: ""
        val offeredSince =
            Regex("""Aangeboden sinds["',:\s]+([^"'{]+)""", RegexOption.IGNORE_CASE)
                .find(html)
                ?.groupValues
                ?.get(1)
                ?.trim() ?: ""

        val price = parsePrice(rawPrice)
        val sizeM2 = parseSizeM2(rawSize)
        val rooms = parseRooms(rawRooms)
        val imageUrl = page.selectFirst("meta[property=og:image]")?.attr("content")?.trim()

        return Item(
            id = url,
            url = url,
            name = "$title · ${city.replaceFirstChar { it.uppercase() }}",
            description = address,
            imageUrl = imageUrl,
            properties =
                buildList {
                    price?.let { add(ItemProperty.Price(it, Currency.EUR)) }
                    sizeM2?.let { add(ItemProperty.Custom("Size", "$it m²")) }
                    rooms?.let { add(ItemProperty.Custom("Rooms", it.toString())) }
                    if (available.isNotBlank()) add(ItemProperty.Custom("Available", available))
                    if (energyLabel.isNotBlank()) add(ItemProperty.Custom("Energy label", energyLabel))
                    if (offeredSince.isNotBlank()) add(ItemProperty.Custom("Offered since", offeredSince))
                    add(ItemProperty.Custom("Source", "Funda"))
                },
        )
    }

    override fun buildCityUrl(city: String): String {
        val segments =
            buildList<String> {
                add("https://www.funda.nl/huur/${citySlug(city)}")
                propertyType?.let { add(it.fundaSegment) }
                furnishing?.let { add(it.fundaSegment) }
            }
        return segments.joinToString("/") + "/"
    }
}
