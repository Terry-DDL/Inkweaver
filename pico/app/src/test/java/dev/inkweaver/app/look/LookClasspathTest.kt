package dev.inkweaver.app.look

import java.io.File
import org.junit.Test

/** Tells look.sh where the compiled classes and libraries are. */
class LookClasspathTest {
    @Test
    fun writeTheClasspath() {
        File("build/look-classpath.txt").writeText(System.getProperty("java.class.path")!!)
    }
}
