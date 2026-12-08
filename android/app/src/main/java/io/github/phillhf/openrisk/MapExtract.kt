package io.github.phillhf.openrisk

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.math.tan

/** Polygon = Ringe (erster außen), Ring = Punkte [lon, lat]. */
typealias Polygon = List<List<DoubleArray>>

/**
 * Schneidet ein Land direkt aus der Weltdatei von Protomaps (PMTiles) heraus, wie openrisk/mapfetch.py:
 * nur die nötigen Verzeichnisse und Kacheln werden per Range-Anfrage geladen. Ein abgebrochener Download
 * wird beim nächsten Versuch fortgesetzt.
 */
object MapExtract {
    private const val BUILDS = "https://build-metadata.protomaps.dev/builds.json"
    private const val BASE = "https://build.protomaps.com/"
    private const val PROBE = 10
    private const val CHUNK = 8L shl 20
    private const val GAP = 64L shl 10
    private const val THREADS = 6

    /** Wachsende Liste von Verzeichniseinträgen ohne Objekte je Eintrag (Millionen Kacheln). */
    private class Dir {
        var ids = LongArray(1024)
        var offs = LongArray(1024)
        var lens = IntArray(1024)
        var runs = IntArray(1024)
        var size = 0
        fun add(id: Long, off: Long, len: Int, run: Int) {
            if (size == ids.size) {
                val n = size + size / 2
                ids = ids.copyOf(n); offs = offs.copyOf(n); lens = lens.copyOf(n); runs = runs.copyOf(n)
            }
            ids[size] = id; offs[size] = off; lens[size] = len; runs[size] = run; size++
        }
    }

    fun tileId(z: Int, x: Int, y: Int): Long {
        var d = ((1L shl (z * 2)) - 1) / 3
        var tx = x.toLong()
        var ty = y.toLong()
        for (a in z - 1 downTo 0) {
            val s = 1L shl a
            val rx = if (tx and s != 0L) 1L else 0L
            val ry = if (ty and s != 0L) 1L else 0L
            d += s * s * ((3 * rx) xor ry)
            if (ry == 0L) {
                if (rx == 1L) { tx = s - 1 - tx; ty = s - 1 - ty }
                val t = tx; tx = ty; ty = t
            }
        }
        return d
    }

    private fun tileX(lon: Double, z: Int) = ((lon + 180) / 360 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    private fun tileY(lat: Double, z: Int): Int {
        val r = lat.coerceIn(-85.05, 85.05) * PI / 180
        return ((1 - asinh(tan(r)) / PI) / 2 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    }
    private fun latOf(ty: Int, z: Int) = atan(sinh(PI * (1 - 2.0 * ty / (1 shl z)))) * 180 / PI

    private fun inside(x: Double, y: Double, poly: Polygon): Boolean {
        var hit = false
        for (ring in poly) {
            var j = ring.size - 1
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[j]
                if ((a[1] > y) != (b[1] > y) && x < (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]) + a[0]) hit = !hit
                j = i
            }
        }
        return hit
    }

    /** Gewünschte Kachel-IDs als aufsteigende, getrennte Bereiche [start0, ende0, start1, ende1, …]. */
    fun wanted(polygons: List<Polygon>, maxZoom: Int): LongArray {
        val covered = HashSet<Int>()
        for (poly in polygons) {
            val outer = poly[0]
            for (p in outer) covered += tileX(p[0], PROBE) * 1024 + tileY(p[1], PROBE)
            val n = 1 shl PROBE
            for (x in tileX(outer.minOf { it[0] }, PROBE)..tileX(outer.maxOf { it[0] }, PROBE)) {
                val w = x * 360.0 / n - 180
                val e = (x + 1) * 360.0 / n - 180
                for (y in tileY(outer.maxOf { it[1] }, PROBE)..tileY(outer.minOf { it[1] }, PROBE)) {
                    val key = x * 1024 + y
                    if (key in covered) continue
                    val top = latOf(y, PROBE)
                    val bottom = latOf(y + 1, PROBE)
                    if (inside((w + e) / 2, (top + bottom) / 2, poly) || inside(w, bottom, poly) || inside(w, top, poly) ||
                        inside(e, bottom, poly) || inside(e, top, poly)) covered += key
                }
            }
        }
        var out = LongArray(4096)
        var size = 0
        for (z in 0..maxZoom) {
            val shift = maxOf(PROBE - z, 0)
            val level = minOf(z, PROBE)
            val ids = covered.map { tileId(level, (it / 1024) shr shift, (it % 1024) shr shift) }.toHashSet().toLongArray()
            ids.sort()
            // Unterhalb der Probestufe liegen die Nachfahren einer Kachel lückenlos hintereinander
            val factor = if (z > PROBE) 1L shl (2 * (z - PROBE)) else 1L
            val base = ((1L shl (z * 2)) - 1) / 3
            val levelBase = ((1L shl (level * 2)) - 1) / 3
            for (id in ids) {
                val start = base + (id - levelBase) * factor
                if (size > 0 && out[size - 1] == start) out[size - 1] = start + factor
                else {
                    if (size + 2 > out.size) out = out.copyOf(out.size * 2)
                    out[size++] = start
                    out[size++] = start + factor
                }
            }
        }
        return out.copyOf(size)
    }

    /** Index des ersten Bereichs (als Position im Feld), der hinter id endet. */
    private fun firstRange(w: LongArray, id: Long): Int {
        var lo = 0
        var hi = w.size / 2
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (w[mid * 2 + 1] <= id) lo = mid + 1 else hi = mid
        }
        return lo * 2
    }

    private fun overlaps(w: LongArray, from: Long, to: Long): Boolean {
        val i = firstRange(w, from)
        return i < w.size && w[i] < to
    }

    private fun fetch(client: OkHttpClient, url: String, start: Long, length: Long): ByteArray {
        var last: IOException? = null
        repeat(6) { attempt ->
            try {
                val req = Request.Builder().url(url).header("User-Agent", "OpenRisk-Android")
                    .header("Range", "bytes=$start-${start + length - 1}").build()
                client.newCall(req).execute().use { r ->
                    if (r.code != 206) throw IOException("Kartenserver: HTTP ${r.code}")
                    val data = r.body!!.bytes()
                    if (data.size.toLong() != length) throw IOException("Download unvollständig")
                    return data
                }
            } catch (e: IOException) {
                last = e
                Thread.sleep(2_000L * (attempt + 1))
            }
        }
        throw last!!
    }

    private fun gunzip(data: ByteArray) = GZIPInputStream(data.inputStream()).use { it.readBytes() }
    private fun gzip(data: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(data) } }.toByteArray()

    private fun parse(compressed: ByteArray): Dir {
        val b = gunzip(compressed)
        var pos = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val c = b[pos++].toInt()
                result = result or ((c and 127).toLong() shl shift)
                if (c >= 0) return result
                shift += 7
            }
        }
        val n = varint().toInt()
        val d = Dir()
        var id = 0L
        repeat(n) { id += varint(); d.add(id, 0, 0, 0) }
        for (i in 0 until n) d.runs[i] = varint().toInt()
        for (i in 0 until n) d.lens[i] = varint().toInt()
        for (i in 0 until n) {
            val v = varint()
            d.offs[i] = if (v == 0L && i > 0) d.offs[i - 1] + d.lens[i - 1] else v - 1
        }
        return d
    }

    private fun serialize(d: Dir, lo: Int, hi: Int): ByteArray {
        val o = ByteArrayOutputStream()
        fun varint(value: Long) {
            var v = value
            while (v >= 128) { o.write((v.toInt() and 127) or 128); v = v ushr 7 }
            o.write(v.toInt())
        }
        varint((hi - lo).toLong())
        var last = 0L
        for (i in lo until hi) { varint(d.ids[i] - last); last = d.ids[i] }
        for (i in lo until hi) varint(d.runs[i].toLong())
        for (i in lo until hi) varint(d.lens[i].toLong())
        for (i in lo until hi) varint(if (i > lo && d.offs[i] == d.offs[i - 1] + d.lens[i - 1]) 0 else d.offs[i] + 1)
        return gzip(o.toByteArray())
    }

    /** Wurzel- und Blattverzeichnisse; Kopf und Wurzel müssen in die ersten 16 KiB passen. */
    private fun build(d: Dir): Pair<ByteArray, ByteArray> {
        val budget = 16384 - 127
        val flat = serialize(d, 0, d.size)
        if (flat.size <= budget) return flat to ByteArray(0)
        var leafSize = 4096
        while (true) {
            val pointers = Dir()
            val leaves = ByteArrayOutputStream()
            var lo = 0
            while (lo < d.size) {
                val leaf = serialize(d, lo, minOf(lo + leafSize, d.size))
                pointers.add(d.ids[lo], leaves.size().toLong(), leaf.size, 0)
                leaves.write(leaf)
                lo += leafSize
            }
            val root = serialize(pointers, 0, pointers.size)
            if (root.size <= budget) return root to leaves.toByteArray()
            leafSize *= 2
        }
    }

    fun extract(client: OkHttpClient, polygons: List<Polygon>, dest: File, maxZoom: Int = 15,
                say: (String) -> Unit = {}, progress: (Long, Long) -> Unit = { _, _ -> }) {
        val tmp = File(dest.path + ".dl")
        val note = File(dest.path + ".src")
        val pool = Executors.newFixedThreadPool(THREADS)
        try {
            // Fortsetzen nur mit demselben Stand der Weltdatei; Protomaps hält alte Stände nur einige Tage vor
            var url = if (tmp.exists() && note.exists()) note.readText() else ""
            var head: ByteArray? = if (url.isEmpty()) null else try { fetch(client, url, 0, 16384) } catch (e: IOException) { null }
            if (head == null) {
                tmp.delete()
                val list = client.newCall(Request.Builder().url(BUILDS).build()).execute().use {
                    if (it.code != 200) throw IOException("Kartenserver: HTTP ${it.code}")
                    it.body!!.string()
                }
                url = BASE + (Regex("\"key\"\\s*:\\s*\"([^\"]+)\"").findAll(list).map { it.groupValues[1] }.maxOrNull()
                    ?: throw IOException("Kein Kartenstand gefunden"))
                head = fetch(client, url, 0, 16384)
                note.writeText(url)
            }
            val h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            if (String(head, 0, 7) != "PMTiles" || h.get(96).toInt() != 1 || h.get(97).toInt() != 2)
                throw IOException("Unbekanntes Format der Weltdatei")
            val rootOff = h.getLong(8)
            val rootLen = h.getLong(16)
            val leafOff = h.getLong(40)
            val dataOff = h.getLong(56)
            val zoom = minOf(maxZoom, h.get(101).toInt())

            say("Gebiet wird bestimmt …")
            val want = wanted(polygons, zoom)
            say("Verzeichnis wird gelesen …")
            val src = Dir()
            fun walk(d: Dir, bound: Long) {
                val leaves = ArrayList<Pair<Int, Long>>()
                for (i in 0 until d.size) {
                    if (d.runs[i] == 0) {
                        val end = if (i + 1 < d.size) d.ids[i + 1] else bound
                        if (overlaps(want, d.ids[i], end)) leaves += i to end
                    }
                }
                // in Fenstern laden, damit die Reihenfolge stimmt und wenig Speicher belegt wird
                for (group in leaves.chunked(THREADS * 4)) {
                    val jobs = group.map { (i, _) -> pool.submit<Dir> { parse(fetch(client, url, leafOff + d.offs[i], d.lens[i].toLong())) } }
                    group.forEachIndexed { k, (_, end) -> walk(jobs[k].get(), end) }
                }
                for (i in 0 until d.size) {
                    if (d.runs[i] == 0) continue
                    val first = d.ids[i]
                    val end = first + d.runs[i]
                    var r = firstRange(want, first)
                    while (r < want.size && want[r] < end) {
                        val a = maxOf(first, want[r])
                        val b = minOf(end, want[r + 1])
                        val last = src.size - 1
                        if (last >= 0 && src.ids[last] + src.runs[last] == a && src.offs[last] == d.offs[i]) src.runs[last] += (b - a).toInt()
                        else src.add(a, d.offs[i], d.lens[i], (b - a).toInt())
                        r += 2
                    }
                }
            }
            walk(parse(head.copyOfRange(rootOff.toInt(), (rootOff + rootLen).toInt())), Long.MAX_VALUE)
            if (src.size == 0) throw IOException("Keine Kartendaten für dieses Gebiet")

            // Jeden Kachelinhalt nur einmal speichern
            val sorted = src.offs.copyOf(src.size).apply { sort() }
            var count = 0
            for (v in sorted) if (count == 0 || sorted[count - 1] != v) sorted[count++] = v
            val blobOff = sorted.copyOf(count)
            val blobLen = IntArray(count)
            for (i in 0 until src.size) blobLen[blobOff.binarySearch(src.offs[i])] = src.lens[i]
            val newOff = LongArray(count)
            var total = 0L
            for (i in 0 until count) { newOff[i] = total; total += blobLen[i] }

            val out = Dir()
            var addressed = 0L
            for (i in 0 until src.size) {
                out.add(src.ids[i], newOff[blobOff.binarySearch(src.offs[i])], src.lens[i], src.runs[i])
                addressed += src.runs[i]
            }
            val (rootBytes, leafBytes) = build(out)
            val meta = fetch(client, url, h.getLong(24), h.getLong(32))

            val header = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
            header.put("PMTiles".toByteArray()).put(3)
            var at = 127L
            header.putLong(at).putLong(rootBytes.size.toLong()); at += rootBytes.size
            header.putLong(at).putLong(meta.size.toLong()); at += meta.size
            header.putLong(at).putLong(leafBytes.size.toLong()); at += leafBytes.size
            header.putLong(at).putLong(total)
            header.putLong(addressed).putLong(out.size.toLong()).putLong(count.toLong())
            header.put(1).put(2).put(h.get(98)).put(h.get(99)).put(0).put(zoom.toByte())
            val lons = polygons.flatMap { p -> p[0].map { it[0] } }
            val lats = polygons.flatMap { p -> p[0].map { it[1] } }
            fun e7(v: Double) = (v * 1e7).toInt()
            header.putInt(e7(lons.min())).putInt(e7(lats.min())).putInt(e7(lons.max())).putInt(e7(lats.max()))
            header.put(minOf(h.get(118).toInt(), zoom).toByte())
            header.putInt(e7((lons.min() + lons.max()) / 2)).putInt(e7((lats.min() + lats.max()) / 2))

            val prefix = at
            var done = 0L
            var from = 0
            // Schon geladenen Teil behalten: nur an einer Kachelgrenze weitermachen
            if (tmp.length() > prefix) {
                val have = tmp.length() - prefix
                while (from < count && done + blobLen[from] <= have) done += blobLen[from++]
                java.io.RandomAccessFile(tmp, "rw").use { it.setLength(prefix + done) }
            }
            val need = total - done
            val free = dest.absoluteFile.parentFile!!.usableSpace
            if (free < need + 200_000_000L)
                throw IOException("Zu wenig Speicherplatz: ${need / 100_000_000 / 10.0} GB nötig, ${free / 100_000_000 / 10.0} GB frei")
            if (from == 0) tmp.outputStream().use { it.write(header.array()); it.write(rootBytes); it.write(meta); it.write(leafBytes) }
            say("")
            progress(done, total)

            FileOutputStream(tmp, true).use { file ->
                class Chunk(val start: Long, val a: Int, val b: Int, val job: Future<ByteArray>)
                val pending = ArrayDeque<Chunk>()
                var next = from
                while (true) {
                    while (pending.size < THREADS + 2 && next < count) {
                        // benachbarte Kacheln zu einer großen Anfrage bündeln
                        val a = next
                        val start = blobOff[a]
                        var end = start + blobLen[a]
                        next++
                        while (next < count && blobOff[next] - end <= GAP && blobOff[next] + blobLen[next] - start <= CHUNK) {
                            end = blobOff[next] + blobLen[next]
                            next++
                        }
                        val length = end - start
                        pending.add(Chunk(start, a, next, pool.submit<ByteArray> { fetch(client, url, dataOff + start, length) }))
                    }
                    val c = pending.removeFirstOrNull() ?: break
                    val data = c.job.get()
                    for (i in c.a until c.b) {
                        file.write(data, (blobOff[i] - c.start).toInt(), blobLen[i])
                        done += blobLen[i]
                    }
                    progress(done, total)
                }
            }
            dest.delete()
            if (!tmp.renameTo(dest)) throw IOException("Datei konnte nicht gespeichert werden")
            note.delete()
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        } finally {
            pool.shutdownNow()
        }
    }
}
