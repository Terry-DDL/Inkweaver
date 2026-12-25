package dev.inkweaver.app.form

import java.util.Random

/** A bond nobody thought of, for the bodies made at random (IW-63). */
fun randomBond(rng: Random, own: Boolean = false): Bond {
    // A body with a size of its own may be let much nearer (IW-66).
    val space = BondSpace(
        if (own) 0.6f + rng.nextFloat() * 6f else 1.5f + rng.nextFloat() * 3.5f, rng.nextFloat(), rng.nextFloat(), rng.nextFloat(),
        if (own) 0.35f + rng.nextFloat() * 2.5f else 1.5f + rng.nextFloat() * 1.5f,
    ).clamped()
    val answers = Situation.entries.shuffled(rng).take(3 + rng.nextInt(6)).associateWith {
        List(1 + rng.nextInt(2)) {
            List(1 + rng.nextInt(2)) { BondMove(BondWord.entries[rng.nextInt(BondWord.entries.size)], rng.nextFloat(), 0.5f + rng.nextFloat() * 3f) }
        }
    }
    return Bond(space, answers)
}

/** Any size from the smallest to the largest, small ones as often as large (IW-66). */
fun randomStature(rng: Random): Float = 0.4f * Math.pow(9.0 / 0.4, rng.nextDouble()).toFloat()
