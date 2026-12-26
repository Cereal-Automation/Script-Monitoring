package com.cereal.rental.data

import com.cereal.command.monitor.models.Currency
import com.cereal.command.monitor.models.Item
import com.cereal.command.monitor.models.ItemProperty
import com.cereal.script.repository.LogRepository
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

class ParariusItemRepository(
    cities: List<String>,
    private val furnishing: Furnishing? = null,
    private val propertyType: PropertyType? = null,
    logRepository: LogRepository,
    onBlocked: suspend (siteName: String) -> Unit = {},
) : BrowserBasedItemRepository(cities, logRepository, onBlocked) {
    override val name: String = "Pararius"

    override fun parseListingUrls(searchPage: Document): List<String> =
        searchPage
            .select("section.listing-search-item a.listing-search-item__link--title")
            .map { it.attr("abs:href") }
            .filter { it.isNotBlank() }
            .distinct()

    override fun parseListing(
        html: String,
        url: String,
        city: String,
    ): Item {
        val page = Jsoup.parse(html, url)

        val rawTitle = page.selectFirst("h1.listing-detail-summary__title")?.text()?.trim() ?: ""
        val title = rawTitle.removePrefix("For rent:").trim()
        val address = page.selectFirst("div.listing-detail-summary__location")?.text()?.trim() ?: ""
        val rawPrice = page.selectFirst("span.listing-detail-summary__price-main")?.text()?.trim() ?: ""
        val rawSize = page.selectFirst("li.illustrated-features__item--surface-area")?.text()?.trim() ?: ""
        val rawRooms = page.selectFirst("li.illustrated-features__item--number-of-rooms")?.text()?.trim() ?: ""
        val available = page.selectFirst("dd.listing-features__description--acceptance")?.text()?.trim() ?: ""
        val energyLabel =
            page
                .select("dd[class*=listing-features__description--energy-label]")
                .firstOrNull()
                ?.text()
                ?.trim() ?: ""
        val offeredSince = page.selectFirst("dd.listing-features__description--offered_since")?.text()?.trim() ?: ""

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
                    add(ItemProperty.Custom("Source", "Pararius"))
                },
        )
    }

    override fun buildCityUrl(city: String): String {
        val segments =
            buildList<String> {
                add("https://www.pararius.com/apartments/${citySlug(city)}")
                propertyType?.parariusSegment?.let { add(it) }
                furnishing?.let { add(it.parariusSegment) }
            }
        return segments.joinToString("/")
    }
}
