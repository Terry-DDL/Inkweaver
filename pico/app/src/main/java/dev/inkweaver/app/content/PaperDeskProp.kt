package dev.inkweaver.app.content

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.R
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.BrushAt
import dev.inkweaver.app.touch.HandModel
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedMeshData
import dev.inkweaver.app.paint.WorldTextures
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The desk before the floating sheet: an old rosewood table and tray, rolls of raw paper, a carved ink stone and its
 * stick, a porcelain mountain under the brush and a fallen petal, each in its own shadow. Its things are made in
 * [DeskCraft] with the light in their vertex colours; two painted pictures give the wood and the materials.
 */
internal class PaperDeskProp {
    val drawOrder = DrawOrderGroup.create()
    private val root = Entity().apply { setName("InkPaperDeskProp") }
    private val meshes = ArrayList<MeshResource>()
    private val materials = ArrayList<UnlitMaterial>()
    private val textures = ArrayList<TextureResource>()
    private lateinit var wood: UnlitMaterial
    /** Everything that is painted from the atlas of the desk's things; the water bowl too. */
    lateinit var thingSkin: UnlitMaterial
        private set
    /** The shadows that are there only when their thing is. */
    private val rollShades = ArrayList<Entity>()
    private var sealShade: Entity? = null
    private val entities = ArrayList<Entity>()
    private var visibleNow = true
    private var backing: Entity? = null
    /** What backs the open sheet, and its two rods, which part as it opens. */
    private val frame = group("InkDeskFrame")
    private val leftRod = group("InkDeskRodLeft")
    private val rightRod = group("InkDeskRodRight")
    private var rodsThere = false
    private var rodsAway = false
    /** The scroll in flight closed, blank or with its seal. */
    private lateinit var closedBlank: Entity
    private lateinit var closedSealed: Entity
    private val blanks = ArrayList<Entity>()
    private val lying = LinkedHashMap<Int, Entity>()
    private var blank: Shared? = null
    private var loose: Shared? = null
    private var plain: Shared? = null
    private var sealed: Shared? = null
    private var shelf = emptyList<Lying>()
    private val raised = HashMap<Int, Float>()

    private class Shared(val mesh: MeshResource)

    private fun group(name: String) = Entity().apply { setName(name) }.also { root.addChild(it) }

    /** Where the desk's brush lies, in the home's metres; null before the desk is there. */
    var brushRest: BrushAt? = null
        private set

    /** The resting brush is here, or a hand has it. */
    private val legs = mutableListOf<Pair<Entity, Vector3>>()
    private var legLaid = 1f
    private var floorBelow = 0f
    private var rise = 0f

    fun brushThere(there: Boolean) {
        root.getChildren().forEach { if (it.getName().startsWith("RestingBrush") || it.getName() == "BrushShadow") it.enabled = there }
    }

    /** The first seal is at its place, or away on the sheet: its shadow is where it is. */
    fun sealHome(there: Boolean) {
        sealShade?.takeIf { it.enabled != there }?.enabled = there
    }

    fun attachTo(context: Context, addEntity: (Entity) -> Unit) {
        val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD

        wood = skin(context, R.drawable.ink_desk_wood, "inkweaver_desk_wood")
        thingSkin = skin(context, R.drawable.ink_desk_things, "inkweaver_desk_things")

        // Dark board behind the sheet for thickness and cast edge.
        backing = addPart("ScrollTrayBack", DeskCraft.backing(w * 0.514f, h * 0.512f), Vector3(0f, 0f, -0.018f), parent = frame, material = wood, order = SURFACE)

        // The two upright rods of the hand scroll at the sheet's left and right edge (IW-240), the same wood that goes
        // round the person.
        val rodData = scrollRod().data()
        for ((i, rod) in listOf(leftRod, rightRod).withIndex()) {
            addPart("ScrollRod$i", rodData, Vector3.ZERO, parent = rod)
        }
        standRods(1f)

        val ledge = DeskLayout.LEDGE_TOP
        addPart("ScrollWoodShelf", DeskCraft.tray(), Vector3.ZERO, material = wood, order = SURFACE)
        // Over the tray's own height, so that no two faces share a plane.
        val on = ledge + 0.0006f
        addShadow("TrayShadow", DeskCraft.shadow(DeskCraft.TRAY_HALF_X, 0.088f, DeskCraft.TRAY_THICK, square = 12f), Vector3(0f, DeskLayout.TABLE_TOP + 0.0006f, 0.068f))
        addShadow("RodShelfShadow", DeskCraft.sheetShadow(w * 0.522f), Vector3(0f, on, 0.004f), parent = frame)

        // The ink stone with its stick.
        val stoneX = w * 0.34f
        val stoneZ = 0.074f
        addShadow("InkstoneShadow", DeskCraft.shadow(DeskCraft.STONE_HALF_X, DeskCraft.STONE_HALF_Z, DeskCraft.STONE_HIGH, square = 4.2f), Vector3(stoneX, on, stoneZ))
        addPart("SlateInkstone", DeskCraft.inkstone(stoneX), Vector3(stoneX, ledge, stoneZ), material = thingSkin)
        val stickX = stoneX + 0.099f
        addShadow("InkStickShadow", DeskCraft.shadow(0.0115f, 0.035f, 0.011f, square = 5f), Vector3(stickX, on, stoneZ + 0.008f), EulerAngles(0f, -14f, 0f))
        addPart("InkStick", DeskCraft.inkStick(stickX), Vector3(stickX, ledge, stoneZ + 0.008f), EulerAngles(0f, -14f, 0f), material = thingSkin)

        // The porcelain mountain that carries the brush, left of the stone.
        val restX = w * 0.05f
        val restZ = 0.076f
        val restHalfH = 0.007f
        addShadow("BrushRestShadow", DeskCraft.shadow(DeskCraft.REST_HALF_LONG, 0.009f, 0.018f, square = 2f, turn = DeskCraft.REST_TURN), Vector3(restX, on, restZ))
        addPart("BrushRestMountain", DeskCraft.brushRest(restX), Vector3(restX, ledge, restZ), material = thingSkin)

        // The brush lies in the saddle between two peaks, clear of the inkstone.
        val brushY = ledge + restHalfH * 2f + 0.0102f
        val brushCenterX = restX + 0.012f
        val brushZ = restZ
        addShadow("BrushShadow", DeskCraft.shadow(0.145f, 0.0035f, 0.012f, square = 2f, strength = 0.75f), Vector3(brushCenterX + 0.012f, on + 0.0002f, brushZ + 0.006f))
        addPart("RestingBrushShaft", buildCylinderX(0.110f, 0.0056f, 0x3e2812, 0x9a6f37, segs = 16), Vector3(brushCenterX, brushY, brushZ))
        // The bamboo's two joints and the dark cap at its end.
        val joint = buildCylinderX(0.0016f, 0.0059f, 0x2a1a0c, 0x6a4a22, segs = 16)
        for ((i, at) in listOf(-0.045f, 0.052f).withIndex()) addPart("RestingBrushJoint$i", joint, Vector3(brushCenterX + at, brushY, brushZ))
        addPart("RestingBrushCap", buildCylinderX(0.007f, 0.0062f, 0x120c08, 0x40291a, segs = 16), Vector3(brushCenterX - 0.106f, brushY, brushZ))
        addPart("RestingBrushFerrule", buildCylinderX(0.012f, 0.0063f, 0x191614, 0x352f2a, segs = 16), Vector3(brushCenterX + 0.112f, brushY, brushZ))
        addPart("RestingBrushTip", buildConeX(0.028f, 0.0064f, 0x0d0b0a, 0x26211d, segs = 14, pointRight = true), Vector3(brushCenterX + 0.124f, brushY, brushZ))

        // The water bowl and the seals stand here too; they are put there by the stage.
        addShadow("BowlShadow", DeskCraft.shadow(DeskCraft.BOWL_R * 0.82f, DeskCraft.BOWL_R * 0.82f, 0.024f, square = 2f), Vector3(DeskLayout.BOWL_X, on, DeskLayout.SEAL_Z))
        val seal = DeskCraft.shadow(DeskSeals.HALF_M, DeskSeals.HALF_M, 0.05f, square = 5f)
        sealShade = addShadow("SealShadow", seal, Vector3(DeskLayout.SEAL_X, on, DeskLayout.SEAL_Z))
        addShadow("SecondSealShadow", seal, Vector3(DeskLayout.SECOND_SEAL_X, on, DeskLayout.SEAL_Z))

        // One petal that has fallen from somewhere.
        val petalAt = Vector3(0.175f, DeskLayout.TABLE_TOP, 0.208f)
        addShadow("PetalShadow", DeskCraft.shadow(0.008f, 0.010f, 0.004f, square = 2f, strength = 0.8f), Vector3(petalAt.x, petalAt.y + 0.0005f, petalAt.z))
        addPart("FallenPetal", DeskCraft.petal(petalAt.x), Vector3(petalAt.x, petalAt.y + 0.0006f, petalAt.z), material = thingSkin)

        // A hand can take it up: the flying brush is held here, its handle to its hairs along x.
        val wide = 0.262f / (HandModel.BRUSH_END + HandModel.BRUSH_TIP)
        brushRest = BrushAt(P3(c.x + brushCenterX - 0.11f + HandModel.BRUSH_END * wide, c.y + brushY, c.z + brushZ), P3(1f, 0f, 0f), wide)

        addTable(c.y)
        addScrolls()

        PaintedBatchRenderer.setTransform(root, pos = Vector3(c.x, c.y, c.z))
        addEntity(root)
    }

    /** The table that carries the tray, down to the floor [height] below the middle of the sheet. */
    private fun addTable(height: Float) {
        floorBelow = height
        addPart("DeskTop", DeskCraft.tableTop(), Vector3.ZERO, material = wood, order = SURFACE)
        val top = DeskLayout.TABLE_TOP
        val leg = legHalf(height)
        legLaid = leg
        for ((i, side) in listOf(-1f, 1f).withIndex()) for ((j, z) in listOf(-0.11f, 0.23f).withIndex()) {
            val x = side * (DeskLayout.TABLE_HALF_W - 0.06f)
            legs += addPart("DeskLeg$i$j", DeskCraft.leg(0.022f, leg, x), Vector3(x, leg - height, z), material = wood, order = SURFACE) to Vector3(x, 0f, z)
        }
        standOn(rise)
    }

    /** The desk stands [rise] higher than it is laid out: its legs still end on the floor. */
    fun standOn(rise: Float) {
        this.rise = rise
        val half = legHalf(floorBelow + rise)
        for ((leg, at) in legs) {
            PaintedBatchRenderer.setTransform(leg, pos = Vector3(at.x, half - floorBelow - rise, at.z), scale = Vector3(1f, half / legLaid, 1f))
        }
    }

    private fun addScrolls() {
        val left = DeskLayout.blankSlot(0).x
        val right = DeskLayout.finishedSlot(DeskLayout.ROOM / 2, DeskLayout.ROOM).x
        blank = shared("ScrollBlank", DeskCraft.roll(sealed = false, atX = left))
        loose = shared("ScrollLoose", DeskCraft.roll(sealed = false, atX = left, loose = true))
        plain = shared("ScrollPlain", DeskCraft.roll(sealed = false, atX = right))
        sealed = shared("ScrollSealed", DeskCraft.roll(sealed = true, atX = right))
        closedBlank = scroll(blank!!)
        closedSealed = scroll(sealed!!)
        // One shadow for the whole pile, and one for each place on the shelf.
        val pile = (0 until DeskLayout.BLANKS).map { DeskLayout.blankSlot(it).x }
        val long = DeskLayout.ROD_HALF_M * DeskLayout.SMALL
        val at = DeskLayout.blankSlot(0)
        addShadow(
            "PileShadow", DeskCraft.shadow((pile.max() - pile.min()) * 0.5f + DeskLayout.ROLL_R * 0.8f, long, 0.035f, square = 6f),
            Vector3((pile.max() + pile.min()) * 0.5f, DeskLayout.TABLE_TOP + 0.0006f, at.z),
        )
        val one = DeskCraft.shadow(DeskLayout.ROLL_R * 0.7f, long * 0.97f, DeskLayout.ROLL_R, square = 6f)
        for (i in 0 until DeskLayout.ROOM) {
            // Each a hair higher than the one before: two shadows never share a plane.
            val y = DeskLayout.TABLE_TOP + 0.0007f + i * 0.00002f
            rollShades += addShadow("ShelfShadow$i", one, Vector3(at.x, y, at.z)).also { it.enabled = false }
        }
        for (i in 0 until DeskLayout.BLANKS) {
            blanks += scroll(if (i == DeskLayout.BLANKS - 1) loose!! else blank!!).also { placeBlank(it, i, 0f) }
        }
    }

    /** No two rolls of the pile are quite alike: a little shorter, thinner, askew. */
    private fun placeBlank(entity: Entity, i: Int, up: Float) =
        place(entity, DeskLayout.blankSlot(i), up, BLANK_LONG[i % BLANK_LONG.size], BLANK_THICK[i % BLANK_THICK.size], BLANK_ASKEW[i % BLANK_ASKEW.size])

    private fun shared(name: String, data: PreparedMeshData): Shared =
        Shared(PaintedBatchRenderer.uploadMesh(data, "inkweaver_desk_$name").also { meshes += it })

    private fun scroll(of: Shared): Entity {
        val one = group("InkDeskScroll")
        val entity = ModelEntity(of.mesh, thingSkin).apply {
            setName("InkDeskScrollPart")
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, THING)
            components[ModelComponent::class.java]?.isVisible = visibleNow
        }
        one.addChild(entity)
        entities += entity
        return one
    }

    private fun discard(one: Entity) {
        entities.removeAll(one.getChildren().toSet())
        one.destroy(true)
    }

    private fun place(entity: Entity, at: RollPose, up: Float = 0f, long: Float = 1f, thick: Float = 1f, askew: Float = 0f) =
        PaintedBatchRenderer.setTransform(
            // A thinner one still lies on the wood or on those under it.
            entity, pos = Vector3(at.x, at.y + up - (1f - thick) * DeskLayout.ROLL_R, at.z), eulerDeg = EulerAngles(0f, 90f * at.along + askew, 0f),
            scale = Vector3(at.length * long, thick, thick),
        )

    /** The desk as it is at this moment, with the scroll in flight at [pose]. */
    fun show(desk: ScrollDesk, pose: RollPose?) {
        val open = desk.step == DeskStep.OPEN || desk.step == DeskStep.STAMPED
        frame.enabled = open
        val unrolling = pose != null && pose.open >= 0f
        val closed = pose != null && !unrolling
        rodsThere = open || unrolling
        standRods(if (unrolling) pose!!.open else 1f)
        showRods()
        closedBlank.enabled = closed && !desk.flightSealed
        closedSealed.enabled = closed && desk.flightSealed
        pose?.let {
            fly(closedBlank, it)
            fly(closedSealed, it)
        }
        // The top one of the blank pile is the one that is on its way.
        blanks.lastOrNull()?.enabled = !desk.blankAway
        if (desk.shelf != shelf) {
            shelf = desk.shelf
            val there = shelf.map { it.id }.toSet()
            lying.keys.filter { it !in there }.forEach { discard(lying.remove(it)!!) }
            for (one in shelf) lying.getOrPut(one.id) { scroll(if (one.kept.sealed) sealed!! else plain!!) }
            rollShades.forEachIndexed { i, shade ->
                shade.enabled = i < shelf.size
                if (i < shelf.size) {
                    val at = DeskLayout.finishedSlot(i, shelf.size)
                    PaintedBatchRenderer.setTransform(shade, pos = Vector3(at.x, DeskLayout.TABLE_TOP + 0.0007f + i * 0.00002f, at.z))
                }
            }
            standShelf()
        }
    }

    private fun showRods() {
        leftRod.enabled = rodsThere && !rodsAway
        rightRod.enabled = rodsThere && !rodsAway
    }

    /** [open] 0 both rods side by side in the middle, 1 at the sheet's edges. */
    private fun standRods(open: Float) {
        val half = maxOf(ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f * open, CocoonMotion.ROD_RADIUS)
        PaintedBatchRenderer.setTransform(leftRod, pos = Vector3(-half, 0f, CocoonMotion.ROD_FORWARD))
        PaintedBatchRenderer.setTransform(rightRod, pos = Vector3(half, 0f, CocoonMotion.ROD_FORWARD))
    }

    /** The closed scroll lies on the desk and stands up as it comes to the sheet, between whose edges it then opens. */
    private fun fly(entity: Entity, at: RollPose) {
        val up = 1f - at.along
        val upright = CocoonMotion.ROD_HALF_HIGH / DeskLayout.ROD_HALF_M
        PaintedBatchRenderer.setTransform(
            entity,
            pos = Vector3(at.x, at.y - up * ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f, at.z),
            eulerDeg = EulerAngles(0f, 90f * at.along, 90f * up),
            scale = Vector3(at.length * (1f + (upright - 1f) * up), 1f, 1f),
        )
    }

    /** The scroll pointed at rises a little, so that one sees it can be taken; the others sink back. */
    fun lift(pointed: Int?, dtSec: Float) {
        if (pointed != null) raised.getOrPut(pointed) { 0f }
        if (raised.isEmpty()) return
        val step = LIFT_M * dtSec.coerceIn(0f, 0.05f) / LIFT_SEC
        for (id in raised.keys.toList()) {
            val now = raised.getValue(id)
            raised[id] = if (id == pointed) (now + step).coerceAtMost(LIFT_M) else now - step
        }
        standShelf()
        blanks.lastOrNull()?.let { placeBlank(it, DeskLayout.BLANKS - 1, raised[DeskFlow.BLANK]?.coerceAtLeast(0f) ?: 0f) }
        raised.values.removeAll { it <= 0f }
    }

    private fun standShelf() = shelf.forEachIndexed { i, one ->
        lying[one.id]?.let { place(it, DeskLayout.finishedSlot(i, shelf.size), raised[one.id]?.coerceAtLeast(0f) ?: 0f) }
    }

    /** [backed] is false while the sheet is on its way: what backs it would hide it as it sinks. */
    fun setVisible(show: Boolean, opacity: Float = 1f, backed: Boolean = true, rods: Boolean = true) {
        // The way in's own rods have left from here: these would stay behind them as two seams.
        rodsAway = !rods
        showRods()
        backing?.enabled = backed
        // Desk and frame go as the timeline says, and come back the same way.
        val eff = if (show) opacity else 0f
        val vis = eff > 0.02f
        if (vis != visibleNow || vis) {
            visibleNow = vis
            for (e in entities) e.components[ModelComponent::class.java]?.isVisible = vis
            for (m in materials) {
                m.setOpacity(eff)
                if (m !== shadeInk) m.setDepthWrite(writesDepth(eff))
            }
        }
    }

    fun release() {
        entities.forEach { it.destroy(true) }; entities.clear(); legs.clear()
        materials.forEach { it.close() }; materials.clear()
        meshes.forEach { it.close() }; meshes.clear()
        textures.forEach { it.close() }; textures.clear()
    }

    private fun solid() = PaintedBatchRenderer.makeMaterial(
        tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
        culling = MaterialCullingMode.BACK, depthWrite = true, opacity = 1f,
    )

    private val sampler by lazy { WorldTextures.makeClampSampler() }

    /** A material with one of the desk's painted pictures; without it the desk is still there, only plain. */
    private fun skin(context: Context, picture: Int, name: String): UnlitMaterial {
        val material = solid().also { materials += it }
        try {
            val bitmap = BitmapFactory.decodeResource(context.resources, picture, BitmapFactory.Options().apply { inScaled = false })
            val texture = WorldTextures.uploadBitmap(bitmap, name).also { textures += it }
            material.setBaseColorTextureParameter(MaterialTextureParameter(texture, sampler))
        } catch (failure: Exception) {
            Log.w("PaperDeskProp", "Could not paint $name", failure)
        }
        return material
    }

    private fun addPart(
        name: String, data: PreparedMeshData, pos: Vector3, euler: EulerAngles = EulerAngles(0f, 0f, 0f), parent: Entity = root,
        material: UnlitMaterial? = null, order: Int = THING,
    ): Entity {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_desk_$name").also { meshes += it }
        val mat = material ?: solid().also { materials += it }
        val ent = ModelEntity(mesh, mat).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, order)
        }
        PaintedBatchRenderer.setTransform(ent, pos = pos, eulerDeg = euler)
        parent.addChild(ent)
        entities += ent
        return ent
    }

    private val shadeInk by lazy {
        PaintedBatchRenderer.makeMaterial(
            tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.NONE, depthWrite = false, opacity = 1f,
        ).also { materials += it }
    }

    private fun addShadow(name: String, data: PreparedMeshData, pos: Vector3, euler: EulerAngles = EulerAngles(0f, 0f, 0f), parent: Entity = root) =
        addPart(name, data, pos, euler, parent, shadeInk, SHADE)

    companion object {
        /** A faint desk must not cut away what is behind it: only a solid one writes depth. */
        fun writesDepth(opacity: Float): Boolean = opacity >= 0.999f

        /** The wood is painted first, the shadows on it next, the things over both. */
        private const val SURFACE = 93
        private const val SHADE = 94
        private const val THING = 95
        private val BLANK_LONG = floatArrayOf(1f, 0.94f, 0.985f, 0.92f, 0.965f)
        private val BLANK_THICK = floatArrayOf(1f, 0.95f, 0.98f, 0.92f, 0.96f)
        private val BLANK_ASKEW = floatArrayOf(-1.5f, 1.2f, 0.4f, 2.2f, -2.4f)
        private const val LIFT_M = 0.015f
        private const val LIFT_SEC = 0.2f

        private fun toLin(v: Float): Float = if (v <= 0.04045f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

        private fun linRgb(hex: Int): FloatArray = floatArrayOf(
            toLin(((hex shr 16) and 0xFF) / 255f),
            toLin(((hex shr 8) and 0xFF) / 255f),
            toLin((hex and 0xFF) / 255f),
        )

        private fun rgbColor(hex: Int, alpha: Float = 1f): Color4 {
            val l = linRgb(hex)
            return Color4(l[0], l[1], l[2], alpha)
        }

        /** The shape of a blank roll, for the light that shows it can be taken. */
        /** Half the length of a leg of the desk whose sheet has its middle [height] above the floor. */
        internal fun legHalf(height: Float): Float = (height + DeskLayout.TABLE_TOP - DeskCraft.TABLE_THICK) * 0.5f

        internal fun buildScroll(sealed: Boolean): PreparedMeshData = DeskCraft.roll(sealed, atX = 0f)

        internal fun buildBox(hx: Float, hy: Float, hz: Float, darkHex: Int, lightHex: Int): PreparedMeshData {
            val cDark = rgbColor(darkHex)
            val cLight = rgbColor(lightHex)
            val p = listOf(
                Vector3(-hx, -hy, hz), Vector3(hx, -hy, hz), Vector3(hx, hy, hz), Vector3(-hx, hy, hz),
                Vector3(-hx, -hy, -hz), Vector3(hx, -hy, -hz), Vector3(hx, hy, -hz), Vector3(-hx, hy, -hz),
            )
            val c = listOf(cDark, cDark, cLight, cLight, cDark, cDark, cLight, cLight)
            val uv = List(8) { Vector2(0.5f, 0.5f) }
            val idx = listOf(
                0, 1, 2, 0, 2, 3,
                5, 4, 7, 5, 7, 6,
                3, 2, 6, 3, 6, 7,
                4, 5, 1, 4, 1, 0,
                1, 5, 6, 1, 6, 2,
                4, 0, 3, 4, 3, 7,
            )
            return PreparedMeshData(MeshModel(positions = p, triangleIndices = idx, normals = null, uv0 = uv, colors = c), BoundingBox(Vector3.ZERO, Vector3(hx, hy, hz)))
        }

        internal fun buildCylinderX(halfLen: Float, r: Float, darkHex: Int, lightHex: Int, segs: Int = 20): PreparedMeshData {
            val cDarkL = linRgb(darkHex)
            val cLightL = linRgb(lightHex)
            val cDark = Color4(cDarkL[0], cDarkL[1], cDarkL[2], 1f)
            val pos = ArrayList<Vector3>(segs * 2 + 2)
            val col = ArrayList<Color4>(segs * 2 + 2)
            val uv = ArrayList<Vector2>(segs * 2 + 2)
            val idx = ArrayList<Int>(segs * 12)
            for (i in 0 until segs) {
                val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                val cy = cos(a) * r; val cz = sin(a) * r
                val t = (0.5f + 0.5f * cos(a)).coerceIn(0f, 1f)
                val colV = Color4(
                    cDarkL[0] + (cLightL[0] - cDarkL[0]) * t,
                    cDarkL[1] + (cLightL[1] - cDarkL[1]) * t,
                    cDarkL[2] + (cLightL[2] - cDarkL[2]) * t,
                    1f,
                )
                pos += Vector3(-halfLen, cy, cz); col += colV; uv += Vector2(0.5f, 0.5f)
                pos += Vector3(halfLen, cy, cz); col += colV; uv += Vector2(0.5f, 0.5f)
            }
            val cLeft = pos.size; pos += Vector3(-halfLen, 0f, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            val cRight = pos.size; pos += Vector3(halfLen, 0f, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                val l0 = i * 2; val r0 = l0 + 1; val l1 = n * 2; val r1 = l1 + 1
                idx += l0; idx += l1; idx += r1
                idx += l0; idx += r1; idx += r0
                idx += cLeft; idx += l1; idx += l0
                idx += cRight; idx += r0; idx += r1
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col), BoundingBox(Vector3.ZERO, Vector3(halfLen, r, r)))
        }

        /** Small turned knob finial (brass collar + rounded dark wood/horn bead) extending along `sign * +X`. */
        internal fun buildKnobX(sign: Float, baseR: Float, segs: Int = 18): PreparedMeshData {
            val rings = listOf(
                Triple(0.000f, baseR * 0.92f, 0x7b5c2c), // satin brass collar base
                Triple(0.007f, baseR * 0.72f, 0xa8823f), // collar waist
                Triple(0.015f, baseR * 1.18f, 0x3b2416), // rounded bead shoulder
                Triple(0.024f, baseR * 1.24f, 0x623d26), // bead equator
                Triple(0.032f, baseR * 0.88f, 0x331e12), // bead crown
                Triple(0.038f, baseR * 0.25f, 0x24140b), // dome tip
            )
            val pos = ArrayList<Vector3>(rings.size * segs + 2)
            val col = ArrayList<Color4>(rings.size * segs + 2)
            val uv = ArrayList<Vector2>(rings.size * segs + 2)
            val idx = ArrayList<Int>(rings.size * segs * 6)
            for ((dx, r, hex) in rings) {
                val baseL = linRgb(hex)
                for (i in 0 until segs) {
                    val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                    val k = 0.72f + 0.35f * (0.5f + 0.5f * cos(a))
                    pos += Vector3(sign * dx, cos(a) * r, sin(a) * r)
                    col += Color4((baseL[0] * k).coerceAtMost(1f), (baseL[1] * k).coerceAtMost(1f), (baseL[2] * k).coerceAtMost(1f), 1f)
                    uv += Vector2(0.5f, 0.5f)
                }
            }
            val tipCenter = pos.size
            pos += Vector3(sign * 0.040f, 0f, 0f); col += rgbColor(0x24140b); uv += Vector2(0.5f, 0.5f)
            val baseCenter = pos.size
            pos += Vector3(0f, 0f, 0f); col += rgbColor(0x24140b); uv += Vector2(0.5f, 0.5f)
            for (ring in 0 until rings.lastIndex) {
                for (i in 0 until segs) {
                    val n = (i + 1) % segs
                    val a0 = ring * segs + i; val a1 = ring * segs + n
                    val b0 = (ring + 1) * segs + i; val b1 = (ring + 1) * segs + n
                    if (sign > 0f) {
                        idx += a0; idx += b1; idx += b0; idx += a0; idx += a1; idx += b1
                    } else {
                        idx += a0; idx += b0; idx += b1; idx += a0; idx += b1; idx += a1
                    }
                }
            }
            val lastRing = rings.lastIndex * segs
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                if (sign > 0f) {
                    idx += tipCenter; idx += lastRing + i; idx += lastRing + n
                    idx += baseCenter; idx += n; idx += i
                } else {
                    idx += tipCenter; idx += lastRing + n; idx += lastRing + i
                    idx += baseCenter; idx += i; idx += n
                }
            }
            return PreparedMeshData(
                MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
                BoundingBox(Vector3(sign * 0.02f, 0f, 0f), Vector3(0.022f, baseR * 1.25f, baseR * 1.25f)),
            )
        }

        internal fun buildDiscY(r: Float, h: Float, darkHex: Int, lightHex: Int, segs: Int = 20): PreparedMeshData {
            val cDark = rgbColor(darkHex)
            val cLight = rgbColor(lightHex)
            val hy = h * 0.5f
            val pos = ArrayList<Vector3>(segs * 2 + 2)
            val col = ArrayList<Color4>(segs * 2 + 2)
            val uv = ArrayList<Vector2>(segs * 2 + 2)
            val idx = ArrayList<Int>(segs * 12)
            for (i in 0 until segs) {
                val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                val cx = cos(a) * r; val cz = sin(a) * r
                pos += Vector3(cx, -hy, cz); col += cDark; uv += Vector2(0.5f, 0.5f)
                pos += Vector3(cx, hy, cz); col += cLight; uv += Vector2(0.5f, 0.5f)
            }
            val cBot = pos.size; pos += Vector3(0f, -hy, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            val cTop = pos.size; pos += Vector3(0f, hy, 0f); col += cLight; uv += Vector2(0.5f, 0.5f)
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                val b0 = i * 2; val t0 = b0 + 1; val b1 = n * 2; val t1 = b1 + 1
                idx += b0; idx += t1; idx += b1; idx += b0; idx += t0; idx += t1
                idx += cBot; idx += b0; idx += b1
                idx += cTop; idx += t1; idx += t0
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col), BoundingBox(Vector3.ZERO, Vector3(r, hy, r)))
        }

        internal fun buildConeX(len: Float, baseR: Float, darkHex: Int, lightHex: Int, segs: Int = 12, pointRight: Boolean = false): PreparedMeshData {
            val s = if (pointRight) 1f else -1f
            val cDark = rgbColor(darkHex)
            val cLight = rgbColor(lightHex)
            val pos = ArrayList<Vector3>(segs + 2)
            val col = ArrayList<Color4>(segs + 2)
            val uv = ArrayList<Vector2>(segs + 2)
            val idx = ArrayList<Int>(segs * 6)
            pos += Vector3(s * len, 0f, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            pos += Vector3(0f, 0f, 0f); col += cLight; uv += Vector2(0.5f, 0.5f)
            for (i in 0 until segs) {
                val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                pos += Vector3(0f, cos(a) * baseR, sin(a) * baseR)
                col += if (cos(a) > 0f) cLight else cDark
                uv += Vector2(0.5f, 0.5f)
            }
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                if (pointRight) {
                    idx += 0; idx += 2 + i; idx += 2 + n
                    idx += 1; idx += 2 + n; idx += 2 + i
                } else {
                    idx += 0; idx += 2 + n; idx += 2 + i
                    idx += 1; idx += 2 + i; idx += 2 + n
                }
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col), BoundingBox(Vector3(s * len * 0.5f, 0f, 0f), Vector3(len * 0.5f, baseR, baseR)))
        }
    }
}