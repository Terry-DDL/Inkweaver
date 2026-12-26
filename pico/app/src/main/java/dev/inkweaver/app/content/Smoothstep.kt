package dev.inkweaver.app.content

/** Single shared Hermite smoothstep in `[0, 1]`, supporting both rising and falling edges. */
fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 == edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
