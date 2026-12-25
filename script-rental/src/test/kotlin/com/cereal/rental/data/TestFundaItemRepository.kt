package com.cereal.rental.data

import com.cereal.script.fixtures.FakeLogRepository
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TestFundaItemRepository {
    @Tag("integration")
    @ParameterizedTest
    @MethodSource("data")
    fun testGetItems(data: TestData) =
        runBlocking {
            val repository =
                FundaItemRepository(
                    cities = listOf(data.city),
                    furnishing = Furnishing.FURNISHED,
                    propertyType = PropertyType.APARTMENT,
                    logRepository = FakeLogRepository(),
                )

            repository.getItems(null)
            assertFalse(repository.isBlocked, "The site refused the check for city '${data.city}'")
            assertTrue(repository.baselineSize > 0, "Expected listings for city '${data.city}' but got none")
        }

    data class TestData(
        val city: String,
    )

    companion object {
        @JvmStatic
        fun data(): List<TestData> =
            listOf(
                TestData("amsterdam"),
                TestData("rotterdam"),
                TestData("utrecht"),
            )
    }
}
