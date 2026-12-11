package com.yulius.extstremio

import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class Meta(val name: String, val year: String?)

/**
 * Add-on yang mengutamakan kecepatan: cache judul + magnet permanen, daftar pencarian dipakai ulang
 * (semua episode satu serial), magnet diambil 6 sekaligus, dan dijawab begitu ada hasil.
 * Layer: 1 = semua, 2 = season pack / bundle.
 */
object Streams {
    private const val FRESH = 30 * 60 * 1000L
    private const val KEEP = 24 * 60 * 60 * 1000L
    /** Setelah segini, kirim bila sudah ada beberapa hasil. */
    private const val SOFT_MS = 2_000L
    /** Batas jawab. */
    private const val HARD_MS = 6_000L
    private val resolvePool = Executors.newFixedThreadPool(6)
    private val jobPool = Executors.newCachedThreadPool()
    private val allowed = setOf("movies", "tv", "anime")
    private val videoExt = Regex("\\.(mkv|mp4|avi|m4v|webm|mov|ts)$", RegexOption.IGNORE_CASE)

    private class Found(val at: Long, val rows: List<ExtResult>, val form: ExtMagnetForm?)
    private val searches = ConcurrentHashMap<String, Found>()
    private val searching = ConcurrentHashMap<String, FutureTask<Found>>()
    private val resolving = ConcurrentHashMap<String, FutureTask<Detail?>>()
    @Volatile private var fastFails = 0

    private class Job {
        @Volatile var l1: List<ExtResult> = emptyList()
        @Volatile var l2: List<ExtResult> = emptyList()
        val details = ConcurrentHashMap<String, Detail>()
        val errors: MutableList<ProviderError> = Collections.synchronizedList(ArrayList<ProviderError>())
        val done = CountDownLatch(1)
    }

    fun lookupMeta(type: String, id: String): Meta? {
        DiskCache.title("$type|$id")?.let { return Meta(it, null) }
        return try {
            val name = if (type == "anime") {
                val body = Http.plain("https://kitsu.io/api/edge/anime/$id") ?: return null
                val a = JSONObject(body).getJSONObject("data").getJSONObject("attributes")
                a.optString("canonicalTitle", "").ifEmpty { a.optJSONObject("titles")?.optString("en", "") ?: "" }
            } else {
                val body = Http.plain("https://v3-cinemeta.strem.io/meta/$type/$id.json") ?: return null
                JSONObject(body).getJSONObject("meta").optString("name", "")
            }
            if (name.isEmpty()) return null
            DiskCache.saveTitle("$type|$id", name)
            Meta(name, null)
        } catch (e: Exception) {
            null
        }
    }

    private fun fmt(b: Long?): String = when {
        b == null -> "?"
        b >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", b / 1e9)
        else -> String.format(Locale.US, "%.0f MB", b / 1e6)
    }

    private fun warning(): JSONObject = JSONObject().put("name", "Ext ⚠️")
        .put("title", "Perlu cek Cloudflare. Buka app HostExt, Ext Finder, Pengaturan, Cek Cloudflare.").put("externalUrl", Store.domain)

    private fun sources(magnet: String, hash: String): JSONArray {
        val a = JSONArray()
        for (t in Magnet.trackers(magnet).ifEmpty { Magnet.DEFAULT_TRACKERS }) a.put("tracker:$t")
        a.put("dht:$hash")
        return a
    }

    private fun stats(r: ExtResult) = "👤 ${r.seeders ?: 0}  💾 ${fmt(r.sizeBytes)}"
    private fun quality(r: ExtResult) = Filters.resolution(r.name) ?: "?"

    private fun stream(name: String, title: String, d: Detail, fileIdx: Int? = null, binge: String? = null): JSONObject {
        val o = JSONObject().put("name", name).put("title", title).put("description", title).put("infoHash", d.resolved.infoHash)
            .put("sources", sources(d.resolved.magnet, d.resolved.infoHash))
        if (fileIdx != null) o.put("fileIdx", fileIdx)
        if (binge != null) o.put("behaviorHints", JSONObject().put("bingeGroup", binge))
        return o
    }

    private fun wrap(arr: JSONArray): String = JSONObject().put("streams", arr).toString()

    private fun matchFile(files: List<FileEntry>, season: Int?, episode: Int?): FileEntry? {
        if (episode == null) return null
        val re = if (season != null) {
            Regex("s0*$season[ ._-]?e0*$episode(?!\\d)|\\b0*${season}x0*$episode(?!\\d)", RegexOption.IGNORE_CASE)
        } else {
            Regex(" - 0*$episode(?:v\\d)?(?![0-9])|\\bep?0*$episode\\b", RegexOption.IGNORE_CASE)
        }
        return files.firstOrNull { videoExt.containsMatchIn(it.path) && re.containsMatchIn(it.path) }
    }

    /** Satu pencarian per judul, walau diminta beberapa kali bersamaan. */
    private fun fetchSearch(key: String, name: String): FutureTask<Found> {
        val task = FutureTask<Found> {
            try {
                val start = System.currentTimeMillis()
                Live.log("Cari di ext.to: $name")
                val page = ExtProvider.searchPage(name, 50)
                Live.log("${page.first.size} hasil (${System.currentTimeMillis() - start} ms)")
                val found = Found(System.currentTimeMillis(), page.first, page.second)
                if (page.first.isNotEmpty()) searches[key] = found
                found
            } finally {
                searching.remove(key)
            }
        }
        val running = searching.putIfAbsent(key, task)
        if (running != null) return running
        jobPool.execute(task)
        return task
    }

    private fun search(name: String): Found {
        val key = Store.domain + "|" + name.lowercase()
        val old = searches[key]
        if (old != null) {
            val age = System.currentTimeMillis() - old.at
            if (age < FRESH) return old
            if (age < KEEP) {
                // pakai yang lama dulu, segarkan di belakang
                fetchSearch(key, name)
                return old
            }
        }
        try {
            return fetchSearch(key, name).get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun resolve(r: ExtResult, needFiles: Boolean, form: ExtMagnetForm?, errors: MutableList<ProviderError>): FutureTask<Detail?> {
        val key = "${Store.domain}|${r.id}"
        val flight = "$key|$needFiles"
        val task = FutureTask<Detail?> {
            try {
                fetchDetail(key, r, needFiles, form)
            } catch (e: ProviderError) {
                errors.add(e)
                Live.log("GAGAL ${e.message}  ${r.name}")
                null
            } catch (e: Exception) {
                Live.log("GAGAL ${e.message}  ${r.name}")
                null
            } finally {
                resolving.remove(flight)
            }
        }
        val running = resolving.putIfAbsent(flight, task)
        if (running != null) return running
        resolvePool.execute(task)
        return task
    }

    private fun fetchDetail(key: String, r: ExtResult, needFiles: Boolean, form: ExtMagnetForm?): Detail {
        val start = System.currentTimeMillis()
        if (!needFiles && form != null && fastFails < 3) {
            try {
                val d = Detail(ExtProvider.resolveFast(r, form), emptyList())
                fastFails = 0
                DiskCache.saveDetail(key, d, false)
                Live.log("OK cepat ${System.currentTimeMillis() - start} ms  ${r.name}")
                return d
            } catch (e: Exception) {
                fastFails++
                Live.log("Jalur cepat gagal (${e.message}), pakai halaman detail")
            }
        }
        val d = ExtProvider.resolveWithFiles(r)
        DiskCache.saveDetail(key, d, true)
        Live.log("OK ${System.currentTimeMillis() - start} ms  ${r.name}")
        return d
    }

    fun forId(type: String, rawId: String): String {
        val start = System.currentTimeMillis()
        Live.log("Stremio minta $type $rawId")
        val parts = rawId.split(":")
        val kitsu = rawId.startsWith("kitsu:")
        val season = if (kitsu) null else parts.getOrNull(1)?.toIntOrNull()
        val episode = parts.getOrNull(2)?.toIntOrNull()
        val job = Job()
        jobPool.execute {
            try {
                work(job, type, rawId, episode)
            } catch (e: ProviderError) {
                job.errors.add(e)
                Live.log("Pencarian gagal: ${e.message}")
            } catch (e: Throwable) {
                Live.log("Gagal: ${e.message}")
            } finally {
                job.done.countDown()
            }
        }

        var finished = false
        while (!finished) {
            finished = job.done.await(50, TimeUnit.MILLISECONDS)
            val waited = System.currentTimeMillis() - start
            if (waited >= HARD_MS || (waited >= SOFT_MS && job.details.size >= 3)) break
        }
        val out = build(job, season, episode)
        if (!finished) {
            val total = (job.l1 + job.l2).distinctBy { it.id }.size
            val state = if (total == 0) "masih mencari" else "${job.details.size}/$total siap"
            out.put(JSONObject().put("name", "Ext ⏳").put("title", "$state, buka ulang judul ini untuk sisanya")
                .put("externalUrl", Store.domain))
        } else if (out.length() == 0 && job.errors.any { it.kind == "challenge" || it.kind == "blocked" }) {
            out.put(warning())
        }
        Live.log("Kirim ${out.length()} baris dalam ${System.currentTimeMillis() - start} ms")
        return wrap(out)
    }

    private fun work(job: Job, type: String, rawId: String, episode: Int?) {
        val parts = rawId.split(":")
        val kitsu = rawId.startsWith("kitsu:")
        val metaId = if (kitsu) (parts.getOrNull(1) ?: return) else parts[0]
        val meta = lookupMeta(if (type == "anime" && !kitsu) "series" else type, metaId)
        if (meta == null) {
            Live.log("Judul tidak ditemukan untuk $metaId")
            return
        }
        // the search is the title only: no year, no season/episode, no IMDb id
        val result = search(meta.name)
        val found = result.rows
            .filter { it.category == null || it.category in allowed }
            .filter { Filters.pass(it.name, if (it.pack) null else it.sizeBytes) }
            .sortedByDescending { it.seeders ?: 0 }
        val layers = Store.layers
        val n = Store.maxResults
        job.l1 = if ("1" in layers) (if ("2" in layers) found.filter { !it.pack } else found).take(n) else emptyList()
        job.l2 = if ("2" in layers) found.filter { it.pack }.take(n) else emptyList()

        // yang seeder-nya terbanyak diambil lebih dulu
        val order = (job.l1 + job.l2).distinctBy { it.id }.sortedByDescending { it.seeders ?: 0 }
        val waiting = ArrayList<Pair<String, Future<Detail?>>>()
        for (r in order) {
            val needFiles = r.pack && episode != null
            val saved = DiskCache.detail("${Store.domain}|${r.id}")
            if (saved != null && (!needFiles || saved.second)) job.details[r.id] = saved.first
            else waiting.add(Pair(r.id, resolve(r, needFiles, result.form, job.errors)))
        }
        // masukkan ke job sesuai urutan selesai, bukan urutan antre
        while (waiting.isNotEmpty()) {
            val it = waiting.iterator()
            while (it.hasNext()) {
                val (id, f) = it.next()
                if (f.isDone) {
                    f.get()?.let { d -> job.details[id] = d }
                    it.remove()
                }
            }
            if (waiting.isNotEmpty()) Thread.sleep(40)
        }
    }

    private fun build(job: Job, season: Int?, episode: Int?): JSONArray {
        val out = JSONArray()
        val seen = HashSet<String>()
        for (r in job.l1) {
            val d = job.details[r.id] ?: continue
            if (!seen.add("1|" + d.resolved.infoHash)) continue
            out.put(stream("Ext\n${quality(r)}", "${r.name}\n${stats(r)}  ⚙️ ${r.sub.ifEmpty { r.category ?: "Ext" }}", d))
        }
        for (r in job.l2) {
            val d = job.details[r.id] ?: continue
            if (!seen.add("2|" + d.resolved.infoHash)) continue
            val f = matchFile(d.files, season, episode)
            val title = if (f != null) "📦 ${r.name}\n   └─ ${f.path.substringAfterLast('/')} (${fmt(f.sizeBytes)})\n${stats(r)}"
            else "📦 ${r.name}\n${stats(r)}  ⚙️ Season Pack"
            out.put(stream("Ext 📦\n${quality(r)}", title, d, f?.index, "ext-pack-" + d.resolved.infoHash))
        }
        return out
    }
}
