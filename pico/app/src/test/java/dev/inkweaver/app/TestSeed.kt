package dev.inkweaver.app

import org.junit.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * The one seed of every test that draws at random, so that the same code is judged the same way twice.
 * INKWEAVER_SEED tries another one. As a @get:Rule it writes the seed in front of a failure.
 */
object TestSeed : TestRule {
    val value: Long = System.getenv("INKWEAVER_SEED")?.toLong() ?: 20261228L
    val int: Int get() = value.toInt()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            try {
                base.evaluate()
            } catch (skipped: AssumptionViolatedException) {
                throw skipped
            } catch (failed: Throwable) {
                throw AssertionError("INKWEAVER_SEED=$value: ${failed.message}", failed)
            }
        }
    }
}
