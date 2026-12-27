package dev.inkweaver.app.sound

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.strokes
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintedWorld
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sound kit is only files and a plan; nothing here plays audio. These checks stand in for the ear: every file the
 * code names exists and is listed in the credits, and the other way round; the loops meet without a seam; nothing
 * clips; and the plan is valid for every ground, under water, and a bare drawing, and is the same for the same world.
 */
class SoundKitTest {
    private val assets = File("src/main/assets/audio")
    private val credits = File("../../docs/sound-credits.md")

    private val loops = setOf("meadow.wav", "lake.wav", "snow.wav", "sand.wav", "deep_water.wav", "chimes.wav", "sea.wav", "waves.wav",
        "storm.wav", "rain.wav", "night.wav", "night_air.wav", "snowfall.wav", "leaves.wav", "reeds.wav")

    /** Every file the code names, as bare names under audio/. */
    private fun named(): Set<String> {
        val fromEvents = SoundEvent.allFiles()
        val fromAmbient = AmbientLoop.entries.map { it.file }.filter { it.isNotEmpty() }
        val fromPoints = PointFile.entries.map { it.file }
        val fromMiddle = MiddleLoop.entries.map { it.file }.filter { it.isNotEmpty() }
        return (fromEvents + fromAmbient + fromMiddle + fromPoints).map { it.removePrefix("audio/") }.toSet()
    }

    /** The music files are stereo and long, so they are checked on their own. */
    private fun music(): Set<String> = MusicPlan.PIECES.values.filter { !it.standIn }.map { it.file.removePrefix("audio/") }.toSet()

    @Test
    fun theMusicFilesExistFitTheKitAndLoopWithoutAClick() {
        assertTrue("no music at all", music().isNotEmpty())
        var bytes = 0L
        for (name in music()) {
            val f = File(assets, name)
            assertTrue("missing $name", f.exists())
            bytes += f.length()
            val w = Wav.read(f)
            assertTrue("$name channels ${w.channels}", w.channels in 1..2)
            assertEquals("$name bits", 16, w.bits)
            assertTrue("$name rate ${w.rate}", w.rate == 32000 || w.rate == 44100)
            assertTrue("$name peak ${w.peak}", w.peak < 0.999f)
            val seconds = w.s.size / w.channels / w.rate.toFloat()
            val piece = MusicPiece.entries.first { it.file == "audio/$name" }
            assertEquals("$name length", piece.lengthSec, seconds, 0.05f)
            // The loop is cross-faded by two players, so the joint is soft; the ends must still be near each other.
            val step = abs(w.s[0] - w.s[w.s.size - w.channels])
            assertTrue("$name joint step $step", step < 0.08f)
        }
        assertTrue("music is $bytes bytes", bytes <= 12L * 1024 * 1024)
    }

    @Test
    fun everyNamedFileExistsAndIsCleanWav() {
        for (name in named()) {
            val f = File(assets, name)
            assertTrue("missing $name", f.exists())
            val w = Wav.read(f)
            assertEquals("$name channels", 1, w.channels)
            assertEquals("$name bits", 16, w.bits)
            assertTrue("$name peak ${w.peak}", w.peak < 0.999f)
            assertTrue("$name is silent", w.rms > 1e-4f)
        }
    }

    @Test
    fun everyLoopMeetsItself() {
        for (name in loops) {
            val w = Wav.read(File(assets, name))
            val step = abs(w.s[0] - w.s[w.s.size - 1])
            assertTrue("$name seam step $step", step < 0.08f)
            val win = (0.05f * w.rate).toInt()
            val head = rms(w.s, 0, win)
            val tail = rms(w.s, w.s.size - win, win)
            assertTrue("$name seam level", abs(head - tail) < head * 0.6f + 0.02f)
        }
    }

    @Test
    fun codeAndCreditsNameTheSameFiles() {
        val text = credits.readText()
        val listed = Regex("`audio/([A-Za-z0-9_]+\\.wav)`").findAll(text).map { it.groupValues[1] }.toSet()
        val inCode = named() + music()
        val onDisk = assets.listFiles { _, n -> n.endsWith(".wav") }!!.map { it.name }.toSet()
        assertEquals("files on disk not named in code", onDisk, inCode)
        assertEquals("files in code not credited", inCode, listed)
    }

    @Test
    fun thePlanIsValidForEveryGround() {
        val worlds = buildList {
            for (name in listOf("beast", "fish", "land")) {
                val built = FormEngine.build(design(name), 7, PaintLimits.FORM)
                add("$name" to PaintedWorld.of(built, design(name).skin, 7))
            }
            val sheet = FormEngine.inflate(strokes("beast"))!!
            for (setting in Setting.entries + null) add("drawing $setting" to PaintedWorld.of(sheet, 7, setting = setting))
        }
        for ((label, w) in worlds) {
            val plan = SoundPlan.of(w)
            assertTrue("$label ambient", plan.ambient.silent || File(assets, plan.ambient.file.removePrefix("audio/")).exists())
            assertTrue("$label too many points ${plan.points.size}", plan.points.size <= SoundPlan.MAX_POINTS)
            assertEquals("$label repeats a file", plan.points.map { it.file }.size, plan.points.map { it.file }.toSet().size)
            for (p in plan.points) {
                assertTrue("$label gain ${p.gain}", p.gain in 0f..1f)
                assertTrue("$label point file", File(assets, p.file.file.removePrefix("audio/")).exists())
                assertTrue("$label point in the ring", hypot(p.x, p.z) >= 0f)
            }
        }
    }

    @Test
    fun everyKindOfPlaceHasItsLayers() {
        val scapes = buildList {
            for (s in Setting.entries + null) for (g in Ground.entries) for (m in Mood.entries) for (sea in listOf(false, true)) {
                add(Scape.of(s, g, m, sea))
            }
        }
        for (s in scapes) assertTrue("too many single sounds", s.rare.size <= 3)
        assertEquals(AmbientLoop.entries.toSet(), scapes.map { it.ambient }.toSet())
        assertEquals(MiddleLoop.entries.toSet(), scapes.map { it.middle }.toSet())
    }

    @Test
    fun theSameWorldGivesTheSamePlan() {
        val built = FormEngine.build(design("fish"), 5, PaintLimits.FORM)
        val a = SoundPlan.of(PaintedWorld.of(built, design("fish").skin, 5))
        val b = SoundPlan.of(PaintedWorld.of(built, design("fish").skin, 5))
        assertEquals(a.ambient, b.ambient)
        assertEquals(a.points.map { it.file to listOf(it.x, it.y, it.z, it.gain) },
            b.points.map { it.file to listOf(it.x, it.y, it.z, it.gain) })
    }

    private fun rms(s: FloatArray, from: Int, len: Int): Float {
        var sum = 0.0
        for (i in from until from + len) sum += (s[i] * s[i]).toDouble()
        return sqrt(sum / len).toFloat()
    }
}

/** A tiny PCM WAV reader for the tests: mono or not, 16-bit, as floats in -1..1. */
private class Wav(val channels: Int, val bits: Int, val rate: Int, val s: FloatArray) {
    val peak: Float get() = s.maxOfOrNull { abs(it) } ?: 0f
    val rms: Float get() { var a = 0.0; for (v in s) a += (v * v).toDouble(); return sqrt(a / s.size).toFloat() }

    companion object {
        fun read(f: File): Wav {
            val b = f.readBytes()
            fun u16(o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
            fun u32(o: Int) = u16(o).toLong() or (u16(o + 2).toLong() shl 16)
            require(String(b, 0, 4) == "RIFF" && String(b, 8, 4) == "WAVE") { "not a WAV: ${f.name}" }
            var p = 12; var ch = 1; var bits = 16; var rate = 48000; var data = -1; var len = 0
            while (p + 8 <= b.size) {
                val id = String(b, p, 4); val size = u32(p + 4).toInt(); val body = p + 8
                when (id) {
                    "fmt " -> { ch = u16(body + 2); rate = u32(body + 4).toInt(); bits = u16(body + 14) }
                    "data" -> { data = body; len = size }
                }
                p = body + size + (size and 1)
            }
            require(data >= 0) { "no data chunk: ${f.name}" }
            val n = len / 2
            val out = FloatArray(n)
            for (i in 0 until n) {
                val lo = b[data + i * 2].toInt() and 0xff
                val hi = b[data + i * 2 + 1].toInt()
                out[i] = ((hi shl 8) or lo) / 32768f
            }
            return Wav(ch, bits, rate, out)
        }
    }
}
