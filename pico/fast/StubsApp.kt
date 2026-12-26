// Our own names that stay with Gradle (they need Android pictures and meshes) but that pure classes still name.
package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Skin

object WorldTextures {
    fun skinColors(skin: Skin, positions: FloatArray, normals: FloatArray): FloatArray =
        error("a second being with a skin pattern needs Gradle (tools/fast.sh)")
}

class PreparedBatchModels { val batch: PaintedBatch get() = error("meshes on the device need Gradle (tools/fast.sh)") }
