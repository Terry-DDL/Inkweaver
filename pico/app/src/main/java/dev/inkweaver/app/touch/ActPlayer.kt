package dev.inkweaver.app.touch

import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import kotlin.math.abs

/**
 * Plays [ActRule]s as pure state over time (IW-43): which rules run and how far each is, from 0 (at rest) to 1. The
 * geometry that moves is read from [value] by the caller; one-shot rules (effects, body steps) arrive at [onFire].
 */
class ActPlayer(val rules: List<ActRule>, private val onFire: (ActRule) -> Unit = {}) {
    private class Run {
        var at = 0f
        var active = false
        var returning = false
        var from = 0f
        var waiting = -1f
        var chained = false
        /** Seconds until it happens again, and how strongly it does this time. */
        var again = 0f
        var much = 1f
        var times = 0
        var shineAt = -1f
        var shineFrom = 0f
        var shine = 0f
    }

    private val runs = Array(rules.size) { Run() }
    private val values = FloatArray(rules.size)
    private val touches = HashMap<String, Int>()
    private var clock = 0f
    private var wasNear = false
    private var lastNearPart = ""
    private val reachedParts = HashSet<String>()
    private var lastTouch = -10f

    /** True while anything moves, glows or waits to start. */
    val busy: Boolean get() = runs.any { it.active || it.waiting >= 0f || it.shineAt >= 0f }

    /** True while rule [i], or one that comes after it, is still under way; one that stays is over once it is there. */
    fun playing(i: Int, after: Int = rules.size): Boolean {
        val run = runs[i]
        val r = rules[i]
        if (run.waiting >= 0f || run.shineAt >= 0f) return true
        if (run.active && (!r.stay || run.returning || run.at < rise(r))) return true
        return after > 0 && rules.indices.any { rules[it].on == ActWhen.AFTER && rules[it].after == i && playing(it, after - 1) }
    }

    /** True while the picture differs from rest. */
    val visible: Boolean get() = values.any { it != 0f } || runs.any { it.shine > 0f }

    fun value(i: Int): Float = values[i]
    internal fun shine(i: Int): Float = runs[i].shine

    /**
     * A touch nearest to the part [tag] ("" for no particular part). Rules of that part and of the whole answer; if none
     * do and [mustAnswer], the first touched part's rules answer, so that a touch is never dead. Returns true if any did.
     */
    fun touch(tag: String, mustAnswer: Boolean = true): Boolean {
        if (clock - lastTouch < DEBOUNCE_SEC) return false
        lastTouch = clock
        var any = fireTouch(tag)
        if (!any && mustAnswer) {
            val other = rules.firstOrNull { it.on == ActWhen.TOUCH }?.part
            if (other != null) any = fireTouch(other)
        }
        return any
    }

    /** The person asked for rule [i]: it begins now from where it is, waiting for nothing. A turn under way runs on. */
    fun choose(i: Int) {
        val run = runs[i]
        val r = rules[i]
        if (r.kind == ActKind.LIGHT) {
            // A chosen shine adds to the light already there. Its own trigger still controls the steady light.
            run.shineFrom = run.shine
            run.shineAt = 0f
            onFire(r)
            return
        }
        release(r)
        if (run.active && isSpin(r)) return
        if (run.active && r.stay && !run.returning) sendBack(i) else begin(i)
    }

    private fun fireTouch(tag: String): Boolean {
        val heard = rules.indices.filter {
            val r = rules[it]
            (r.on == ActWhen.TOUCH || r.on == ActWhen.AGAIN) && (r.part.isEmpty() || r.part == tag)
        }
        if (heard.isEmpty()) return false
        var any = false
        for (part in heard.map { rules[it].part }.distinct()) {
            val ofPart = heard.filter { rules[it].part == part }
            val count = (touches[part] ?: 0) + 1
            touches[part] = count
            val again = ofPart.any { rules[it].on == ActWhen.AGAIN }
            val first = ofPart.any { rules[it].on == ActWhen.TOUCH }
            val want = if (again && first && count % 2 == 0) ActWhen.AGAIN else if (first) ActWhen.TOUCH else ActWhen.AGAIN
            // "Again" alone waits for the second touch.
            if (!first && count < 2) continue
            for (i in ofPart) if (rules[i].on == want) {
                if (want == ActWhen.AGAIN) release(rules[i])
                start(i)
                any = true
            }
        }
        return any
    }

    /** Lets go of everything that stays on the same target in the same way. */
    private fun release(by: ActRule) {
        for (i in rules.indices) {
            val r = rules[i]
            if (r !== by && r.stay && r.target == by.target && r.kind == by.kind && runs[i].active) sendBack(i)
        }
    }

    /** Whether the person is close. Edges fire NEAR and AWAY. */
    private var pastimes = 0

    /** Does one of the things it does for a person near or after a while, and nothing while something still runs (IW-95). */
    fun pastime(): Boolean {
        if (busy) return false
        val own = rules.indices.filter { (rules[it].on == ActWhen.NEAR || rules[it].on == ActWhen.TIME) && !rules[it].stay }
        if (own.isEmpty()) return false
        start(own[pastimes++ % own.size])
        return true
    }

    fun near(isNear: Boolean) {
        if (isNear == wasNear) return
        wasNear = isNear
        if (!isNear) {
            reachedParts.clear()
            releaseNearStay()
        }
        val want = if (isNear) ActWhen.NEAR else ActWhen.AWAY
        for (i in rules.indices) if (rules[i].on == want) start(i)
    }

    /**
     * Feeds continuous proximity zone and nearest [part] (IW-47). `near` and `away` fire on zone edges for [part] (or
     * whole-thing rules); `touch` rules also fire once per [part] when entering [ProximityZone.REACH] (or rushing into
     * [ProximityZone.NEAR]) and re-arm only after leaving [ProximityZone.NEAR]/[ProximityZone.REACH].
     *
     * From a few steps off one cannot tell which part a person means, so the other parts' `near` and `away` rules follow
     * in turn: no rule waits for a part that happens never to be the nearest (IW-70).
     */
    fun proximity(part: String, zone: ProximityZone, rush: Boolean = false) {
        val isNear = zone.ordinal >= ProximityZone.NEAR.ordinal
        if (isNear != wasNear) {
            wasNear = isNear
            val want = if (isNear) ActWhen.NEAR else ActWhen.AWAY
            val matchPart = if (isNear) part else lastNearPart.ifEmpty { part }
            lastNearPart = if (isNear) part else ""
            if (!isNear) {
                reachedParts.clear()
                releaseNearStay()
            }
            var later = 0
            for (i in rules.indices) {
                val r = rules[i]
                if (r.on != want) continue
                start(i, if (r.part.isEmpty() || r.part == matchPart) 0f else STAGGER_SEC * ++later)
            }
        }
        val enterTouch = zone == ProximityZone.REACH || (rush && zone == ProximityZone.NEAR)
        if (enterTouch && part !in reachedParts) {
            reachedParts += part
            fireTouch(part)
        }
    }

    private fun releaseNearStay() {
        for (i in rules.indices) {
            val r = rules[i]
            if (r.on == ActWhen.NEAR && r.stay) {
                runs[i].waiting = -1f
                if (runs[i].active && !runs[i].returning) sendBack(i)
            }
        }
    }

    private fun start(i: Int, after: Float = 0f) {
        val run = runs[i]
        val r = rules[i]
        if (run.active && r.stay) {
            if (!run.returning) sendBack(i) else begin(i)
            return
        }
        if (run.active && !r.stay) return
        if (run.waiting < 0f) run.waiting = (if (r.on == ActWhen.TIME) 0f else r.delay) + after
        if (run.waiting == 0f) begin(i)
    }

    private fun sendBack(i: Int) {
        val run = runs[i]
        run.returning = true
        run.from = values[i]
        run.at = 0f
    }

    private fun begin(i: Int) {
        val run = runs[i]
        run.waiting = -1f
        if (run.again <= 0f) run.again = rules[i].every
        run.active = true
        run.returning = false
        run.chained = false
        run.from = values[i]
        run.at = 0f
        onFire(rules[i])
    }

    fun advance(dtRaw: Float) {
        val dt = if (dtRaw.isFinite()) dtRaw.coerceIn(0f, 0.1f) else 0f
        if (dt <= 0f) return
        val before = clock
        clock += dt
        for (i in rules.indices) {
            val r = rules[i]
            val run = runs[i]
            if (run.shineAt >= 0f) {
                run.shineAt += dt
                run.shine = LifeWorldFx.glowStrength(run.shineAt, run.shineFrom)
                if (run.shineAt >= LifeWorldFx.GLOW_SECONDS) run.shineAt = -1f
            }
            if (r.on == ActWhen.TIME && before <= r.delay && clock > r.delay) start(i)
            if (r.every > 0f && wasNear) {
                run.again -= dt
                if (run.again <= 0f && !run.active && run.waiting < 0f) {
                    // Never quite the same twice.
                    run.times++
                    val odd = (run.times * 0.618f + i * 0.37f) % 1f
                    run.much = 0.65f + 0.35f * odd
                    run.again = r.every * (0.8f + 0.4f * ((odd * 7f) % 1f))
                    start(i)
                }
            }
            if (run.waiting >= 0f) {
                run.waiting -= dt
                if (run.waiting <= 0f) begin(i)
            }
            if (!run.active) continue
            run.at += dt
            val rise = rise(r)
            val v: Float
            if (run.returning) {
                v = run.from / (if (r.stay) 1f else run.much) * (1f - ease(run.at / rise))
                if (run.at >= rise) run.active = false
            } else if (isSpin(r)) {
                // Full turns end where they began, so they run through once.
                // One that repeats starts briskly and runs out slowly, sometimes longer and sometimes shorter.
                val long = rise * abs(r.amount) / 180f * (if (r.every > 0f) 0.6f + run.much else 1f)
                val x = (run.at / long).coerceIn(0f, 1f)
                v = if (r.every > 0f) 1f - (1f - x) * (1f - x) else ease(x)
                if (run.at >= long) {
                    run.active = false
                    chain(i)
                }
            } else {
                val from = if (r.stay) run.from else run.from / run.much
                v = if (run.at < rise) from + (1f - from) * ease(run.at / rise) else 1f
                if (run.at >= rise) chain(i)
                if (!r.stay && run.at >= rise + r.secs) sendBack(i)
            }
            values[i] = if (!run.active) 0f else if (isSpin(r) || r.stay) v else v * run.much
        }
    }

    private fun chain(of: Int) {
        val run = runs[of]
        if (run.chained) return
        run.chained = true
        for (i in rules.indices) if (rules[i].on == ActWhen.AFTER && rules[i].after == of) start(i)
    }

    fun reset() {
        for (run in runs) {
            run.active = false; run.returning = false; run.waiting = -1f; run.at = 0f; run.from = 0f; run.chained = false; run.again = 0f; run.much = 1f; run.times = 0
            run.shineAt = -1f
            run.shineFrom = 0f
            run.shine = 0f
        }
        values.fill(0f)
        touches.clear()
        clock = 0f
        wasNear = false
        lastNearPart = ""
        reachedParts.clear()
        lastTouch = -10f
        pastimes = 0
    }

    companion object {
        const val DEBOUNCE_SEC = 0.15f
        const val STAGGER_SEC = 0.45f

        fun isSpin(r: ActRule) = r.kind == ActKind.TURN && !r.stay && abs(r.amount) >= 360f && abs(r.amount) % 360f == 0f

        fun rise(r: ActRule): Float = 0.55f / r.speed

        private fun ease(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            return x * x * (3f - 2f * x)
        }
    }
}
