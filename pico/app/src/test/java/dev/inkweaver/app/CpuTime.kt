package dev.inkweaver.app

/**
 * The processor time of this thread in nanoseconds, for limits on how much work a build is. Unlike the clock it does not
 * run on while other tests or other programs have the cores. Reached by name: the Android classes do not declare it.
 */
fun cpuNanos(): Long {
    val beans = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
    return Class.forName("java.lang.management.ThreadMXBean").getMethod("getCurrentThreadCpuTime").invoke(beans) as Long
}
