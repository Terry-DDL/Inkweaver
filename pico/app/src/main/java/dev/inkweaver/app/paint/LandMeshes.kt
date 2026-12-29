package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.resource.MeshResource
import dev.inkweaver.app.form.Land

/** The ground of a world with hills as data: the disc, the five rings of the bloom and the finely painted middle (IW-53). */
class LandData(val disc: PreparedMeshData, val rings: List<PreparedMeshData>, val near: List<PreparedMeshData>) {
    companion object {
        fun of(land: Land, light: FloatArray = Painter.LIGHT) = LandData(
            WorldSkyGround.buildGroundDisc(land = land, light = light), WorldSkyGround.buildBloomRings(land, light),
            NearGround.prepareMeshes(land, light),
        )
    }
}

/** [LandData] on the GPU. Whoever holds it closes it. */
internal class LandMeshes private constructor(
    val disc: MeshResource, val rings: List<MeshResource>, val near: List<MeshResource>,
    val discTriangles: Int, val ringTriangles: List<Int>, val nearTriangles: List<Int>,
) {
    fun close() {
        disc.close()
        rings.forEach { it.close() }
        near.forEach { it.close() }
    }

    /**
     * [data] going up, one mesh in each step: all of them in one step held the main thread for a quarter of a second.
     * [done] gets the whole set after the last step. [close] frees what is up of a set that is not whole, and ends it.
     */
    class Upload(data: LandData, done: (LandMeshes) -> Unit) : AutoCloseable {
        private var up = ArrayList<MeshResource>()
        private var over = false
        val steps: List<UploadTask>

        init {
            val parts = listOf("disc" to data.disc) + data.rings.mapIndexed { i, m -> "ring_$i" to m } +
                data.near.mapIndexed { i, m -> "near_$i" to m }
            fun count(mesh: PreparedMeshData) = mesh.model.triangleIndices.size / 3
            steps = parts.mapIndexed { i, (name, mesh) ->
                UploadTask("mesh_land_$name") {
                    if (over) return@UploadTask
                    up += PaintedBatchRenderer.uploadMesh(mesh, "inkweaver_land_$name")
                    if (i < parts.lastIndex) return@UploadTask
                    over = true
                    val rings = 1 + data.rings.size
                    done(
                        LandMeshes(
                            up[0], up.subList(1, rings).toList(), up.subList(rings, up.size).toList(),
                            count(data.disc), data.rings.map(::count), data.near.map(::count),
                        ),
                    )
                    up = ArrayList()
                }
            }
        }

        override fun close() {
            over = true
            up.forEach { it.close() }
            up = ArrayList()
        }
    }
}
