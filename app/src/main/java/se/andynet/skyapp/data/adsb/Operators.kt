package se.andynet.skyapp.data.adsb

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import se.andynet.skyapp.data.Http
import java.io.File

/** An airline or other operator by its ICAO designator, from tar1090's operators.js. */
data class Operator(val name: String, val country: String?, val radioCallsign: String?)

/**
 * Airline names by ICAO designator (the first three letters of an airline callsign). tar1090
 * serves the list as `db-<version>/operators.js` (~6 000 entries, GPL-2.0-or-later). The folder
 * carries the database version (for browser caching), so it's worked out first: from
 * `version.json`, which tar1090's installer writes for this kind of use, or else from the
 * `databaseFolder` line in index.html. The list is kept on disk per folder, so it's downloaded
 * again only when tar1090's database changes.
 */
class Operators(private val dir: File) {

    /** The list for [baseUrl]: from disk when the folder is unchanged, else downloaded. Empty if there is none. */
    suspend fun load(baseUrl: String): Map<String, Operator> = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        val cacheDir = File(dir, "operators").apply { mkdirs() }
        val folder = runCatching { Http.getTextOrNull("$base/version.json")?.let(::folderFromVersion) }.getOrNull()
            ?: runCatching { databaseFolder(Http.getText("$base/")) }
                .onFailure { Log.w(TAG, "tar1090 database folder", it) }.getOrNull()
        if (folder == null) {
            // Offline or not a tar1090: the newest saved list, if any.
            return@withContext cacheDir.listFiles()?.maxByOrNull { it.lastModified() }?.let(::readCache).orEmpty()
        }
        val file = File(cacheDir, "%08x.json".format((base + "|" + folder).hashCode()))
        if (file.exists()) readCache(file)?.let { return@withContext it }
        try {
            val text = Http.getTextOrNull("$base/$folder/operators.js") ?: return@withContext emptyMap()
            val map = parse(text)
            cacheDir.listFiles()?.forEach { it.delete() }
            file.writeText(text)
            Log.i(TAG, "${map.size} operators from $folder")
            map
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "operators.js", e)
            emptyMap()
        }
    }

    private fun readCache(f: File): Map<String, Operator>? = runCatching { parse(f.readText()) }.getOrNull()

    companion object {
        private const val TAG = "Operators"
        private val FOLDER = Regex("""databaseFolder\s*=\s*["']([^"'/]+)["']""")

        /** `db-<databaseVersion>` from tar1090's version.json (`{"databaseVersion": "3.14.1727", …}`). */
        fun folderFromVersion(json: String): String? = runCatching {
            Http.json.parseToJsonElement(json).jsonObject.str("databaseVersion")
        }.getOrNull()?.takeIf { v -> v.isNotBlank() && v.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' } }
            ?.let { "db-$it" }

        /** tar1090's database folder from its index.html (`let databaseFolder = "db-…"`). */
        fun databaseFolder(indexHtml: String): String? = FOLDER.find(indexHtml)?.groupValues?.get(1)

        /** operators.js: `{"SAS": {"n": "Scandinavian Airlines System", "c": "Sweden", "r": "SCANDINAVIAN"}, …}`. */
        fun parse(text: String): Map<String, Operator> =
            Http.json.parseToJsonElement(text).jsonObject.mapNotNull { (code, v) ->
                val o = v as? JsonObject ?: return@mapNotNull null
                fun f(k: String) = o.str(k)?.trim()?.ifEmpty { null }
                val name = f("n") ?: return@mapNotNull null
                code.uppercase() to Operator(name, f("c"), f("r"))
            }.toMap()

        /**
         * The operator flying [callsign], with tar1090's rules: three letters and then not a
         * fourth (SAS1234 yes, SEABC no: that's a registration), not the registration itself,
         * and not a ground vehicle (category C*).
         */
        fun lookup(ops: Map<String, Operator>, callsign: String?, registration: String?, category: String?): Operator? {
            if (ops.isEmpty() || callsign == null) return null
            if (category?.startsWith("C") == true) return null
            val cs = callsign.filterNot { it.isWhitespace() }.uppercase()
            if (cs.length < 4) return null
            if (cs.take(4).all { it in 'A'..'Z' }) return null
            val prefix = cs.take(3)
            if (!prefix.all { it in 'A'..'Z' }) return null
            if (registration != null && registration.filterNot { it == '-' || it == '+' }.uppercase() == cs) return null
            return ops[prefix]
        }
    }
}
