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

    companion object {
        fun upload(data: LandData): LandMeshes {
            fun up(mesh: PreparedMeshData, name: String) = PaintedBatchRenderer.uploadMesh(mesh, "inkweaver_land_$name")
            fun count(mesh: PreparedMeshData) = mesh.model.triangleIndices.size / 3
            return LandMeshes(
                up(data.disc, "disc"), data.rings.mapIndexed { i, m -> up(m, "ring_$i") }, data.near.mapIndexed { i, m -> up(m, "near_$i") },
                count(data.disc), data.rings.map(::count), data.near.map(::count),
            )
        }
    }
}
