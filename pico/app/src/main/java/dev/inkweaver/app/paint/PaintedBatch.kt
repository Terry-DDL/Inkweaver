package dev.inkweaver.app.paint

/** Which texture a batch is multiplied with. */
enum class PaintTexture {
    /** Neutral pigment grain. UV in metres. Colours carry the pigment. */
    GRAIN,

    /** The sculpture's skin: tint, accent and pattern from the design. UV in metres. Colours carry only light. */
    SKIN,

    /** Transparent leaf and mist sheets. UV 0 to 1, v up. */
    NEEDLES,
    WILLOW,
    MIST,

    /** No texture. Used for ink contours. */
    SOLID,
}

/** Bloom order, from the sculpture outward. */
enum class PaintLayer { SCULPTURE, NEAR, MIDDLE, RIDGES }

/**
 * One draw call. World coordinates in metres: x right, y up from the ground, z toward the viewer, sculpture
 * at the origin. Back faces are culled unless [twoSided]; ink contours arrive with flipped winding.
 */
class PaintedBatch(
    val texture: PaintTexture,
    val layer: PaintLayer,
    /** x, y, z per vertex. */
    val positions: FloatArray,
    /** u, v per vertex. */
    val uvs: FloatArray,
    /** Linear r, g, b, a per vertex, each 0 to 1: the full-colour picture. */
    val colors: FloatArray,
    /** The same vertices as black ink on paper, for the start of the bloom. */
    val inkColors: FloatArray,
    val indices: IntArray,
    val transparent: Boolean = false,
    val twoSided: Boolean = false,
    /** Weeds that may bend in the current, more with height. Nothing in it stands above another thing. */
    val sways: Boolean = false,
    /** 0 for the first subject and everything else; 1 upwards for a further subject, whose places are its own (IW-43). */
    val subject: Int = 0,
    /** Reference viewing distance (m) and true body size (m) when this batch is a distance-adaptive subject contour (IW-77). */
    val contourRefDist: Float = 0f,
    val contourTrueSize: Float = 0f,
    val contourBase: FloatArray? = null,
    val contourExtrude: FloatArray? = null,
    /** When true, binds per-vertex smoothly to [PartRig] bones instead of rigidly per component (IW-99c). */
    val smoothSkin: Boolean = false,
) {
    val triangles: Int get() = indices.size / 3

    fun ownedBy(subject: Int) = PaintedBatch(
        texture, layer, positions, uvs, colors, inkColors, indices, transparent, twoSided, sways, subject,
        contourRefDist, contourTrueSize, contourBase, contourExtrude, smoothSkin,
    )
}
