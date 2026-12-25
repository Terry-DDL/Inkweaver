package dev.inkweaver.app.form

import java.util.Random

/** A bond nobody thought of, for the bodies made at random (IW-63). */
fun randomBond(rng: Random): Bond {
    val space = BondSpace(
        1.5f + rng.nextFloat() * 3.5f, rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), 1.5f + rng.nextFloat() * 1.5f,
    ).clamped()
    val answers = Situation.entries.shuffled(rng).take(3 + rng.nextInt(6)).associateWith {
        List(1 + rng.nextInt(2)) {
            List(1 + rng.nextInt(2)) { BondMove(BondWord.entries[rng.nextInt(BondWord.entries.size)], rng.nextFloat(), 0.5f + rng.nextFloat() * 3f) }
        }
    }
    return Bond(space, answers)
}
