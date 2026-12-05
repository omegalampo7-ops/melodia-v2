package com.melodia

import com.melodia.dsp.Analyzer
import com.melodia.dsp.TrackFeatures
import com.melodia.dsp.WavCodec
import com.melodia.net.AudioScore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The proof table for the scoring change: the same fixed set of well-known tracks, ranked once by
 * the old metadata formula (artist, album, genre, bpm, year) and once by the audio alone.
 *
 * The audio is real music (Deezer's public 30-second previews of the listed tracks), decoded to
 * mono 22.05 kHz. The files are not in the repo, so the test skips unless they are present:
 *   -Dmelodia.table.dir=/path   with songs.json + wav/<artist>__<title>.wav
 *
 * It is a report, not an assertion: it prints and never fails on taste.
 */
class ScoreTableTest {

    private data class Song(
        val file: String,
        val artist: String,
        val title: String,
        val bpm: Int,
        val year: Int,
        val albumId: Long,
        val artistId: Long,
        val genres: List<String>
    )

    private fun dir(): File = File(System.getProperty("melodia.table.dir") ?: "/tmp/table")

    private fun songs(d: File): List<Song> {
        val arr: JSONArray = JSONArray(d.resolve("songs.json").readText())
        return (0 until arr.length()).map { i ->
            val o: JSONObject = arr.getJSONObject(i)
            val g = o.optJSONArray("genres") ?: JSONArray()
            Song(
                file = o.getString("file"),
                artist = o.getString("artist"),
                title = o.getString("title"),
                bpm = o.optInt("bpm", 0),
                year = o.optInt("year", 0),
                albumId = o.optLong("album_id", 0),
                artistId = o.optLong("artist_id", 0),
                genres = (0 until g.length()).map { g.getString(it) }
            )
        }
    }

    private fun features(d: File, s: Song): TrackFeatures? {
        val name = File(s.file).nameWithoutExtension + ".wav"
        val f = d.resolve("wav/$name")
        if (!f.exists()) return null
        val audio = WavCodec.read(f.readBytes())
        return Analyzer.analyze(audio, s.title, s.title, maxSeconds = 20.0)
    }

    private val log = StringBuilder()
    private fun say(line: String = "") { System.out.println(line); log.append(line).append('\n') }

    private fun Song.toTrack() = com.melodia.net.Track(0, title, artist, null, null, null)

    /** The formula that shipped in 2.5, kept here only so the before column is the real one. */
    private fun oldPercent(seed: Song, t: Song): Int? {
        var s = 0.0
        if (seed.artistId > 0 && seed.artistId == t.artistId) s += 0.45
        if (seed.albumId > 0 && seed.albumId == t.albumId) s += 0.20
        if (seed.genres.isNotEmpty() && t.genres.isNotEmpty() && seed.genres.any { it in t.genres }) s += 0.15
        if (seed.bpm > 0 && t.bpm > 0) {
            val d = Math.abs(seed.bpm - t.bpm)
            s += 0.12 * maxOf(0.0, 1.0 - minOf(d / 40.0, 1.0))
        }
        if (seed.year > 0 && t.year > 0) {
            val d = Math.abs(seed.year - t.year)
            s += 0.08 * maxOf(0.0, 1.0 - minOf(d / 10.0, 1.0))
        }
        return if (s <= 0.0) null else Math.round(s * 100).toInt()
    }

    @Test
    fun beforeAndAfter() {
        val d = dir()
        assumeTrue("no table data at $d", d.resolve("songs.json").exists())
        val all = songs(d)
        val feats = all.associateWith { features(d, it) }
        val seeds = all.filter { it.title.equals("Believer", true) || it.title.equals("bad guy", true) }

        for (seed in seeds) {
            val others = all.filter { it != seed }
            val sf = feats[seed]
            say()
            say("=== SEED: ${seed.artist} — ${seed.title} (bpm ${seed.bpm}, ${seed.year}, ${seed.genres.joinToString("/")})")
            say("--- BEFORE: metadata formula (artist 0.45, album 0.20, genre 0.15, bpm 0.12, year 0.08)")
            others.mapNotNull { t -> oldPercent(seed, t)?.let { it to t } }
                .sortedByDescending { it.first }
                .forEach { (p, t) ->
                    say("  ${"%3d".format(p)}%  ${t.artist} — ${t.title}")
                }
            say("--- AFTER: audio only (timbre 0.30, harmony 0.25, tempo 0.20, key 0.15, energy 0.10)")
            if (sf == null) {
                say("  (seed audio missing)")
                continue
            }
            others.mapNotNull { t ->
                val f = feats[t] ?: return@mapNotNull null
                val r = AudioScore.of(sf, f)
                val p = r.percent ?: return@mapNotNull null
                Triple(p, t, r.reason)
            }
                .sortedByDescending { it.first }
                .forEach { (p, t, why) ->
                    say("  ${"%3d".format(p)}%  ${t.artist} — ${t.title}   [$why]")
                }
            say("--- AFTER, as the screen shows it (one slot per artist, floor 25%, max 6)")
            val scored = others.mapNotNull { t ->
                val f = feats[t] ?: return@mapNotNull null
                val r = AudioScore.of(sf, f)
                val p = r.percent ?: return@mapNotNull null
                com.melodia.net.Similar.Row(t.toTrack(), p, r.reason)
            }
            for (r in com.melodia.net.Display.rows(scored)) {
                say("  ${"%3d".format(r.percent ?: 0)}%  ${r.track.artist} — ${r.track.title}")
            }
        }
        val out = File(System.getProperty("melodia.table.out") ?: "/tmp/melodia-table.txt")
        out.writeText(log.toString(), Charsets.UTF_8)
    }
}
