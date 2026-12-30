// TRACKED metres (P3): head, hands, pointer's ray, convertPositionTo/From(.., null), and the numbers of what hangs under byHead.
// SCENE metres (ScenePoint, Home, Home.toStage): what hangs right under the content, and what the view makes of a tap or drag.
// The stage draws the scene `StageOff` beside the tracked, level only: tracked = scene + off. Only this file adds or takes it.

package dev.inkweaver.app.content

import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.P3

/** A place in scene metres: its own type, so that it cannot be handed to what takes tracked places. */
internal data class ScenePoint(val x: Float, val y: Float, val z: Float)

/** How far the scene is drawn beside the tracked measure. */
internal data class StageOff(val x: Float = 0f, val z: Float = 0f) {
    fun tracked(at: ScenePoint) = P3(at.x + x, at.y, at.z + z)

    fun scene(at: P3) = ScenePoint(at.x - x, at.y, at.z - z)

    /** A tracked place in the own metres of [home]. */
    fun inHome(home: Home, at: P3): Vec3 = scene(at).let { home.toLocal(Vec3(it.x, it.y, it.z)) }

    /** Where byHead stands under the content, so that a tracked place hung under it is seen at its own numbers. */
    fun byHead() = Home(-x, -z)

    companion object {
        /** From where the home's root, which stands at [home] in the scene, is told to be; none before it is known. */
        fun of(rootTracked: P3?, home: Home) =
            if (rootTracked == null) StageOff() else StageOff(rootTracked.x - home.x, rootTracked.z - home.z)
    }
}

/** Where [local], in this entity's own metres, is in tracked metres; null outside a scene. */
internal fun Entity.tracked(local: Vector3): P3? = convertPositionTo(local, null)?.let { P3(it.x, it.y, it.z) }

/** A tracked place in this entity's own metres. */
internal fun Entity.localOf(tracked: P3): Vector3? = convertPositionFrom(Vector3(tracked.x, tracked.y, tracked.z), null)

/** A point of the view (a tap, a drag) in scene metres: the SDK counts its spatial space from the content's root. */
internal fun SpatialViewContent.scenePoint(view: Vector3): ScenePoint? =
    convertPosition(view, ViewCoordinateSpace.Local, localSpatialCoordinateSpace)?.let { ScenePoint(it.x, it.y, it.z) }
