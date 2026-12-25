package dev.inkweaver.app.paint

/** Where the items and plants of a world stand, by name, so that a test run can touch them. */
internal fun debugSceneryOf(prepared: PreparedKitScene): List<Pair<String, FloatArray>> =
    prepared.acts.items.map { it.item.kind.name to floatArrayOf(it.item.x, it.item.z) } +
        prepared.fields.flatMap { f -> f.poses.map { f.name to floatArrayOf(it.x, it.z) } }
