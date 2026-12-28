package com.blutheist.music.backend

import java.util.Locale
import java.util.TimeZone

/**
 * Market resolution (port of electron/market.ts) — which country's YouTube Music catalogue a cold-start user sees.
 * The market is a DEVICE property (region setting, then timezone, then "US"); the display language never decides it.
 */
object Market {
    const val DEFAULT = "US"

    /** Strict ISO-3166 alpha-2 (uppercase) or null. */
    fun normalizeCountry(value: String?): String? {
        val clean = value?.trim()?.uppercase() ?: return null
        return if (Regex("^[A-Z]{2}$").matches(clean)) clean else null
    }

    private val TZ_COUNTRY: Map<String, String> = mapOf(
        "asia/kolkata" to "IN", "asia/calcutta" to "IN", "asia/karachi" to "PK",
        "asia/dhaka" to "BD", "asia/colombo" to "LK", "asia/kathmandu" to "NP",
        "america/new_york" to "US", "america/detroit" to "US", "america/chicago" to "US",
        "america/denver" to "US", "america/phoenix" to "US", "america/los_angeles" to "US",
        "america/anchorage" to "US", "pacific/honolulu" to "US", "america/toronto" to "CA",
        "america/vancouver" to "CA", "america/winnipeg" to "CA", "america/halifax" to "CA",
        "america/mexico_city" to "MX", "america/guatemala" to "GT", "america/sao_paulo" to "BR",
        "america/bahia" to "BR", "america/fortaleza" to "BR", "america/bogota" to "CO",
        "america/lima" to "PE", "america/santiago" to "CL", "america/buenos_aires" to "AR",
        "america/montevideo" to "UY", "europe/london" to "GB", "europe/dublin" to "IE",
        "europe/paris" to "FR", "europe/madrid" to "ES", "europe/barcelona" to "ES",
        "europe/lisbon" to "PT", "europe/berlin" to "DE", "europe/munich" to "DE",
        "europe/rome" to "IT", "europe/milan" to "IT", "europe/amsterdam" to "NL",
        "europe/brussels" to "BE", "europe/vienna" to "AT", "europe/zurich" to "CH",
        "europe/prague" to "CZ", "europe/warsaw" to "PL", "europe/budapest" to "HU",
        "europe/bucharest" to "RO", "europe/athens" to "GR", "europe/stockholm" to "SE",
        "europe/oslo" to "NO", "europe/copenhagen" to "DK", "europe/helsinki" to "FI",
        "europe/moscow" to "RU", "europe/saint_petersburg" to "RU", "europe/kiev" to "UA",
        "europe/kyiv" to "UA", "europe/istanbul" to "TR", "europe/minsk" to "BY",
        "asia/tokyo" to "JP", "asia/seoul" to "KR", "asia/shanghai" to "CN",
        "asia/hong_kong" to "HK", "asia/taipei" to "TW", "asia/singapore" to "SG",
        "asia/kuala_lumpur" to "MY", "asia/manila" to "PH", "asia/jakarta" to "ID",
        "asia/bangkok" to "TH", "asia/ho_chi_minh" to "VN", "asia/hanoi" to "VN",
        "asia/dubai" to "AE", "asia/riyadh" to "SA", "asia/qatar" to "QA",
        "asia/kuwait" to "KW", "asia/jerusalem" to "IL", "asia/tel_aviv" to "IL",
        "asia/amman" to "JO", "asia/beirut" to "LB", "asia/tehran" to "IR",
        "africa/cairo" to "EG", "africa/lagos" to "NG", "africa/nairobi" to "KE",
        "africa/accra" to "GH", "africa/johannesburg" to "ZA", "africa/casablanca" to "MA",
        "australia/sydney" to "AU", "australia/melbourne" to "AU", "australia/brisbane" to "AU",
        "australia/perth" to "AU", "pacific/auckland" to "NZ",
    )

    fun timezoneToCountry(timeZone: String?): String? {
        val t = timeZone?.trim()?.lowercase() ?: return null
        return if (t.isEmpty()) null else TZ_COUNTRY[t]
    }

    /** Never null: region → timezone → "US". (The developer override of the desktop build is not carried over.) */
    fun resolve(osRegion: String?, timeZone: String?): String =
        normalizeCountry(osRegion) ?: timezoneToCountry(timeZone) ?: DEFAULT

    /** From this device's settings. */
    fun fromDevice(): String = resolve(Locale.getDefault().country, TimeZone.getDefault().id)

    /** InnerTube `hl`: the UI language only (2–3 letters), else "en". */
    fun displayLanguage(): String {
        // Java still reports the legacy codes for these three; YouTube wants the ISO ones.
        val base = when (val l = Locale.getDefault().language.lowercase()) { "in" -> "id"; "iw" -> "he"; "ji" -> "yi"; else -> l }
        return if (Regex("^[a-z]{2,3}$").matches(base)) base else "en"
    }
}
