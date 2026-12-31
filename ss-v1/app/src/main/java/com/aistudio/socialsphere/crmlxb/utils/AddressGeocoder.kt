package com.aistudio.socialsphere.crmlxb.utils

import android.content.Context
import android.location.Geocoder
import com.aistudio.socialsphere.crmlxb.model.Address
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot

/** Текст адреса, по которому ищется точка. Он же — ключ: точка верна только для того текста, для которого найдена. */
data class AddressQuery(
    val line: String, val district: String, val city: String, val postalCode: String, val country: String,
) {
    val isBlank get() = line.isBlank() && city.isBlank()
    fun full() = join(line, district, listOf(postalCode, city).filter { it.isNotBlank() }.joinToString(" "), country)
    fun short() = join(line, city, country)
    fun cityOnly() = join(city, country)
    private fun join(vararg parts: String) = parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
}

fun Address.toQuery() = AddressQuery(addressLine, district.orEmpty(), city, postalCode.orEmpty(), country)

data class GeoPlace(
    val lat: Double, val lng: Double,
    val countryCode: String? = null, val postalCode: String? = null,
    /** Город/район/область/полная строка результата — по ним сверяется введённый город. */
    val names: List<String> = emptyList(),
)

/**
 * Поиск точки по адресу — ОДИН на форму адреса и карту. Раньше бралась первая находка геокодера без проверки:
 * «ул. Ленина 5» могла встать в другом городе или стране. Теперь находка должна подтверждаться введёнными городом
 * и страной; если не подтверждается, точки нет, и её ставят на карте рукой — это лучше неверной точки.
 */
object AddressGeocoder {
    private const val MAX_RESULTS = 5
    /** Дальше от центра введённого города результат считаем чужим. */
    private const val CITY_RADIUS_KM = 60.0

    fun resolve(q: AddressQuery, find: (String) -> List<GeoPlace>): GeoPlace? {
        if (q.isBlank) return null
        val wantedCountry = countryCodeOf(q.country)
        var cityCenter: GeoPlace? = null
        var cityAsked = false
        for (text in listOf(q.full(), q.short()).distinct()) {
            val found = find(text).filter { wantedCountry == null || it.countryCode == null || it.countryCode.equals(wantedCountry, true) }
            if (found.isEmpty()) continue
            if (q.city.isBlank()) {
                // Города нет: точку ставим, только если находка единственная.
                val byPostal = found.filter { samePostal(it, q) }
                (byPostal.singleOrNull() ?: found.singleOrNull())?.let { return it }
                continue
            }
            val inCity = found.filter { p -> p.names.any { mentions(it, q.city) } }
            if (inCity.isNotEmpty()) return inCity.firstOrNull { samePostal(it, q) } ?: inCity.first()
            // Название могло прийти на другом языке («Афины» / Αθήνα) — сверяем расстоянием до центра города.
            if (!cityAsked) {
                cityAsked = true
                cityCenter = find(q.cityOnly()).firstOrNull { wantedCountry == null || it.countryCode == null || it.countryCode.equals(wantedCountry, true) }
            }
            val center = cityCenter ?: continue
            val near = found.filter { distanceKm(it, center) <= CITY_RADIUS_KM }
            if (near.isNotEmpty()) return near.firstOrNull { samePostal(it, q) } ?: near.first()
        }
        return null
    }

    /** Блокирующий вызов — только с фонового потока. null — не найдено, нет сети или нет геокодера. */
    fun locate(context: Context, q: AddressQuery): GeoPlace? {
        if (q.isBlank || !Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        return resolve(q) { text ->
            try {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(text, MAX_RESULTS).orEmpty()
                    .filter { it.hasLatitude() && it.hasLongitude() }.map { it.toPlace() }
            } catch (e: Exception) { emptyList() }
        }
    }

    /** Адрес по точке, выбранной на карте (для пустых полей формы). Блокирующий вызов. */
    fun describe(context: Context, lat: Double, lng: Double): AddressQuery? {
        if (!Geocoder.isPresent()) return null
        return try {
            @Suppress("DEPRECATION")
            val a = Geocoder(context, Locale.getDefault()).getFromLocation(lat, lng, 1)?.firstOrNull() ?: return null
            AddressQuery(
                line = listOf(a.thoroughfare, a.subThoroughfare).filter { !it.isNullOrBlank() }.joinToString(" ")
                    .ifBlank { a.featureName.orEmpty() },
                district = a.subLocality.orEmpty(),
                city = a.locality ?: a.subAdminArea.orEmpty(),
                postalCode = a.postalCode.orEmpty(),
                country = a.countryName.orEmpty(),
            )
        } catch (e: Exception) { null }
    }

    private fun android.location.Address.toPlace() = GeoPlace(
        latitude, longitude, countryCode, postalCode,
        listOfNotNull(locality, subLocality, subAdminArea, adminArea) + (0..maxAddressLineIndex).mapNotNull { getAddressLine(it) },
    )

    private fun words(s: String) = foldAccents(s).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun foldAccents(s: String) = java.text.Normalizer.normalize(s.lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")

    /** Город целыми словами: «Рим» не совпадает с «Римини». */
    private fun mentions(name: String, city: String): Boolean {
        val c = words(city)
        return c.isNotEmpty() && words(name).windowed(c.size).any { it == c }
    }

    private fun samePostal(p: GeoPlace, q: AddressQuery): Boolean {
        fun n(s: String?) = s.orEmpty().filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT)
        return n(q.postalCode).isNotEmpty() && n(q.postalCode) == n(p.postalCode)
    }

    private val COUNTRY_CODES: Map<String, String> by lazy {
        val langs = listOf("en", "ru", "el", "es", "pt", "de", "fr").map { Locale(it) }
        buildMap {
            Locale.getISOCountries().forEach { code ->
                put(code.lowercase(Locale.ROOT), code)
                langs.forEach { l -> put(foldAccents(Locale("", code).getDisplayCountry(l)), code) }
            }
            putAll(mapOf("uk" to "GB", "usa" to "US", "сша" to "US", "рф" to "RU", "англия" to "GB", "england" to "GB",
                "hellas" to "GR", "оаэ" to "AE", "uae" to "AE"))
        }
    }

    internal fun countryCodeOf(name: String): String? =
        name.trim().takeIf { it.isNotEmpty() }?.let { COUNTRY_CODES[foldAccents(it)] }

    internal fun distanceKm(a: GeoPlace, b: GeoPlace): Double {
        val dLng = ((a.lng - b.lng + 540) % 360) - 180
        return hypot((a.lat - b.lat) * 111.2, dLng * 111.2 * cos(Math.toRadians((a.lat + b.lat) / 2)))
    }
}

/** Записать найденную точку: только координаты и только если текст адреса за время поиска не изменился. */
fun List<Address>.withGeocodedPoint(found: Address): List<Address> = map {
    if (it.id == found.id && it.toQuery() == found.toQuery()) it.copy(latitude = found.latitude, longitude = found.longitude) else it
}
