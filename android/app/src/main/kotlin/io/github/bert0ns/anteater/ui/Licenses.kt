package io.github.bert0ns.anteater.ui

import android.content.Context
import org.json.JSONObject

enum class NoticeKind { MODEL, LIBRARY, FONT }

/** One third-party model, library or font notice loaded from the bundled `licenses.json` asset. */
data class LicenseNotice(
    val id: String,
    val name: String,
    val detail: String,
    val kind: NoticeKind,
    val licenseName: String,
    val licenseText: String,
)

internal object Licenses {
    const val ASSET_PATH = "licenses.json"

    @Volatile
    private var cached: List<LicenseNotice>? = null

    fun cachedOrNull(): List<LicenseNotice>? = cached

    fun load(context: Context): List<LicenseNotice> = cached ?: context.assets.open(ASSET_PATH).bufferedReader().use { parse(it.readText()) }.also { cached = it }

    internal fun parse(jsonString: String): List<LicenseNotice> {
        val root = JSONObject(jsonString)
        val licensesJson = root.getJSONObject("licenses")
        val licenses = buildMap {
            for (key in licensesJson.keys()) {
                val obj = licensesJson.getJSONObject(key)
                put(key, obj.getString("name") to obj.getString("text"))
            }
        }
        val entries = root.getJSONArray("entries")
        return List(entries.length()) { index ->
            val obj = entries.getJSONObject(index)
            val licenseKey = obj.getString("license")
            val (licenseName, licenseText) = licenses[licenseKey] ?: error("Unknown license key $licenseKey")
            LicenseNotice(
                id = obj.getString("id"),
                name = obj.getString("name"),
                detail = obj.getString("detail"),
                kind = when (obj.getString("kind")) {
                    "model" -> NoticeKind.MODEL
                    "library" -> NoticeKind.LIBRARY
                    "font" -> NoticeKind.FONT
                    else -> error("Unknown notice kind ${obj.getString("kind")}")
                },
                licenseName = licenseName,
                licenseText = licenseText,
            )
        }
    }
}
