package io.github.phillhf.openrisk

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Höhenkacheln (Terrarium-PNG, AWS Open Data) für Schummerung und Höhenlinien.
 * Kacheln liegen unter files/dem/<z>/<x>/<y>.png. Ein kleiner Server auf 127.0.0.1 reicht sie an die Karte weiter:
 * erst aus dem Speicher des Geräts (offline), sonst aus dem Netz, wobei die Kachel gleich abgelegt wird.
 * Beim Herunterladen eines Kartengebiets werden die Kacheln des Gebiets (Zoom 4–11) mitgeladen.
 */
object Dem {
    private const val URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png"
    const val MAX_Z = 11
    private const val BUDGET = 4000

    private var dir: File? = null
    private var server: ServerSocket? = null
    @Volatile var port = 0
    private val pool = Executors.newFixedThreadPool(8)
    private val client by lazy {
        Http.client.newBuilder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }

    @Synchronized fun start(root: File) {
        if (server != null) return
        dir = File(root, "dem").apply { mkdirs() }
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        server = s; port = s.localPort
        Thread {
            while (true) {
                val c = try { s.accept() } catch (e: Exception) { break }
                pool.execute { serve(c) }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun serve(c: Socket) {
        c.use {
            try {
                c.soTimeout = 10_000
                val inp = c.getInputStream().bufferedReader()
                val line = inp.readLine() ?: return
                while (true) { val h = inp.readLine() ?: break; if (h.isEmpty()) break }
                val p = line.split(' ').getOrNull(1)?.removePrefix("/")?.removeSuffix(".png")?.split('/')?.mapNotNull { it.toIntOrNull() }
                val data = if (p != null && p.size == 3) tile(p[0], p[1], p[2]) else null
                val out = c.getOutputStream()
                if (data == null) out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                else {
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(data)
                }
                out.flush()
            } catch (e: Exception) { }
        }
    }

    /** Kachel aus dem Gerätespeicher, sonst aus dem Netz (und dann abgelegt); null, wenn beides nicht geht. */
    fun tile(z: Int, x: Int, y: Int): ByteArray? {
        val root = dir ?: return null
        val f = File(root, "$z/$x/$y.png")
        if (f.exists() && f.length() > 0) return try { f.readBytes() } catch (e: Exception) { null }
        return try {
            client.newCall(okhttp3.Request.Builder().url(URL.format(z, x, y)).header("User-Agent", "OpenRisk-Android (github.com/phillhf/openrisk)").build()).execute().use { r ->
                if (r.code != 200) return null
                val b = r.body!!.bytes()
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp")
                tmp.writeBytes(b)
                if (!tmp.renameTo(f)) tmp.delete()
                b
            }
        } catch (e: Exception) { null }
    }

    private fun has(z: Int, x: Int, y: Int) = dir?.let { File(it, "$z/$x/$y.png").let { f -> f.exists() && f.length() > 0 } } ?: false

    // ------------------------------------------------------------ Kachelplan eines Gebiets
    private fun tx(lon: Double, z: Int) = Math.floor((lon + 180) / 360 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    private fun ty(lat: Double, z: Int): Int {
        val r = Math.toRadians(lat.coerceIn(-85.05, 85.05))
        return Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    }
    private fun lonOf(x: Double, z: Int) = x / (1 shl z) * 360 - 180
    private fun latOf(y: Double, z: Int) = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y / (1 shl z)))))

    private fun inside(x: Double, y: Double, poly: Polygon): Boolean {
        var hit = false
        for (ring in poly) {
            var j = ring.size - 1
            for (i in ring.indices) {
                val a = ring[i]; val b = ring[j]
                if ((a[1] > y) != (b[1] > y) && x < (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]) + a[0]) hit = !hit
                j = i
            }
        }
        return hit
    }

    /** Umriss eines Kartenpakets aus dem PMTiles-Kopf: [west, süd, ost, nord]. */
    fun packBounds(f: File): DoubleArray? = try {
        java.io.RandomAccessFile(f, "r").use { r ->
            val b = ByteArray(16); r.seek(102); r.readFully(b)
            val bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            doubleArrayOf(bb.getInt(0) / 1e7, bb.getInt(4) / 1e7, bb.getInt(8) / 1e7, bb.getInt(12) / 1e7)
        }.takeIf { it[0] < it[2] && it[1] < it[3] }
    } catch (e: Exception) { null }

    /** Kacheln Zoom 4 bis 11 über dem Gebiet (innerhalb von bounds, falls gegeben); bei sehr großen Gebieten weniger Zoomstufen. */
    fun plan(polys: List<Polygon>, bounds: DoubleArray?): List<IntArray> {
        if (polys.isEmpty()) return emptyList()
        var w = polys.minOf { p -> p[0].minOf { it[0] } }; var e = polys.maxOf { p -> p[0].maxOf { it[0] } }
        var s = polys.minOf { p -> p[0].minOf { it[1] } }; var n = polys.maxOf { p -> p[0].maxOf { it[1] } }
        if (bounds != null) { w = maxOf(w, bounds[0]); s = maxOf(s, bounds[1]); e = minOf(e, bounds[2]); n = minOf(n, bounds[3]) }
        if (w >= e || s >= n) return emptyList()
        val all = ArrayList<IntArray>()
        for (z in 4..MAX_Z) {
            val x0 = tx(w, z); val x1 = tx(e, z); val y0 = ty(n, z); val y1 = ty(s, z)
            if (z > 8 && (x1 - x0 + 1L) * (y1 - y0 + 1L) > BUDGET * 6L) break
            val part = ArrayList<IntArray>()
            val seen = HashSet<Long>()
            fun add(x: Int, y: Int) { if (x in x0..x1 && y in y0..y1 && seen.add(x.toLong() shl 32 or y.toLong())) part += intArrayOf(z, x, y) }
            for (p in polys) for (pt in p[0]) add(tx(pt[0], z), ty(pt[1], z))
            for (x in x0..x1) for (y in y0..y1) {
                if (x.toLong() shl 32 or y.toLong() in seen) continue
                val lw = lonOf(x.toDouble(), z); val le = lonOf(x + 1.0, z); val ln = latOf(y.toDouble(), z); val ls = latOf(y + 1.0, z)
                val pts = arrayOf(lw to ln, le to ln, lw to ls, le to ls, (lw + le) / 2 to (ln + ls) / 2)
                if (polys.any { p -> pts.any { inside(it.first, it.second, p) } }) add(x, y)
            }
            if (z > 8 && all.size + part.size > BUDGET) break
            all += part
        }
        return all
    }

    /** Fehlende Kacheln laden; meldet (fertig, gesamt). Wirft, wenn Kacheln nicht zu bekommen waren. */
    fun fetchAll(tiles: List<IntArray>, report: (Int, Int) -> Unit) {
        val todo = tiles.filter { !has(it[0], it[1], it[2]) }
        val done = AtomicInteger(0); val failed = AtomicInteger(0)
        report(0, todo.size)
        val ex = Executors.newFixedThreadPool(6)
        try {
            val fs = todo.map { t -> ex.submit {
                if (failed.get() < 50) {
                    val ok = tile(t[0], t[1], t[2]) != null || tile(t[0], t[1], t[2]) != null
                    if (!ok) failed.incrementAndGet()
                }
                report(done.incrementAndGet(), todo.size)
            } }
            fs.forEach { it.get() }
        } finally { ex.shutdownNow() }
        if (failed.get() > 0) throw IllegalStateException("Gelände: ${failed.get()} Kacheln nicht erhalten")
    }
}
