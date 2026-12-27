package com.azan.prayer.location

import com.azan.prayer.prayer.CalculationMethod
import java.io.Reader
import java.text.Normalizer
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class City(
    val name: String,
    val asciiName: String,
    val arabicName: String,
    val countryCode: String,
    val region: String,
    val latitude: Double,
    val longitude: Double,
) {
    fun countryName(locale: Locale = Locale.getDefault()): String =
        Locale("", countryCode).getDisplayCountry(locale).ifBlank { countryCode }

    /** "Cairo, Egypt", or "القاهرة، مصر" when [locale] is Arabic and an Arabic name is known. */
    fun localName(locale: Locale): String {
        val arabic = locale.language == "ar"
        val city = if (arabic && arabicName.isNotBlank()) arabicName else name
        return city + (if (arabic) "، " else ", ") + countryName(locale)
    }

    /** "Alexandria, Virginia, United States" */
    fun displayName(locale: Locale = Locale.getDefault()): String =
        listOf(name, region, countryName(locale)).filter { it.isNotBlank() }.joinToString(", ")
}

/** Offline search over the bundled GeoNames city list (every city with 15,000+ people). */
class CitySearch(private val cities: List<City>) {
    private val keys: List<List<String>> = cities.map { c ->
        listOf(c.name, c.asciiName, c.arabicName).filter { it.isNotBlank() }.map(::normalize).distinct()
    }

    /**
     * Best matches first: exact, then prefix, then word prefix, then substring; larger cities first within each.
     * [checkActive] is called regularly and may throw to abandon a search that is no longer wanted.
     */
    fun search(query: String, limit: Int = 30, checkActive: () -> Unit = {}): List<City> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val ranked = ArrayList<Pair<Int, Int>>()
        for (i in cities.indices) {
            if (i % 1024 == 0) checkActive()
            val rank = keys[i].minOf { rank(it, q) }
            if (rank < NO_MATCH) ranked += rank to i
        }
        // The list is sorted by population, so a stable sort keeps big cities first within a rank.
        return ranked.sortedBy { it.first }.take(limit).map { cities[it.second] }
    }

    /** Closest city to a point, e.g. to name a GPS fix without internet. Null if none within [maxKm]. */
    fun nearest(latitude: Double, longitude: Double, maxKm: Double = 50.0): City? {
        val best = cities.minByOrNull { distanceKm(latitude, longitude, it.latitude, it.longitude) } ?: return null
        return best.takeIf { distanceKm(latitude, longitude, it.latitude, it.longitude) <= maxKm }
    }

    private fun rank(key: String, q: String): Int = when {
        key == q -> 0
        key.startsWith(q) -> 1
        else -> rankInside(key, q)
    }

    private fun rankInside(key: String, q: String): Int {
        var at = key.indexOf(q)
        if (at < 0) return NO_MATCH
        while (at >= 0) {
            if (at > 0 && (key[at - 1] == ' ' || key[at - 1] == '-')) return 2
            at = key.indexOf(q, at + 1)
        }
        return 3
    }

    companion object {
        private const val NO_MATCH = 99

        // Compiled once: normalize runs on every name in the list, and compiling is slow on Android.
        private val MARKS = Regex("\\p{Mn}+")
        private val SPACES = Regex("\\s+")
        private val ARTICLE = Regex("^((al|el)[ -]|ال)(?=\\S{3,})")

        fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLng = Math.toRadians(lng2 - lng1)
            val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
            return 6371.0 * 2 * asin(sqrt(a))
        }

        fun parse(reader: Reader): List<City> = reader.buffered().lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val c = line.split('\t')
                if (c.size < 7) return@mapNotNull null
                City(
                    name = c[0],
                    asciiName = c[1].ifBlank { c[0] },
                    arabicName = c[2],
                    countryCode = c[3],
                    region = c[4],
                    latitude = c[5].toDoubleOrNull() ?: return@mapNotNull null,
                    longitude = c[6].toDoubleOrNull() ?: return@mapNotNull null,
                )
            }
            .toList()

        /** Lowercase, no Latin accents, no Arabic diacritics, and unified Arabic letter variants. */
        fun normalize(s: String): String {
            val lower = s.trim().lowercase(Locale.ROOT)
            // Plain ASCII has no accents or Arabic harakat to remove.
            val stripped = if (lower.all { it.code < 128 }) lower else Normalizer.normalize(lower, Normalizer.Form.NFD).replace(MARKS, "")
            val sb = StringBuilder(stripped.length)
            for (ch in stripped) {
                sb.append(
                    when (ch) {
                        'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                        'ة' -> 'ه'
                        'ى' -> 'ي'
                        'ـ' -> continue
                        '\'', 'ʼ', '’', '`' -> continue
                        else -> ch
                    },
                )
            }
            var result = sb.toString().replace(SPACES, " ")
            // "El Mansoura", "al-mansura" and "Mansoura" should all find the city.
            result = result.replace(ARTICLE, "")
            return result
        }

        /** The usual calculation authority for a country, where there is a clear one. */
        fun methodForCountry(countryCode: String): CalculationMethod? = when (countryCode) {
            "EG", "SD", "LY", "SY", "LB", "IQ", "PS" -> CalculationMethod.EGYPT
            "SA", "YE" -> CalculationMethod.UMM_AL_QURA
            "AE", "BH", "OM" -> CalculationMethod.DUBAI
            "KW" -> CalculationMethod.KUWAIT
            "QA" -> CalculationMethod.QATAR
            "JO" -> CalculationMethod.JORDAN
            "TR" -> CalculationMethod.TURKEY
            "IR" -> CalculationMethod.TEHRAN
            "MA" -> CalculationMethod.MOROCCO
            "DZ" -> CalculationMethod.ALGERIA
            "TN" -> CalculationMethod.TUNISIA
            "MY" -> CalculationMethod.JAKIM
            "ID" -> CalculationMethod.KEMENAG
            "SG", "BN" -> CalculationMethod.SINGAPORE
            "PK", "IN", "BD", "AF" -> CalculationMethod.KARACHI
            "US", "CA" -> CalculationMethod.ISNA
            "GB" -> CalculationMethod.MOONSIGHTING
            "FR" -> CalculationMethod.FRANCE
            "RU" -> CalculationMethod.RUSSIA
            else -> null
        }
    }
}
