package dev.inkweaver.app.ai

import dev.inkweaver.app.form.FormDesign
import java.security.MessageDigest

/** The latest designs by the picture they answer, so that Enter, Return, Enter asks once, and so that every finished sheet on the desk keeps its answer. Thread-safe. */
internal class DesignMemory(private val capacity: Int = 32) {
    private val designs = object : LinkedHashMap<String, FormDesign>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, FormDesign>) = size > capacity
    }

    fun key(png: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it) }

    @Synchronized
    operator fun get(key: String): FormDesign? = designs[key]

    @Synchronized
    operator fun set(key: String, design: FormDesign) {
        designs[key] = design
    }
}
