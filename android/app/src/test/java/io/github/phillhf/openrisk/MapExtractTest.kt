package io.github.phillhf.openrisk

import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File

/** Netz-Test, nur auf Wunsch: OPENRISK_EXTRACT=<Zieldatei> schneidet Liechtenstein aus (Vergleich mit mapfetch.py). */
class MapExtractTest {
    @Test
    fun liechtenstein() {
        val out = System.getenv("OPENRISK_EXTRACT")
        assumeNotNull(out)
        val box = listOf(listOf(listOf(doubleArrayOf(9.47, 47.05), doubleArrayOf(9.64, 47.05), doubleArrayOf(9.64, 47.27), doubleArrayOf(9.47, 47.27), doubleArrayOf(9.47, 47.05))))
        MapExtract.extract(okhttp3.OkHttpClient(), box, File(out!!))
    }
}
