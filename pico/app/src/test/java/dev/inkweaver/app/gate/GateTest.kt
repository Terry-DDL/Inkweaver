package dev.inkweaver.app.gate

import java.io.File
import java.util.Locale
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The quality gate, run by `tools/gate.sh` and skipped otherwise. It measures every body and its world, holds the
 * numbers against `tools/gate-limits.tsv` and writes `build/gate/report.txt`, whose last line is PASS or FAIL.
 */
class GateTest {
    @Test
    fun gate() {
        val mode = System.getenv("INKWEAVER_GATE")
        assumeTrue(mode != null)
        val seed = System.getenv("INKWEAVER_GATE_SEED")?.toInt() ?: 97
        val file = File("../../tools/gate-limits.tsv")
        val text = if (file.isFile) file.readLines() else emptyList()
        val limits = text.filter { it.startsWith("@limit\t") }.associate { it.split('\t').let { c -> c[1] to c[2].toFloat() } }
        val stored = text.filter { !it.startsWith("#") && !it.startsWith("@") && it.isNotBlank() }.associate { line ->
            val cells = line.split('\t')
            cells[0] to cells.drop(1).associate { it.substringBefore('=') to it.substringAfter('=').toFloat() }
        }

        val bodies = if (mode == "quick") GateBodies.quick(seed) else GateBodies.all(seed)
        GateMeasures.build(bodies.first().second) // warms up, so the first time is not the compiler's
        // A few at a time, so that only their worlds are held. Built one after another, so the times can be compared.
        val traces = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
        val results = bodies.chunked(3).flatMap { some -> some.map { (name, d) -> name to runCatching { GateMeasures.build(d) } }.parallelStream().map { (name, result) ->
            val numbers = Numbers()
            val failure = runCatching {
                val b = result.getOrThrow()
                GateMeasures.body(b, numbers)
                GateMeasures.world(b, numbers)
                GateMeasures.motion(b, numbers)
                numbers["bodyMs"] = b.bodyMs
                numbers["worldMs"] = b.worldMs
                traces[name] = b.trace
            }.exceptionOrNull()
            Triple(name, numbers, failure)
        }.collect(java.util.stream.Collectors.toList()) }

        val lines = ArrayList<String>()
        class Finding(val weight: Float, val says: String)
        val failures = ArrayList<Finding>()
        val known = ArrayList<Finding>()
        val slower = ArrayList<String>()
        for ((name, numbers, failure) in results) {
            val reasons = ArrayList<String>()
            if (failure != null) {
                reasons += "did not run: $failure"
                failures += Finding(Float.MAX_VALUE, "$name did not run: $failure")
            }
            for ((key, value) in numbers) {
                // Coming out of the paper was part of the stored step and jerk: it is still held against them.
                val old = stored[name]?.get(key) ?: EARLIER[key]?.let { stored[name]?.get(it) }
                // A point on a leg may go as far as its walker says (GateMeasures.allowed).
                val limit = MAY[key]?.let { numbers[it] } ?: limits[EARLIER[key]?.takeIf { key == "emergeJerkCm" } ?: key]
                val worse = old != null && value > old * 1.1f + (GateMeasures.SLACK[key] ?: 0f)
                val over = limit != null && value > limit
                val says = "$name $key=${show(value)}" + (old?.let { " (stored ${show(it)})" } ?: "") + (limit?.let { " limit ${show(it)}" } ?: "")
                val weight = if (limit == null) value - (old ?: 0f) else (value - limit) / maxOf(limit, 1f)
                when {
                    key in TIMES -> if (worse) slower += says
                    // Over a limit is new unless it was stored that way already; worse than stored is named either way.
                    worse || (over && old == null) -> { reasons += "$key ${show(old)}->${show(value)}"; failures += Finding(weight, says) }
                    over -> known += Finding(weight, says)
                }
            }
            lines += "$name | ${if (reasons.isEmpty()) "PASS" else "FAIL " + reasons.joinToString(", ")} | " +
                numbers.entries.joinToString(" ") { "${it.key}=${show(it.value)}" }
        }

        if (mode == "store") {
            val head = text.filter { it.startsWith("#") || it.startsWith("@") }
            file.writeText((head + results.map { (name, numbers, _) -> name + numbers.entries.joinToString("") { "\t${it.key}=${show(it.value)}" } }).joinToString("\n", postfix = "\n"))
        }

        fun worst(all: List<Finding>) = all.sortedByDescending { it.weight }.map { "  ${it.says}" }
        lines += ""
        lines += "KNOWN, over a limit but no worse than stored (${known.size}), worst first:"
        // By number, worst body first, so that no one number hides the others.
        known.groupBy { it.says.substringAfter(' ').substringBefore('=') }.entries.sortedByDescending { it.value.size }.forEach { (key, all) ->
            lines += " $key: ${all.size} bodies"
            lines += worst(all).take(5)
        }
        lines += "Slower than stored (does not fail): ${slower.size}"
        lines += slower.take(10).map { "  $it" }
        lines += "REASONS (${failures.size}), worst first:"
        lines += worst(failures)
        val named = failures.map { it.says.substringBefore('=') }.toSet()
        File("build/gate").apply { mkdirs() }.resolve("trace.txt").writeText(traces.entries.sortedBy { it.key }.flatMap { (name, all) ->
            all.map { "$name ${it.substringBefore(':')}|${it}" }.filter { it.substringBefore('|') in named }.map { it.replace("|", " | ") }
        }.joinToString("\n", postfix = "\n"))
        lines += if (mode == "store") "STORED ${results.size} bodies" else if (failures.isEmpty()) "PASS ${results.size} bodies" else "FAIL ${results.size} bodies"
        File("build/gate").apply { mkdirs() }.resolve("report.txt").writeText(lines.joinToString("\n", postfix = "\n"))
    }

    private fun show(v: Float?) = if (v == null) "-" else if (v == v.toInt().toFloat()) "${v.toInt()}" else String.format(Locale.ROOT, "%.2f", v)

    private companion object {
        val TIMES = setOf("bodyMs", "worldMs")
        val MAY = mapOf("legStepCm" to "legStepMayCm", "legJerkCm" to "legJerkMayCm")
        val EARLIER = mapOf("emergeStepCm" to "stepCm", "emergeJerkCm" to "jerkCm")
    }
}
