package io.github.phillhf.openrisk

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.text.Normalizer

/** Ortssuche im Ortsverzeichnis (places.db aus dem Release "daten", dieselbe Datei wie am PC). */
object PlaceSearch {
    class Hit(val id: Long, val name: String, val region: String, val country: String, val lat: Double, val lon: Double, val population: Long, val kind: String)

    private val KINDS = mapOf("country" to "Land", "PPLC" to "Hauptstadt", "PPLA" to "Verwaltungssitz", "PPLA2" to "Kreisstadt", "PPLX" to "Ortsteil",
        "PPLL" to "Ortschaft", "PPLF" to "Hof", "LCTY" to "Flurname")

    fun file() = File(File(App.dir, "map").apply { mkdirs() }, "places.db")

    fun ready() = file().exists()

    fun download(onProgress: (Long, Long) -> Unit) = Http.download(Static.BASE + "places.db.gz", file(), unzip = true, onProgress = onProgress)

    /** Suchschlüssel: klein, ohne Akzente, ß -> ss (München, Munchen und muenchen finden dasselbe). */
    fun normalize(text: String): String {
        val t = Normalizer.normalize(text.lowercase().replace("ß", "ss"), Normalizer.Form.NFKD)
        return t.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.replace("-", " ").trim().split(Regex("\\s+")).joinToString(" ")
    }

    fun search(query: String, limit: Int = 12): List<Hit> {
        val key = normalize(query)
        if (key.isEmpty() || !ready()) return emptyList()
        val variants = setOf(key, key.replace("ae", "a").replace("oe", "o").replace("ue", "u"))
        val found = LinkedHashMap<Long, Pair<Triple<Int, Boolean, Long>, Hit>>()
        val db = SQLiteDatabase.openDatabase(file().path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            for (v in variants) {
                db.rawQuery("SELECT p.id, p.name, p.region, p.country, p.lat, p.lon, p.population, p.kind, MAX(n.key = ?) AS ex FROM names n JOIN places p ON p.id = n.place " +
                    "WHERE n.key >= ? AND n.key < ? GROUP BY p.id ORDER BY ex DESC, (p.kind = 'country') DESC, p.population DESC LIMIT ?",
                    arrayOf(v, v, v + "\uFFFF", (limit * 3).toString())).use { c ->
                    while (c.moveToNext()) {
                        val hit = Hit(c.getLong(0), c.getString(1), c.getString(2) ?: "", c.getString(3) ?: "", c.getDouble(4), c.getDouble(5), c.getLong(6), KINDS[c.getString(7)] ?: "")
                        val exact = c.getInt(8) == 1
                        val nm = normalize(hit.name)
                        val level = if (exact && variants.any { nm.startsWith(it) }) 0 else if (exact) 1 else 2
                        val rank = Triple(level, hit.kind != "Land", -hit.population)
                        val old = found[hit.id]
                        if (old == null || compare(rank, old.first) < 0) found[hit.id] = rank to hit
                    }
                }
            }
        } finally {
            db.close()
        }
        return found.values.sortedWith { a, b -> compare(a.first, b.first) }.take(limit).map { it.second }
    }

    private fun compare(a: Triple<Int, Boolean, Long>, b: Triple<Int, Boolean, Long>): Int =
        compareValuesBy(a, b, { it.first }, { it.second }, { it.third })
}
