package com.aistudio.socialsphere.crmlxb.utils

import com.aistudio.socialsphere.crmlxb.model.Address
import com.aistudio.socialsphere.crmlxb.model.AddressOwnerType
import com.aistudio.socialsphere.crmlxb.model.AddressType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Точка на карте ставится только там, где её подтверждают введённые город и страна. */
@RunWith(RobolectricTestRunner::class)
class AddressGeocoderTest {
    private fun q(line: String = "Ленина 5", city: String = "", country: String = "", postal: String = "") =
        AddressQuery(line, "", city, postal, country)
    private val moscow = GeoPlace(55.75, 37.62, "RU", "101000", listOf("Москва"))
    private val perm = GeoPlace(58.01, 56.25, "RU", "614000", listOf("Пермь"))

    @Test fun firstHitInAnotherCity_isNotTaken() {
        assertEquals(perm, AddressGeocoder.resolve(q(city = "Пермь")) { listOf(moscow, perm) })
    }

    @Test fun onlyHitsInOtherCities_giveNoPoint() {
        assertNull(AddressGeocoder.resolve(q(city = "Пермь")) { t -> if (t == "Пермь") listOf(perm) else listOf(moscow) })
    }

    @Test fun cityNameInAnotherLanguage_isConfirmedByDistance() {
        val street = GeoPlace(37.98, 23.73, "GR", null, listOf("Αθήνα"))
        val center = GeoPlace(37.9838, 23.7275, "GR", null, listOf("Αθήνα"))
        assertEquals(street, AddressGeocoder.resolve(q("Ermou 5", "Афины", "Греция")) { t -> if (t == "Афины, Греция") listOf(center) else listOf(street) })
    }

    @Test fun otherCountry_isRejected_inAnyAppLanguage() {
        listOf("Германия", "Germany", "Deutschland", "Γερμανία", "Alemania", "Alemanha", "Allemagne", "DE").forEach { c ->
            assertEquals(c, "DE", AddressGeocoder.countryCodeOf(c))
            assertNull(c, AddressGeocoder.resolve(q(country = c)) { listOf(moscow) })
        }
    }

    @Test fun withoutCity_onlyAnUnambiguousHitIsUsed() {
        assertNull(AddressGeocoder.resolve(q()) { listOf(moscow, perm) })
        assertEquals(moscow, AddressGeocoder.resolve(q()) { listOf(moscow) })
        assertEquals(perm, AddressGeocoder.resolve(q(postal = "614 000")) { listOf(moscow, perm) })
    }

    @Test fun similarCityName_isNotTheSameCity() {
        val rimini = GeoPlace(44.06, 12.57, "IT", null, listOf("Римини"))
        assertNull(AddressGeocoder.resolve(q(city = "Рим")) { t -> if (t == "Рим") listOf(GeoPlace(41.9, 12.5, "IT")) else listOf(rimini) })
    }

    @Test fun pointFoundForTheOldText_isNotWrittenOverAnEditedAddress() {
        fun addr(line: String) = Address("a", AddressOwnerType.CONTACT, "c", AddressType.HOME, line, "Москва", "Россия")
        val found = addr("Ленина 5").copy(latitude = 1.0, longitude = 2.0)
        assertEquals(1.0, listOf(addr("Ленина 5")).withGeocodedPoint(found).single().latitude!!, 0.0)
        val edited = listOf(addr("Мира 7"))
        assertEquals(edited, edited.withGeocodedPoint(found))
    }
}
