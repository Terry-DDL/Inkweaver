package dev.inkweaver.app.paint

import kotlin.math.hypot
import com.pico.spatial.core.math.Color4
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.touch.HandThing
import dev.inkweaver.app.touch.corners
import dev.inkweaver.app.content.VisitStory
import dev.inkweaver.app.touch.ThingAir
import dev.inkweaver.app.form.Face
import dev.inkweaver.app.form.DesignKind
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.content.warmedContour
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.sound.SoundEvent
import dev.inkweaver.app.touch.Flock
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.LifeWorldFx
import dev.inkweaver.app.touch.Litter
import dev.inkweaver.app.touch.TouchEvent
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchNumbers
import dev.inkweaver.app.touch.TouchReaction
import dev.inkweaver.app.touch.TouchShape
import dev.inkweaver.app.touch.TouchTarget
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.Choice
import dev.inkweaver.app.form.choicesOf
import dev.inkweaver.app.form.choicesOfRules
import kotlin.math.roundToInt
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * One world on the stage with everything that belongs only to it. It is mounted, shown and released on its own. What all
 * worlds share, such as sky and ground, stays in [SharedEnvironment].
 */
internal class MountedWorld(
    private val environment: SharedEnvironment,
    private val drawOrderGroup: DrawOrderGroup,
    private val origin: Vector3,
    prepared: PreparedKitScene,
) {
    val ground: Ground = prepared.ground
    val palette = prepared.palette
    val terrain = prepared.terrain
    /** What stands in this world, for whatever else has to stand on its ground. */
    val obstacles = prepared.obstacles
    val underWater = prepared.palette.water != null
    val nearGround: NearGroundKey = prepared.nearGround.key

    /** A see-through twin of one solid ink part of the sculpture, for the moment when the drawing dissolves. */
    private class FadingInk(val of: MountedBatch, val entity: Entity, val material: UnlitMaterial)
    private class Reflection(val ink: Entity, val inkMat: UnlitMaterial, val color: Entity, val colorMat: UnlitMaterial, val triangles: Int)

    private val contourBatches = prepared.batches
    private val isRawDrawing = prepared.design == null
    private var drawingBreathZ = 1f
    private val group = BatchGroup("KitWorld").also { PaintedBatchRenderer.setTransform(it.rootEntity, pos = origin) }
    private val nearOutlines = MountedNearOutlines(group, drawOrderGroup)
    private val swellRoot = Entity().apply {
        setName("SculptureSwellRoot")
        PaintedBatchRenderer.setTransform(this, scale = Vector3(1f, 1f, FLAT))
    }.also { group.rootEntity.addChild(it) }
    /** The further subjects swell and dissolve with the first, but do not go where it goes (IW-66). */
    private val othersRoot = Entity().apply {
        setName("OtherSubjectsRoot")
        PaintedBatchRenderer.setTransform(this, scale = Vector3(1f, 1f, FLAT))
    }.also { group.rootEntity.addChild(it) }
    /** Each layer of the scenery stands on a root of its own, so that it can sink and rise. */
    private val sceneryRoots = PaintLayer.entries.filter { it != PaintLayer.SCULPTURE }.associateWith { layer ->
        Entity().apply { setName("Scenery_$layer") }.also { group.rootEntity.addChild(it) }
    }
    /** The subject's own contact shadow stays flat on the ground but follows the creature's place and turn (IW-30C). */
    private val subjectShadowRoot = Entity().apply { setName("SubjectShadowRoot") }.also { group.rootEntity.addChild(it) }
    private val lines = ArrayList<FadingInk>()
    private var skin: TextureResource? = null
    private var reflection: Reflection? = null
    private var petals: PetalEmitter? = null
    private var weatherCurtain: WeatherCurtain? = null
    private val isNight = prepared.palette == MoodPalette.NIGHT || prepared.palette == MoodPalette.DESERT_NIGHT
    private val isStorm = prepared.palette == MoodPalette.STORM || prepared.palette == MoodPalette.DESERT_STORM
    private val isSnow = prepared.palette == MoodPalette.SNOW || prepared.palette == MoodPalette.DESERT_SNOW || prepared.ground == Ground.SNOW
    private var seaLight: SeaLight? = null
    private val floats = prepared.sea?.floats == true
    private val currents = HashMap<PaintLayer, Current>()
    private val airField = AirField()
    private val roar = RoarWave()
    private var roaring = false
    /** The clock and the person's head of this frame, for a call that comes back from a companion. */
    private var clockSec = 0f
    private var personHead: FloatArray? = null
    private var prevOffsetY = 0f
    private var prevVertSpeed = 0f
    private var lastRunGustSec = -1f
    private var lastWaveGustBloom = -1f
    private val mistBatches = ArrayList<Pair<Int, MountedBatch>>()
    private class FieldMeta(
        val meanX: Float, val meanZ: Float, val meanRadius: Float, val seedFrac: Float, val isFlower: Boolean,
        private val poses: List<InstancePose>,
    ) {
        /** How far each copy lies down now, in steps, so that only a change is written. */
        private val lying = IntArray(poses.size)

        /** Each copy lies down as far as [down] says for its place, 0 upright to 1 flat. */
        fun press(batch: MountedInstancedBatch, down: (x: Float, z: Float) -> Float) {
            for ((i, pose) in poses.withIndex()) {
                val step = (down(pose.x, pose.z).coerceIn(0f, 1f) * CarpetMount.LIE_STEPS).roundToInt()
                if (step == lying[i]) continue
                lying[i] = step
                batch.instances.update(i.toString(), pose.toTransform(1f - CarpetMount.LIE_DEPTH * step / CarpetMount.LIE_STEPS))
            }
        }

        val ink = MountedTransform()
        val color = MountedTransform()

        fun inkAt(batch: MountedInstancedBatch, width: Float = 1f, height: Float = 1f) =
            ink.apply(batch.inkEntity, sx = width, sy = height, sz = width)

        fun colorAt(batch: MountedInstancedBatch, width: Float = 1f, height: Float = 1f, sway: Float = 0f) =
            color.apply(batch.colorEntity, opaque = batch.colorOpaqueEntity, x = sway, sx = width, sy = height, sz = width)
    }
    private val fieldMetas = HashMap<MountedInstancedBatch, FieldMeta>()
    private var heartGlowEnt: Entity? = null
    private var heartGlowMat: UnlitMaterial? = null
    private var heartGlowY: Float = (prepared.subjectRadius * 0.72f).coerceIn(0.45f, 1.85f)
    private var lastHandoverGlow: Float = 0f
    private var lastShine = 0f
    private var lastMistUpdateSec = -1f
    private var lastCurrentUpdateSec = -1f
    /** Where each static batch is placed, for what of it drifts. */
    private val pieces = LinkedHashMap<MountedBatch, MountedTransform>()

    /** The touchable things of this world and their invisible colliders (IW-16A). Mounted last, freed in [release]. */
    private val touchTargets: List<TouchTarget> = prepared.touchTargets
    private var touchColliders: TouchColliders? = null
    /** The world clock when it first stood, and the near things that have introduced themselves since (IW-240). */
    private var stoodAtSec = Float.NaN
    private var timeStoodSec = 0f
    private val introduced = HashSet<TouchTarget>()
    /** Empty in a release build. */
    private val debugScenery: List<Pair<String, FloatArray>> = debugSceneryOf(prepared)
    /** Bubbles that rise where the seabed is touched, reusing the pearl mesh. Null on land. */
    private var touchBubbles: TouchBubbles? = null
    private var lastSeabedTouch: TouchEvent? = null
    /** The darted directions of the touched school, computed once per touch. */
    private var lastSchoolTouch: TouchEvent? = null
    private val flocks = HashMap<MountedMover, Flock>()
    private val schoolTargets = HashMap<MoverFrames.School, TouchTarget>()
    private val moverTargets = HashMap<MountedMover, List<TouchTarget>>()
    private val moverReplies = HashMap<TouchTarget, Float>()
    private var lastAnimateSec: Float = Float.NaN
    private var lastRigUpdateSec: Float = -1f
    private var lastAmbientMoverSec = Float.NaN
    private var lastContourDistance = Float.NaN
    private var lastRigTouchRef: TouchEvent? = null
    private var avgFrameMs: Float = 16.6f

    /** The subject target, so a touch on a creature or still object feeds its life plan as well as any turn. */
    private val otherTargets = prepared.others.map { it.target }
    private val scenerySubject = prepared.design?.parts?.isEmpty() == true
    private val subjectTarget: TouchTarget? =
        touchTargets.firstOrNull { (it.kind == TouchKind.CREATURE || it.kind == TouchKind.SUBJECT) && it !in otherTargets }
    /** Procedural leg/wing/tail rig bound to dynamic sculpture batches (IW-35). Active only while moving. */
    private val partRig: PreparedPartRig? = prepared.partRig
    /** Drives both moving and still subjects, plus the person's own drawing before AI answers (IW-34/IW-39/IW-40). */
    private val life: CreatureLife? = if (scenerySubject) null else prepared.design?.let {
        val fa = subjectTarget?.frontAngle ?: dev.inkweaver.app.form.BodyFront.angle(it)
        CreatureLife(it, prepared.subjectRadius, prepared.obstacles, prepared.seed, frontX = subjectTarget?.frontX?.takeIf { f -> f != 0f } ?: 1f, legCount = partRig?.rig?.legCount ?: 0, frontAngle = fa)
    } ?: if (subjectTarget != null) CreatureLife.forRawDrawing(prepared.subjectRadius) else null
    init { life?.let { it.firstSeen = prepared.design != null; it.comesNearer = true } }
    /** True when the mounted subject translates across the world under its motion plan (IW-39: never gated by kind). */
    val creatureMoves: Boolean = life?.canMove == true
    private val fixedSubjectFacing = prepared.design?.let { CreatureLife.rigid(it) } == true
    private val subjectRadius = prepared.subjectRadius
    /** The design's own steps answer a touch on the whole subject. */
    private val stepsAnswer = prepared.design?.life?.touch.isNullOrEmpty().not()
    /** The batches of further subjects that hang from a root of their own. */
    private val ownRoots = HashMap<String, Entity>()
    /** Rules run only while the world stands. */
    private val standingState = StandingState()
    private val standing get() = standingState.active

    /** Read-only pose magnitude used by debug latency checks to detect the first frame of visible motion. */
    fun subjectPoseKey(): Float {
        val l = life ?: return 0f
        return kotlin.math.abs(l.offsetX) + kotlin.math.abs(l.offsetY) + kotlin.math.abs(l.offsetZ) +
            kotlin.math.abs(l.pitchDeg) + kotlin.math.abs(l.rollDeg) + kotlin.math.abs(l.rollSpinDeg) +
            kotlin.math.abs(l.scaleMul - 1f) + kotlin.math.abs(l.squashY - 1f) + kotlin.math.abs(subjectTurn)
    }
    private val subjectGlowRgb = PaintedWorld.subjectGlowRgb(prepared.design)
    private val subjectTranslucent = PaintedWorld.isTranslucentSubject(prepared.design)
    /** Painted world effects triggered by `LifePlayer.worldFx` (IW-34). */
    private val lifeFx = LifeFxLayer(group, swellRoot, drawOrderGroup, environment, prepared.palette, prepared.subjectRadius, subjectGlowRgb, subjectTranslucent,
        Litter.of(prepared.ground, underWater),
        hardAir = prepared.layout?.land?.summit == true || prepared.ground == Ground.CLOUD || isSnow || isNight ||
            underWater || prepared.ground == Ground.WATER,
    )
    /** The further subjects of the drawing (IW-43). */
    private val others: List<SubjectStage> = prepared.others.mapIndexed { n, other ->
        SubjectStage(
            group, othersRoot, drawOrderGroup, environment, other, prepared.batches, lifeFx, prepared.obstacles, prepared.seed + n + 1,
            onCall = { voice, size, gain, at, mouth, facing ->
                // A companion's call stirs the grass beside it, and a great one roars from its own head.
                airField.pulse(at[0], at[2], strength = (0.42f + gain * 0.58f).coerceIn(0.25f, 1f), durationSec = 0.85f, freqHz = 3.8f)
                if (standing) roar.call(voice.family, size, gain, at[0], at[2], mouth, personHead, clockSec, facing)
                if (voice.family != dev.inkweaver.app.form.VoiceFamily.NONE) onSubjectVoice?.invoke(voice, size, gain, at)
            },
            onFxSound = { action -> LifeWorldFx.soundFor(action)?.let { onFxSound?.invoke(it) } },
        )
    }
    private val avoidance = AvoidancePositions(others.size + 1, others.size)
    private val round = List((others.size - 1).coerceAtLeast(0) + if (subjectTarget != null) 1 else 0) { FloatArray(3) }
    private val companionColliders = Array(others.size) { TransformChanges() }

    /** The walking pose of the first sculpture; [acts] writes it to the meshes. */
    private val rig = RigDrive(partRig)
    private val rigPose = rig.pose
    private var rigChanged = false
    /** The rules of the subject and the scenery (IW-43). */
    private val acts = ActStage(
        group, swellRoot, drawOrderGroup, environment, prepared.acts, prepared.batches, prepared.fields, lifeFx, rigPose,
        playStep = { life?.play(it) },
        subjectPlace = {
            floatArrayOf(
                if (creatureMoves) life?.offsetX ?: 0f else 0f,
                if (creatureMoves) life?.offsetY ?: 0f else 0f,
                if (creatureMoves) life?.offsetZ ?: 0f else 0f,
                if (creatureMoves && life != null) life.yaw else subjectTurn,
                life?.scale ?: 1f,
            )
        },
        onFxSound = { action -> LifeWorldFx.soundFor(action)?.let { onFxSound?.invoke(it) } },
        subjectLightRgb = subjectGlowRgb,
        translucentSubject = subjectTranslucent,
        fixedSubjectFacing = fixedSubjectFacing,
    )
    /** What is not alive still gives way to the person's air and heeds them (IW-95). */
    private val thing: ThingAir? = prepared.design?.takeIf { it.kind == DesignKind.OBJECT && !CreatureLife.isAlive(it) }?.let { design ->
        val drawn = prepared.batches.filter { it.batch.layer == PaintLayer.SCULPTURE && it.batch.subject == 0 }.mapNotNull { ActBox.of(it.batch.positions) }
        if (drawn.isEmpty()) return@let null
        val bottom = drawn.minOf { it.minY }
        ThingAir.of(
            design.parts, design.effectiveLife().effectiveMaterial(design),
            width = maxOf(drawn.maxOf { it.maxX } - drawn.minOf { it.minX }, drawn.maxOf { it.maxZ } - drawn.minOf { it.minZ }),
            height = drawn.maxOf { it.maxY } - bottom, bottom = bottom, heed = design.effectiveLife().heed, seed = prepared.seed,
        )
    }
    private var thingMoved = false
    /** Short grass round the person, who starts where the stage has its eyes (IW-204). */
    private val carpet = prepared.carpet?.let { CarpetMount(it.first, -origin.x, -origin.z) }
    private var debugWalkPhase: Float? = null
    private var lastFollowX = 0f
    private var lastFollowY = Float.NaN
    private var lastFollowZ = 0f
    private var lastFollowScale = Float.NaN
    private val subjectPlacement = MountedTransform()
    private val othersPlacement = MountedTransform()
    private val shadowPlacement = MountedTransform()
    /** Rest axle height (m) for rolling objects so rotation spins cleanly in place on the ground instead of cartwheeling. */
    private val rollAxleY: Float = run {
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (b in contourBatches) {
            if (b.batch.layer != PaintLayer.SCULPTURE || b.batch.subject != 0) continue
            val pos = b.batch.positions
            var i = 1
            while (i < pos.size) { if (pos[i] < minY) minY = pos[i]; if (pos[i] > maxY) maxY = pos[i]; i += 3 }
        }
        if (minY <= maxY) ((minY + maxY) * 0.5f).coerceAtLeast(0.25f) else prepared.subjectRadius.coerceAtLeast(0.4f)
    }
    /** Called from where the creature is when it should call out (IW-30/IW-40). */
    private var onVoice: (() -> Unit)? = null
    private var onSubjectVoice: ((dev.inkweaver.app.form.LifeVoice, Float, Float, FloatArray?) -> Unit)? = null
    private var onMotionCue: ((dev.inkweaver.app.sound.SoundCue) -> Unit)? = null
    private var motionJitterSeed = prepared.seed.toInt()
    /** Called when a world FX cue wants a gentle one-shot sound (IW-34). */
    private var onFxSound: ((SoundEvent) -> Unit)? = null
    /** This subject's voice, so the stage plays the right recording from where it is (IW-30). */
    val creatureVoice: dev.inkweaver.app.form.Voice? = prepared.design?.takeIf { it.nature.moves }?.nature?.voice

    /** Attaches the one-shot voice sink for this world's living subject. */
    fun onCreatureVoice(listener: () -> Unit) { onVoice = listener }

    /** Attaches the shaped `LifeVoice` call sink (IW-40). */
    fun onSubjectVoice(listener: (dev.inkweaver.app.form.LifeVoice, Float, Float, FloatArray?) -> Unit) { onSubjectVoice = listener }

    /** Attaches the shaped motor foley sink (IW-40). */
    fun onMotionSound(listener: (dev.inkweaver.app.sound.SoundCue) -> Unit) { onMotionCue = listener }

    /** Attaches the one-shot sound sink for this world's painted life effects (IW-34). */
    fun onLifeFxSound(listener: (SoundEvent) -> Unit) { onFxSound = listener }

    /** Starts one painted world effect at the subject's current position (used by [life] and debug extras). */
    fun triggerLifeFx(action: LifeAction, timeSec: Float): Boolean {
        // Asked for from outside; what the being does of its own accord goes through [showLifeFx].
        return showLifeFx(action, timeSec, asked = true)
    }

    private fun showLifeFx(action: LifeAction, timeSec: Float, asked: Boolean = false): Boolean {
        val x = if (creatureMoves) life?.offsetX ?: 0f else 0f
        val y = if (creatureMoves) life?.offsetY ?: 0f else 0f
        val z = if (creatureMoves) life?.offsetZ ?: 0f else 0f
        val started = lifeFx.trigger(action, x, y, z, timeSec, asked)
        if (started) LifeWorldFx.soundFor(action)?.let { onFxSound?.invoke(it) }
        return started
    }

    /** Read-only body state snapshot for debug verification (unused in release builds). */
    fun debugBodySnapshot(): DebugBodySnapshot {
        val ox = if (creatureMoves) life?.offsetX ?: 0f else 0f
        val oy = if (creatureMoves) life?.offsetY ?: 0f else 0f
        val oz = if (creatureMoves) life?.offsetZ ?: 0f else 0f
        val yaw = if (creatureMoves && life != null) life.yaw else subjectTurn
        val cy = kotlin.math.cos(yaw); val sy = kotlin.math.sin(yaw)
        val sc = (life?.scale ?: 1f) * (life?.scaleMul ?: 1f) * sculptureScale.y
        val rigRef = partRig?.rig
        val legCount = rigRef?.legCount ?: 0
        val feet = FloatArray(legCount * 3)
        var minFootY = Float.POSITIVE_INFINITY
        if (rigRef != null && legCount > 0) {
            for (i in 0 until legCount) {
                val pts = rigRef.posedLegPoints(i)
                if (pts.size >= 3) {
                    val fx = pts[pts.size - 3] * (life?.scale ?: 1f)
                    val fy = pts[pts.size - 2] * (life?.scale ?: 1f)
                    val fz = pts[pts.size - 1] * (life?.scale ?: 1f)
                    val wx = ox + fx * cy + fz * sy
                    val wy = oy + lift + fy
                    val wz = oz - fx * sy + fz * cy
                    feet[i * 3] = wx; feet[i * 3 + 1] = wy; feet[i * 3 + 2] = wz
                    if (wy < minFootY) minFootY = wy
                }
            }
        }
        return DebugBodySnapshot(
            x = ox,
            y = oy + lift,
            z = oz,
            scale = sc,
            radius = subjectRadius * (life?.scale ?: 1f),
            minFootY = if (minFootY.isFinite()) minFootY else (oy + lift),
            feetWorld = feet,
            moving = creatureMoves,
        )
    }

    /** The living subject's current place in world-local metres, so the voice sounds from where it is. Null when still. */
    fun creaturePlace(): Vector3? = if (creatureMoves) life?.let { Vector3(it.offsetX, it.offsetY, it.offsetZ) } else null

    /** Where the sculpture is: pushed back while it dissolves, a little up or down while it floats, and turned on a touch. */
    private var behind = 0f
    private var lift = 0f
    private var subjectTurn = 0f
    private var sculptureScale = Vector3(1f, 1f, FLAT)

    val root: Entity get() = group.rootEntity

    private val headBall = prepared.design?.let { Face.headBall(it) }

    val settled: Boolean get() = life?.settled ?: true

    private val layout = prepared.layout

    /** Lets the story of the visit see the being. */
    fun tellStory(visit: VisitStory) {
        val being = life ?: return
        being.tell(visit.recorder(layout ?: return))
    }

    /** Where the body is now, in the world's own metres: x, z, reach. A made thing may have gone off on its own. */
    fun bodyPlace(): FloatArray {
        if (scenerySubject) subjectTarget?.let { return floatArrayOf(it.x, it.z, it.radius) }
        val body = debugBodySnapshot()
        return floatArrayOf(body.x + (thing?.x ?: 0f), body.z + (thing?.z ?: 0f), body.radius)
    }

    /** How high the being's highest point is now, in the world's own metres. */
    fun subjectTop(): Float? {
        val high = restTop ?: return null
        val moves = creatureMoves && life != null
        val k = (life?.scale ?: 1f) * (life?.scaleMul ?: 1f) * sculptureScale.y
        return (if (moves) life!!.offsetY else 0f) + (thing?.y ?: 0f) + lift + high * k
    }

    private val restTop: Float? by lazy {
        var high: Float? = null
        for (b in contourBatches) {
            if (b.batch.layer != PaintLayer.SCULPTURE || b.batch.subject != 0) continue
            val p = b.batch.positions
            for (i in 1 until p.size step 3) if (high == null || p[i] > high!!) high = p[i]
        }
        high
    }

    private var warmed = 0f

    /** Warms the being's ink contour by [share], 0 to 1: its own vertices are recoloured, nothing is added. */
    fun warmContour(share: Float) {
        val step = (share.coerceIn(0f, 1f) * WARM_STEPS).roundToInt() / WARM_STEPS.toFloat()
        if (step == warmed) return
        warmed = step
        for ((i, b) in contourBatches.withIndex()) {
            val extrude = b.batch.contourExtrude ?: continue
            if (b.batch.subject != 0) continue
            val mounted = group.batches.firstOrNull { it.inkEntity.getName() == "b_${i}_Ink" } ?: continue
            val mesh = mounted.colorEntity.components[ModelComponent::class.java]?.mesh ?: continue
            val colors = warmedContour(b.batch.colors, extrude, step)
            mesh.updateRawMeshVertexBuffer(2) { buf -> buf.asFloatBuffer().put(colors); true }
        }
    }

    private val faceAngle = prepared.design?.let { dev.inkweaver.app.form.BodyFront.faceAngle(it) ?: dev.inkweaver.app.form.BodyFront.angle(it) }

    /** Which way the face looks now, on the ground. */
    private fun facing(): FloatArray? =
        faceAngle?.let { RoarWave.turned(it, if (creatureMoves && life != null) life.yaw else subjectTurn) }

    /** Where the head is now, in the world's own metres: x, y, z, radius. */
    fun headPlace(): FloatArray? {
        val head = headBall ?: return null
        val moves = creatureMoves && life != null
        val yaw = if (moves) life!!.yaw else subjectTurn
        val c = kotlin.math.cos(yaw); val s = kotlin.math.sin(yaw)
        val k = (life?.scale ?: 1f) * (life?.scaleMul ?: 1f) * sculptureScale.y
        val ox = (if (moves) life!!.offsetX else 0f) + (thing?.x ?: 0f)
        val oy = (if (moves) life!!.offsetY else 0f) + (thing?.y ?: 0f)
        val oz = (if (moves) life!!.offsetZ else 0f) + (thing?.z ?: 0f)
        return floatArrayOf(ox + (head[0] * c + head[2] * s) * k, oy + lift + head[1] * k, oz + (head[2] * c - head[0] * s) * k, head[3] * k)
    }

    /** Adds the upload of [prepared]. [nearGround] adds that of its near ground, at the place in the order where it belongs. */
    fun enqueue(queue: ArrayDeque<UploadTask>, prepared: PreparedKitScene, nearGround: () -> Unit) {
        val preSkin = prepared.takeSkinTexture()
        if (preSkin != null) {
            skin = preSkin
        } else {
            prepared.skinBitmap?.let { bmp ->
                queue += UploadTask("tex_skin_c") { skin = WorldTextures.uploadBitmap(bmp, "inkweaver_skin_c") }
            }
        }
        val texture: (PaintTexture, Boolean) -> TextureResource? = { pt, isInk -> environment.resolveTexture(pt, isInk, skin) }
        val sampler: (PaintTexture) -> MaterialTextureSampler? = environment::resolveSampler
        val mounts = ArrayList<Pair<PaintLayer, () -> Unit>>()
        prepared.shadows?.let { shd ->
            mounts += PaintLayer.SCULPTURE to {
                val sub = ArrayDeque<UploadTask>()
                PaintedBatchRenderer.enqueueBatch(sub, group, drawOrderGroup, shd, "shd", root, texture, sampler)
                queue += optionalOrnament("shd", sub)
            }
        }
        prepared.subjectShadow?.let { shd ->
            // On its own root so it slides and turns with a living subject; still at rest, where it was before (IW-30C).
            mounts += PaintLayer.SCULPTURE to {
                val sub = ArrayDeque<UploadTask>()
                PaintedBatchRenderer.enqueueBatch(sub, group, drawOrderGroup, shd, "shd_subject", subjectShadowRoot, texture, sampler)
                queue += optionalOrnament("shd_subject", sub)
            }
        }
        for ((n, other) in others.withIndex()) other.prepared.shadow?.let { shd ->
            mounts += PaintLayer.SCULPTURE to {
                val sub = ArrayDeque<UploadTask>()
                PaintedBatchRenderer.enqueueBatch(sub, group, drawOrderGroup, shd, "shd_other_$n", other.shadowInner, texture, sampler)
                queue += optionalOrnament("shd_other_$n", sub)
            }
        }
        mounts += PaintLayer.SCULPTURE to nearGround
        for ((idx, fld) in prepared.fields.withIndex()) {
            val meanX = if (fld.poses.isEmpty()) 0f else fld.poses.sumOf { it.x.toDouble() }.toFloat() / fld.poses.size
            val meanZ = if (fld.poses.isEmpty()) 0f else fld.poses.sumOf { it.z.toDouble() }.toFloat() / fld.poses.size
            val meanR = if (fld.poses.isEmpty()) 6f else fld.poses.sumOf { kotlin.math.hypot(it.x.toDouble(), it.z.toDouble()) }.toFloat() / fld.poses.size
            val seedFrac = (((idx * 37 + fld.name.hashCode()) and 0x7FFFFFFF) % 100) / 100f
            val meta = FieldMeta(meanX, meanZ, meanR, seedFrac, Metamorphosis.isFlowerField(fld.name), fld.poses)
            mounts += fld.layer to {
                MeadowMount.enqueueField(queue, group, drawOrderGroup, fld, "fld_$idx", parentOf(fld.layer), texture, sampler) { mounted ->
                    fieldMetas[mounted] = meta
                }
            }
        }
        prepared.carpet?.let { (_, meshes) ->
            mounts += PaintLayer.NEAR to { carpet?.enqueue(queue, group, drawOrderGroup, meshes, parentOf(PaintLayer.NEAR), texture, sampler) }
        }
        for ((idx, pm) in prepared.batches.withIndex()) {
            val own = others.getOrNull(pm.batch.subject - 1)
            val parent = own?.inner ?: if (pm.batch.sways) inCurrent(pm.batch.layer) else parentOf(pm.batch.layer)
            if (own != null) ownRoots["b_${idx}_Ink"] = own.inner
            mounts += pm.batch.layer to {
                if (pm.batch.layer == PaintLayer.RIDGES && pm.batch.indices.size >= 9) {
                    val strata = PaintedBatchRenderer.splitRidgeStrata(pm.batch)
                    queue += UploadTask("ridge_drop_pre_$idx") { pm.closeMeshes() }
                    for ((si, pair) in strata.withIndex()) {
                        val (sliced, window) = pair
                        val subPm = PreparedBatchModels(sliced, pm.bounds, pm.order + si, isDynamic = false)
                        PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, subPm, "b_${idx}_s$si", parent, texture, sampler, bloomWindow = window)
                        queue += measured()
                    }
                } else if (
                    (pm.batch.layer == PaintLayer.MIDDLE || pm.batch.layer == PaintLayer.NEAR) &&
                    !pm.batch.sways && own == null && pm.batch.texture != PaintTexture.MIST && pm.batch.indices.size >= 18
                ) {
                    // Split static trees/rocks/houses by radial distance so the wet edge colours each as it arrives (IW-85).
                    val bands = PaintedBatchRenderer.splitByRadius(pm.batch)
                    if (bands.size > 1) {
                        queue += UploadTask("rad_drop_pre_$idx") { pm.closeMeshes() }
                        for ((bi, pair) in bands.withIndex()) {
                            val (sliced, window) = pair
                            val subPm = PreparedBatchModels(sliced, pm.bounds, pm.order + bi, isDynamic = false)
                            PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, subPm, "b_${idx}_r$bi", parent, texture, sampler, bloomWindow = window)
                            queue += measured()
                        }
                    } else {
                        PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, pm, "b_$idx", parent, texture, sampler, bloomWindow = bands[0].second)
                        queue += measured()
                    }
                } else if (pm.batch.texture == PaintTexture.MIST) {
                    val sub = ArrayDeque<UploadTask>()
                    PaintedBatchRenderer.enqueueBatch(sub, group, drawOrderGroup, pm, "b_$idx", parent, texture, sampler)
                    sub += measured()
                    sub += UploadTask("mist_track_$idx") {
                        group.batches.lastOrNull()?.let { mistBatches += idx to it }
                    }
                    queue += optionalOrnament("mist_$idx", sub)
                } else {
                    PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, pm, "b_$idx", parent, texture, sampler)
                    queue += measured()
                }
            }
        }
        mounts += PaintLayer.SCULPTURE to {
            queue += UploadTask("heart_glow_mount") {
                val glowTex = environment.heartGlowTex ?: return@UploadTask
                val r = (prepared.subjectRadius * 0.65f).coerceIn(0.35f, 1.15f)
                val mesh = PaintedBatchRenderer.uploadMesh(WorldSkyGround.buildHeartGlowQuad(r), "inkweaver_heart_glow").also { group.meshes += it }
                val mat = PaintedBatchRenderer.makeMaterial(glowTex, environment.resolveSampler(PaintTexture.MIST), BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f).also { group.materials += it }
                val ent = ModelEntity(mesh, mat).apply {
                    setName("HeartGlowSpark")
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, EnvironmentOrder.WORLD + 1)
                    components[ModelComponent::class.java]?.isVisible = false
                }
                PaintedBatchRenderer.setTransform(ent, pos = Vector3(0f, heartGlowY, (prepared.subjectRadius * 0.35f).coerceAtMost(0.55f)))
                swellRoot.addChild(ent)
                group.entities += ent
                heartGlowEnt = ent
                heartGlowMat = mat
            }
        }
        for ((idx, mv) in prepared.movers.withIndex()) {
            mounts += mv.models.batch.layer to {
                val sub = ArrayDeque<UploadTask>()
                PaintedBatchRenderer.enqueueMover(sub, group, drawOrderGroup, mv, "mv_$idx", texture, sampler)
                queue += optionalOrnament("mv_$idx", sub)
                val outline = mv.nearOutline
                if (outline != null) {
                    val warm = ArrayDeque<UploadTask>()
                    warm += UploadTask("near_mover_$idx") {
                        val mover = group.movers.lastOrNull()?.takeIf { it.instanced.label == "mv_$idx" } ?: return@UploadTask
                        for (target in touchTargets) {
                            val members = NearOutline.members(target, mv.kind, mv.items)
                            if (members.isNotEmpty()) nearOutlines.mount(target, outline, "near_mover_$idx", group.rootEntity, mover, members)
                        }
                    }
                    queue += optionalOrnament("near_mover_$idx", warm)
                }
            }
        }
        for ((_, enqueue) in MeadowMount.nearestFirst(mounts) { it.first }) enqueue()
        prepared.sea?.let { sea ->
            val seaQ = ArrayDeque<UploadTask>()
            seaLight = SeaLight.enqueue(seaQ, group, drawOrderGroup, sea.light, environment.resolveSampler(PaintTexture.GRAIN)!!, prepared.takeSeaNetTexture())
            queue += optionalOrnament("sea_light", seaQ) { seaLight = null }
            sea.pearl?.let {
                val bubQ = ArrayDeque<UploadTask>()
                TouchBubbles.enqueue(bubQ, group, drawOrderGroup, it, texture, sampler) { touchBubbles = it }
                queue += optionalOrnament("touch_bubbles", bubQ) { touchBubbles = null }
            }
        }
        prepared.petals?.takeIf { !underWater }?.let { pet ->
            val petQ = ArrayDeque<UploadTask>()
            PetalEmitter.enqueue(petQ, group, pet) { petals = it }
            queue += optionalOrnament("petals", petQ) { petals = null }
        }
        if (isNight) {
            val ffQ = ArrayDeque<UploadTask>()
            WeatherCurtain.enqueueFireflies(ffQ, group, drawOrderGroup) { weatherCurtain = it }
            queue += optionalOrnament("fireflies", ffQ) { weatherCurtain = null }
        }
        if (isSnow) {
            val snQ = ArrayDeque<UploadTask>()
            WeatherCurtain.enqueueSnow(snQ, group, drawOrderGroup) { weatherCurtain = it }
            queue += optionalOrnament("snow", snQ) { weatherCurtain = null }
        }
        if (isStorm) {
            val rnQ = ArrayDeque<UploadTask>()
            WeatherCurtain.enqueueRain(rnQ, group, drawOrderGroup) { weatherCurtain = it }
            queue += optionalOrnament("rain", rnQ) { weatherCurtain = null }
        }
        val fxQ = ArrayDeque<UploadTask>()
        lifeFx.enqueue(fxQ, prepared.batches.filter { it.batch.layer == PaintLayer.SCULPTURE && it.batch.subject == 0 })
        queue += optionalOrnament("life_fx", fxQ)
        if (prepared.reflColorData != null && prepared.reflInkData != null) {
            val reflQ = ArrayDeque<UploadTask>()
            enqueueReflection(reflQ, prepared.reflInkData, prepared.reflColorData)
            queue += optionalOrnament("reflection", reflQ) { reflection = null }
        }
        val actsQ = ArrayDeque<UploadTask>()
        acts.enqueue(actsQ)
        queue += optionalOrnament("acts", actsQ)
        for (other in others) other.enqueue(queue)
        for ((idx, entry) in prepared.nearOutlines.withIndex()) {
            val (target, outline) = entry
            val warm = ArrayDeque<UploadTask>()
            warm += UploadTask("near_item_$idx") {
                val batch = outline.batch
                val parent = if (batch.sways) inCurrent(batch.layer) else parentOf(batch.layer)
                nearOutlines.mount(target, outline, "near_item_$idx", parent)
            }
            queue += optionalOrnament("near_item_$idx", warm)
        }
        queue += UploadTask("touch_colliders") {
            acts.bind()
            for (other in others) other.bind()
            for (target in touchTargets) if (target.kind == TouchKind.SCHOOL) {
                for (mover in group.movers) {
                    if (!mover.kind.schooling) continue
                    val school = mover.frames.schools.firstOrNull { school ->
                        val first = mover.basePoses[school.members.first()]
                        first.x == target.anchorX && first.z == target.anchorZ && school.members.contentEquals(target.members)
                    } ?: continue
                    schoolTargets[school] = target
                    break
                }
            }
            for (mover in group.movers) {
                val index = mover.instanced.label.removePrefix("mv_").toIntOrNull() ?: continue
                val model = prepared.movers.getOrNull(index) ?: continue
                val targets = touchTargets.filter { TouchWorld.answersFor(it, mover.kind, model.items) }
                if (targets.isNotEmpty()) moverTargets[mover] = targets
            }
            if (touchTargets.isNotEmpty()) touchColliders = TouchColliders.mount(group.rootEntity, touchTargets)
            nearOutlines.ready()
        }
    }

    /** A tap on [target] at a point of this world, for the rules of the subject or the scenery (IW-43). */
    fun tapped(target: TouchTarget, x: Float, y: Float, z: Float, timeSec: Float) {
        if (target.kind == TouchKind.ITEM && target.members.isNotEmpty()) {
            moverReplies[target] = timeSec
            return
        }
        nearOutlines.touch(timeSec, target)
        if (target.faces.isNotEmpty()) return
        acts.clock = timeSec
        // Ink rises where the being is touched.
        if (target.kind == TouchKind.CREATURE || target.kind == TouchKind.SUBJECT) {
            lifeFx.trigger(dev.inkweaver.app.form.LifeAction.INK_RIPPLE, x, y, z, timeSec)
        }
        others.firstOrNull { it.prepared.target === target }?.let {
            it.tapped(x, y, z, timeSec)
            return
        }
        when (target.kind) {
            TouchKind.CREATURE, TouchKind.SUBJECT -> {
                val dx = x - (life?.offsetX ?: 0f); val dz = z - (life?.offsetZ ?: 0f)
                val turn = -(life?.yaw ?: 0f)
                val c = kotlin.math.cos(turn); val s = kotlin.math.sin(turn)
                val k = life?.scale ?: 1f
                acts.touchSubject((dx * c + dz * s) / k, (y - (life?.offsetY ?: 0f)) / k, (dz * c - dx * s) / k, stepsAnswer)
            }
            TouchKind.ITEM, TouchKind.GROUND, TouchKind.SEABED -> acts.touchScenery(x, z)
            else -> Unit
        }
    }

    /** The touch target of a tapped collider entity, or null if the tap missed this world's colliders. */
    fun touchTargetOf(entity: Entity?): TouchTarget? = touchColliders?.targetOf(entity)

    /** The being takes the line drawn on the ground, as its way of moving allows. */
    internal fun follow(line: dev.inkweaver.app.touch.InkLine, personX: Float, personZ: Float): Boolean {
        val gait = gaitOfBeing
        android.util.Log.i("InkweaverFreeInk", "line follow gait=$gait being=${life != null}")
        return life?.follow(gait, line, personX, personZ) == true
    }
    // With no answer of what it is, a body that moves of itself goes along the line as on its own legs.
    private val gaitOfBeing = prepared.design?.let(CreatureLife::lineGait) ?: dev.inkweaver.app.form.Gait.WALK

    private val subjectBox = ActBox.around(
        prepared.batches.filter { it.batch.layer == PaintLayer.SCULPTURE && it.batch.subject == 0 }.mapNotNull { ActBox.of(it.batch.positions) },
    )
    private val subjectChoices: List<Choice> by lazy {
        val design = prepared.design ?: return@lazy emptyList()
        if (scenerySubject || life == null) return@lazy emptyList()
        choicesOf(design, creatureMoves && CreatureLife.isAlive(design), life.call).filter { c -> c.rule?.let(acts::canChoose) ?: true }
    }

    /** What the hand may rest on in this world: the being, those drawn beside it, and scenery with rules of its own. */
    fun handThings(): List<HandThing> {
        val things = ArrayList<HandThing>()
        subjectBox?.takeIf { subjectChoices.isNotEmpty() }?.let { b ->
            val moves = creatureMoves && life != null
            val flown = if (moves) life?.airBox() else null
            things += HandThing(
                this,
                flown?.let { corners(it[0], it[1] + lift, it[2], it[3], it[4] + lift, it[5]) } ?: corners(
                    b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ,
                    (if (moves) life!!.offsetX else 0f) + (thing?.x ?: 0f),
                    (if (moves) life!!.offsetY else 0f) + (thing?.y ?: 0f) + lift,
                    (if (moves) life!!.offsetZ else 0f) + (thing?.z ?: 0f),
                    if (moves) life!!.yaw else subjectTurn, life?.scale ?: 1f,
                ),
                subjectChoices, ::choose, being = true,
                busy = { life?.acting == true || chosenRule?.let(acts::subjectPlaying) == true },
                hold = { life?.waiting = it },
            )
        }
        others.mapNotNullTo(things) { it.handThing() }
        things += scenery
        return things
    }

    /** It does not move about, so it is measured once. */
    private val scenery: List<HandThing> by lazy {
        acts.sceneryThings().mapNotNull { (item, rules, b) ->
            val choices = choicesOfRules(rules).ifEmpty { return@mapNotNull null }
            var chosen: ActRule? = null
            HandThing(
                item, corners(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ), choices,
                play = { c -> chosen = c.rule; c.rule?.let { acts.chooseScenery(item, it) } },
                busy = { chosen?.let { acts.sceneryPlaying(item, it) } == true },
            )
        }
    }

    private var chosenRule: ActRule? = null

    private fun choose(choice: Choice) {
        val rule = choice.rule
        chosenRule = rule
        val step = choice.step ?: rule?.takeIf { it.kind == ActKind.STEP }?.let(::stepOf)
        life?.let(lifeFx::hear)
        life?.choose(step)
        if (rule != null) acts.chooseSubject(rule)
    }

    /** It comes over, as far as it ever comes; while it is doing something else nothing happens. */
    fun beckon() { life?.play(dev.inkweaver.app.form.LifeStep(dev.inkweaver.app.form.LifeAction.COME)) }
    fun pointAt(hit: Vector3?) {
        nearOutlines.pointer = hit
        life?.point(hit?.x, hit?.z ?: 0f)
    }

    /** A hand or a held pointer moves over the being (IW-250). */
    fun stroke(hit: Vector3, timeSec: Float): Boolean {
        if (life?.stroke(hit.x, hit.z) != true) return false
        lifeFx.trigger(dev.inkweaver.app.form.LifeAction.INK_RIPPLE, hit.x, hit.y, hit.z, timeSec)
        return true
    }

    /** Debug only: where this world's items, plants and further subjects stand, so each can be touched by name. */
    fun debugPlaces(): List<Pair<String, FloatArray>> = debugScenery + others.mapIndexed { n, o -> "SUB$n" to floatArrayOf(o.x, o.z) }

    /** Debug only: a touch at a place out in the world, or on further subject [sub]. */
    fun debugTouch(sub: Int, x: Float, z: Float, timeSec: Float) {
        acts.clock = timeSec
        val other = others.getOrNull(sub)
        if (other != null) other.tapped(other.x, other.prepared.target.y, other.z, timeSec) else acts.touchScenery(x, z)
    }

    /** Debug only. */
    fun firstTouchTarget(kindName: String): TouchTarget? = touchTargets.firstOrNull { it.kind.name == kindName }

    private fun enqueueReflection(queue: ArrayDeque<UploadTask>, inkData: PreparedMeshData, colorData: PreparedMeshData) {
        var inkMesh: MeshResource? = null
        var colorMesh: MeshResource? = null
        queue += UploadTask("refl_ink") { inkMesh = PaintedBatchRenderer.uploadMesh(inkData, "inkweaver_refl_i").also { group.meshes += it } }
        queue += UploadTask("refl_col") { colorMesh = PaintedBatchRenderer.uploadMesh(colorData, "inkweaver_refl_c").also { group.meshes += it } }
        queue += UploadTask("refl_mount") {
            // Order above transparent Ground.WATER (PICO 6.3 ordering) so broken-stroke reflections remain visible (IW-69 Point 5).
            val (ink, inkMat) = mirrored(inkMesh ?: return@UploadTask, "ReflInk", EnvironmentOrder.LIGHT_SHAFTS - 3)
            val (color, colorMat) = mirrored(colorMesh ?: return@UploadTask, "ReflCol", EnvironmentOrder.LIGHT_SHAFTS - 2)
            reflection = Reflection(ink, inkMat, color, colorMat, colorData.model.triangleIndices.size / 3)
        }
    }

    private fun mirrored(mesh: MeshResource, name: String, order: Int): Pair<Entity, UnlitMaterial> {
        val material = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f).also { group.materials += it }
        val entity = ModelEntity(mesh, material).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
        }
        swellRoot.addChild(entity)
        group.entities += entity
        return entity to material
    }

    /** How far the things of [batch] stand from the world's middle, on the average. */
    private fun meanRadius(batch: PaintedBatch): Float {
        var sum = 0f
        for (v in batch.indices) sum += hypot(batch.positions[v * 3], batch.positions[v * 3 + 2])
        return sum / batch.indices.size.coerceAtLeast(1)
    }

    private fun parentOf(layer: PaintLayer): Entity = sceneryRoots[layer] ?: swellRoot

    /** Wraps an optional ornament's upload tasks so any failure logs and leaves it out without stopping the world (IW-76 PM #1). */
    /** Queued right after a batch: a place of its own for it. */
    private fun measured() = UploadTask("measure") {
        group.batches.lastOrNull()?.let { pieces[it] = MountedTransform() }
    }

    private fun optionalOrnament(name: String, tasks: ArrayDeque<UploadTask>, onSkip: () -> Unit = {}): List<UploadTask> =
        optionalTasks(
            "ornament_$name",
            tasks.toList(),
            { msg -> android.util.Log.w("InkweaverWorld", "ornament_skipped $msg") },
            onSkip,
        )

    /** Contours and leaves of a layer hang together, so they share one current. */
    private fun inCurrent(layer: PaintLayer): Entity = currents.getOrPut(layer) { Current(parentOf(layer), phase = layer.ordinal * 1.7f) }.inner

    /** Not drawn at all, whatever the parts say. New parts would be visible as soon as they are mounted. */
    fun hide() {
        root.enabled = false
    }

    /** [FLAT] is the drawing on its plane, 1 the full body. */
    fun swell(scaleZ: Float) {
        val depth = scaleZ.coerceIn(FLAT, 1f)
        if (sculptureScale.x != 1f || sculptureScale.y != 1f || sculptureScale.z != depth) {
            sculptureScale = Vector3(1f, 1f, depth)
        }
        behind = 0f
    }

    /** The one place that sets where the subject is: its swell scale, its float lift, its handover push-back and its touch turn. */
    private fun moveThing(air: ThingAir, dt: Float, head: FloatArray?) {
        if (!standing) return
        air.update(dt, head?.getOrNull(0) ?: Float.NaN, head?.getOrNull(2) ?: Float.NaN)
        if (air.pastime) acts.pastime()
        val away = air.x != 0f || air.z != 0f
        if (!away && !thingMoved) return
        thingMoved = away
        subjectTarget?.takeIf { it.faces.isEmpty() }?.let { touchColliders?.follow(it, air.x, it.y + air.y, air.z, 1f) }
        shadowPlacement.apply(subjectShadowRoot, x = air.x, z = air.z)
    }

    fun placeSculpture() {
        val scale = sculptureScale
        val yawDeg = ((if (creatureMoves && life != null) life.yaw else subjectTurn) + acts.turn) * 180f / PI.toFloat()
        val ox = (if (creatureMoves) life?.offsetX ?: 0f else 0f) + (thing?.x ?: 0f)
        val oy = (if (creatureMoves) life?.offsetY ?: 0f else 0f) + (thing?.y ?: 0f)
        val oz = (if (creatureMoves) life?.offsetZ ?: 0f else 0f) + (thing?.z ?: 0f)
        val pitch = (life?.pitchDeg ?: 0f) + (thing?.pitchDeg ?: 0f)
        val spinPreview = if (debugWalkPhase != null && life?.motion?.carry == dev.inkweaver.app.form.MotionCarry.ROLL) {
            debugWalkPhase!! * 360f
        } else 0f
        val rollSpin = (life?.rollSpinDeg ?: 0f) + spinPreview
        val roll = (life?.rollDeg ?: 0f) + rollSpin + (thing?.rollDeg ?: 0f)
        val sm = life?.scaleMul ?: 1f
        val sq = (life?.squashY ?: 1f).coerceIn(0.6f, 1.45f)
        val xz = sm / kotlin.math.sqrt(sq)
        val bz = if (isRawDrawing) drawingBreathZ else 1f
        // Compensate pivot offset when rolling so the body spins around its axle height (0, rollAxleY, 0) instead of y=0.
        var px = ox; var py = lift + oy; var pz = oz - behind
        if (kotlin.math.abs(rollSpin) > 0.01f) {
            val ar = rollSpin * PI.toFloat() / 180f
            val ay = yawDeg * PI.toFloat() / 180f
            val lx = rollAxleY * sin(ar)
            val ly = rollAxleY * (1f - kotlin.math.cos(ar))
            px += lx * kotlin.math.cos(ay)
            py += ly
            pz -= lx * sin(ay)
        }
        subjectPlacement.apply(swellRoot, x = px, y = py, z = pz, pitch = pitch, yaw = yawDeg, roll = roll,
            sx = scale.x * xz, sy = scale.y * sm * sq, sz = scale.z * xz * bz)
        othersPlacement.apply(othersRoot, y = lift, z = -behind, sx = scale.x, sy = scale.y, sz = scale.z)
    }

    /** Ink at [p] = 0, all colours at 1. */
    fun apply(p: Float, w: Float, opening: Float = 1f) {
        show(p, w, height = { 1f }, lines = 1f, opening = opening)
    }

    /** Same sweeping metamorphosis in colour (late answer): NO sinking/rising scenery, NO shrinking/growing body! */
    fun leaveInColour(k: Float, p: Float, w: Float) {
        lastHandoverGlow = Metamorphosis.strokeGlow(k) * 0.55f
        changeInColour(p, w, InkHandover.leavingBody(k)) { InkHandover.leaving(it, k) }
    }

    fun arriveInColour(k: Float, p: Float, w: Float) {
        lastHandoverGlow = 0f
        changeInColour(p, w, InkHandover.arrivingBody(k)) { InkHandover.arriving(it, k) }
    }

    private fun changeInColour(p: Float, w: Float, bodyOpacity: Float, layerOpacity: (PaintLayer) -> Float) {
        root.enabled = true
        swell(1f)
        for (entity in sceneryRoots.values) PaintedBatchRenderer.setTransform(entity, scale = Vector3.ONE)
        show(p, w, layerOpacity, lines = bodyOpacity)
    }

    /** Takes over the place where [other] stands, so that the being does not jump. */
    fun standWhere(other: MountedWorld) {
        val from = other.creaturePlace() ?: return
        life?.startAt(from.x, from.z)
    }

    /** True when [head], in world-local metres, is within arm's reach of the subject. */
    fun withinReach(head: FloatArray): Boolean {
        subjectTarget?.faces?.takeIf { it.isNotEmpty() }?.let { faces ->
            return faces.any { kotlin.math.hypot(head[0] - it.x, head[2] - it.z) < it.radius + ARMS_LENGTH }
        }
        val at = creaturePlace()
        return kotlin.math.hypot(head[0] - (at?.x ?: 0f), head[2] - (at?.z ?: 0f)) < subjectRadius * (life?.scale ?: 1f) + ARMS_LENGTH
    }

    /** Back to the way it stands alone. */
    fun standAlone() {
        root.enabled = true
        lastHandoverGlow = 0f
        for (entity in sceneryRoots.values) PaintedBatchRenderer.setTransform(entity)
        for ((b, meta) in fieldMetas) {
            meta.inkAt(b)
            meta.colorAt(b)
        }
        lines.forEach { it.entity.components[ModelComponent::class.java]?.isVisible = false }
    }

    private fun show(p: Float, w: Float, height: (PaintLayer) -> Float, lines: Float, opening: Float = 1f) {
        reflection?.let { r ->
            val k = smoothstep(0.02f, 0.28f, p)
            val o = w * lines * opened(0f, opening)
            r.ink.components[ModelComponent::class.java]?.isVisible = k < 0.995f && o > 0.005f
            r.inkMat.setOpacity(if (k < 0.995f) o else 0f)
            r.color.components[ModelComponent::class.java]?.isVisible = k > 0.005f && o > 0.005f
            r.colorMat.setOpacity(if (k > 0.005f) k * o else 0f)
        }
        // Subtle warm spark at the heart/eye right as the first colour ignites (or as ink loosens during handover).
        val glow = maxOf(Metamorphosis.heartGlow(p), lastHandoverGlow) * w
        heartGlowEnt?.let { ent ->
            ent.components[ModelComponent::class.java]?.isVisible = glow > 0.005f
            heartGlowMat?.setOpacity((glow * 0.72f).coerceIn(0f, 1f))
            if (glow > 0.005f) {
                val gs = 0.75f + 0.55f * glow
                PaintedBatchRenderer.setTransform(ent, pos = Vector3(0f, heartGlowY, 0.35f), scale = Vector3(gs))
            }
        }
        showScenery(p, w, height, lines, opening)
        // Wind of the metamorphosis wave itself brushes swaying grass and leaves as pigment sweeps outward (IW-85).
        if (p in 0.06f..0.88f && kotlin.math.abs(p - lastWaveGustBloom) > 0.06f) {
            lastWaveGustBloom = p
            airField.pulse(0f, 0f, strength = 0.62f, durationSec = 0.95f, freqHz = 1.6f, dirX = 1f)
        }
        seaLight?.apply(p, w * height(PaintLayer.MIDDLE) * opened(MeadowMount.bloomWindowFor(PaintLayer.MIDDLE).first, opening))
        if (lines < 1f) dissolve(lines * w) else this.lines.forEach { it.entity.components[ModelComponent::class.java]?.isVisible = false }
        letPetalsFall(p >= 0.995f && w >= 0.995f && opening >= 1f)
    }

    private fun opened(start: Float, opening: Float) = if (opening < 1f) Metamorphosis.openShare(start, opening) else 1f

    private fun showScenery(p: Float, w: Float, height: (PaintLayer) -> Float, lines: Float, opening: Float) {
        for (b in group.batches) {
            val (a, z) = b.bloomWindow ?: MeadowMount.bloomWindowFor(b.layer)
            val op = if (b.layer == PaintLayer.SCULPTURE) w * lines else w * height(b.layer)
            PaintedBatchRenderer.applyBloom(b, smoothstep(a, z, p), op * opened(a, opening))
        }
        carpet?.rise(p, w * height(PaintLayer.NEAR) * opened(MeadowMount.bloomWindowFor(PaintLayer.NEAR).first, opening))
        for (b in group.instancedBatches) {
            val (a, z) = b.bloomWindow
            val meta = fieldMetas[b]
            if (meta != null) {
                val s = if (meta.isFlower) Metamorphosis.flowerOpen(meta.seedFrac, meta.meanRadius, p)
                else Metamorphosis.grassRise(meta.meanRadius, p)
                val width = if (meta.isFlower) s else 1f
                meta.inkAt(b, width, s)
                meta.colorAt(b, width, s)
            }
            val k = smoothstep(a, z, p)
            // In ink, blades and blossoms are a faint trace, not black splinters; they gain their weight with their colour.
            val trace = if (meta == null) 1f else inkShare(meta.isFlower, k)
            PaintedBatchRenderer.applyInstancedBloom(b, k, w * height(b.layer) * trace * opened(a, opening))
        }
    }

    /** Solid parts only shrink. Soft ones, such as mist and shadows, also fade. */
    private fun opacity(height: Float, transparent: Boolean, w: Float) = if (height <= InkHandover.GONE) 0f else if (transparent) w * height else w

    private fun dissolve(amount: Float) {
        if (lines.isEmpty()) group.batches.filter { it.layer == PaintLayer.SCULPTURE }.mapTo(lines, ::fadingInk)
        for (l in lines) {
            l.of.inkEntity.components[ModelComponent::class.java]?.isVisible = false
            l.entity.components[ModelComponent::class.java]?.isVisible = amount > 0.005f
            l.material.setOpacity(amount)
        }
    }

    private fun fadingInk(batch: MountedBatch): FadingInk {
        val material = PaintedBatchRenderer.makeMaterial(
            environment.resolveTexture(batch.texture, true, null), environment.resolveSampler(batch.texture),
            // With depth, so that the far side of the body does not show through.
            BlendingMode.TRANSPARENT, MaterialCullingMode.BACK, depthWrite = true, opacity = 0f,
        ).also { group.materials += it }
        val entity = ModelEntity(batch.inkEntity.components[ModelComponent::class.java]!!.mesh, material).apply {
            setName("FadingInk")
            batch.inkEntity.components[DrawOrderGroupComponent::class.java]?.let { components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, it.order) }
        }
        (ownRoots[batch.inkEntity.getName()] ?: swellRoot).addChild(entity)
        group.entities += entity
        return FadingInk(batch, entity, material)
    }

    /** The grass lies down before the roar as it gets there. Stones, signs and all that cannot move stand still. */
    private fun shake(timeSec: Float) {
        val on = roar.active(timeSec)
        if (!on && !roaring) return
        roaring = on
        lifeFx.toss(roar, timeSec, personHead, grass = carpet != null)
        val down = { x: Float, z: Float -> FLATTEN * roar.push(x, z, timeSec) }
        carpet?.press(down)
        for ((b, meta) in fieldMetas) if (b.layer == PaintLayer.NEAR || b.layer == PaintLayer.MIDDLE) meta.press(b, down)
    }

    private fun stillTheRoar() {
        if (!roaring) return
        roar.clear()
        shake(0f)
    }

    /**
     * SHINE falls on the world: every surface's own colour is multiplied by the being's light, by layer and, for the
     * fields, by distance. No mesh or triangle is added, and at 0 every colour is as it was.
     */
    private fun lightWorld(strength: Float) {
        if (strength == lastShine) return
        lastShine = strength
        val colour = lifeFx.lightColour
        fun tint(share: Float) = LifeWorldFx.shineTint(colour, strength * share).let { Color4(it[0], it[1], it[2], 1f) }
        fun land(share: Float) = LifeWorldFx.landTint(colour, strength * share).let { Color4(it[0], it[1], it[2], 1f) }
        val done = HashSet<UnlitMaterial>(lifeFx.fxMats)
        fun light(share: Float, vararg mats: UnlitMaterial?, being: Boolean = false) {
            val c = if (being) tint(share) else land(share)
            for (m in mats) if (m != null && done.add(m)) m.setBaseColor(c)
        }
        for (b in group.batches) {
            val own = b.layer == PaintLayer.SCULPTURE
            light(shineShare(b.layer), b.colorMat, b.colorOpaqueMat, if (own) null else b.inkMat, being = own)
        }
        for (b in group.instancedBatches) {
            val meta = fieldMetas[b]
            val near = if (meta == null) 1f else LifeWorldFx.shineFalloff(hypot(meta.meanX - lifeFx.lightX, meta.meanZ - lifeFx.lightZ), lifeFx.lightReach)
            light(shineShare(b.layer) * near, b.colorMat, b.colorOpaqueMat, b.inkMat)
        }
        carpet?.materials?.forEach { light(CARPET_SHINE, it) }
        environment.lightGround(land(GROUND_SHINE))
    }

    /**
     * The being is the source and takes the most, its own paint multiplied so that eyes and lines stay; its contour is
     * left dark. Far ridges take only a touch.
     */
    private fun shineShare(layer: PaintLayer) = when (layer) {
        PaintLayer.SCULPTURE -> BEING_SHINE
        PaintLayer.NEAR -> 0.7f
        PaintLayer.MIDDLE -> 0.3f
        PaintLayer.RIDGES -> 0.1f
    }

    fun letPetalsFall(fall: Boolean) {
        petals?.setEmitting(fall)
        weatherCurtain?.setVisible(fall, if (fall) 1f else 0f)
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        nearOutlines.accumulateDrawn(addIfVisible)
        seaLight?.accumulateDrawn(addIfVisible)
        reflection?.let { r -> addIfVisible(r.ink, r.triangles); addIfVisible(r.color, r.triangles) }
        for (b in group.batches) for (e in listOf(b.inkEntity, b.colorEntity, b.colorOpaqueEntity)) addIfVisible(e, b.triangles)
        for (l in lines) addIfVisible(l.entity, l.of.triangles)
        for (b in group.instancedBatches) for (e in listOf(b.inkEntity, b.colorEntity, b.colorOpaqueEntity)) addIfVisible(e, b.totalTriangles)
        lifeFx.accumulateDrawn(addIfVisible)
    }

    /** Debug only: the subject does one step now. */
    fun playStep(step: dev.inkweaver.app.form.LifeStep): Boolean {
        val living = life ?: return false
        living.play(step)
        return true
    }

    /** Debug only: freezes the creature's [PartRig] at a specific walk/motion phase in `[0, 1)`. */
    fun setDebugWalkPhase(phase: Float?) { debugWalkPhase = phase }

    /** Enables colliders only while the world stands, and stops any active bubble burst/reaction cleanly when it leaves. */
    fun setTouchActive(standsStill: Boolean) {
        if (!standingState.change(standsStill)) return
        touchColliders?.setEnabled(standsStill)
        if (!standsStill) {
            nearOutlines.hide()
            touchBubbles?.stop()
            stillTheRoar()
            lifeFx.clear()
            lightWorld(0f)
            if (rig.rest()) rigChanged = true
            lastContourDistance = Float.NaN
            for (other in others) other.reset()
            acts.reset(rigChanged)
            rigChanged = false
            lastSeabedTouch = null
            flocks.values.forEach { it.reset() }
            for (mover in group.movers) for (school in mover.frames.schools) school.cadence.reset()
            lastSchoolTouch = null
            moverReplies.clear()
            // Return, Reset and the AI's handover bring the living subject and its shadow home at once (IW-30).
            life?.reset()
            thing?.reset()
            thingMoved = false
            lastFollowY = Float.NaN
            shadowPlacement.apply(subjectShadowRoot)
        }
    }

    /** [head] is the person's head in this world's local metres, or null when it is unknown. */
    fun animate(timeSec: Float, touch: TouchEvent? = null, head: FloatArray? = null, suppressReactions: Boolean = false) {
        val dt = if (lastAnimateSec.isNaN()) 0f else (timeSec - lastAnimateSec).coerceIn(0f, 0.05f)
        if (!suppressReactions && !lastAnimateSec.isNaN() && timeSec == lastAnimateSec && touch === lastRigTouchRef) return
        if (dt > 0f) avgFrameMs += (dt * 1000f - avgFrameMs) * 0.12f
        lastAnimateSec = timeSec
        if (standing) introduce(timeSec)
        carpet?.follow(head)
        seaLight?.animate(timeSec)
        weatherCurtain?.animate(timeSec)
        val nearLean = run {
            var lean = 0f
            head?.let { h ->
                val d = kotlin.math.hypot(h[0], h[2])
                if (d in 0.25f..3.8f) lean += (-h[0] / d) * (1f - d / 3.8f) * 0.032f
            }
            if (creatureMoves && life != null) {
                val d = kotlin.math.hypot(life.offsetX, life.offsetZ)
                if (d in 0.2f..3.5f) lean += (-life.offsetX / d) * (1f - d / 3.5f) * 0.025f
            }
            lean
        }
        if (dt > 0f) airField.advance(dt)
        if (timeSec - lastCurrentUpdateSec >= 0.05f || timeSec < lastCurrentUpdateSec) {
            lastCurrentUpdateSec = timeSec
            // The plants that bend lean the way the call goes.
            val gust = airField.sampleAt(0f, 0f) +
                roar.push(roar.x + roar.dirX * ROAR_LEAN_AT, roar.z + roar.dirZ * ROAR_LEAN_AT, timeSec) * roar.dirX * ROAR_LEAN
            for ((layer, c) in currents) {
                val layerScale = if (layer == PaintLayer.NEAR) 1f else 0.65f
                c.animate(timeSec, if (layer == PaintLayer.NEAR) nearLean else 0f, storm = isStorm, gustShare = gust * layerScale)
            }
            // Local grass bend sampled per field position so the viewer sees where the being runs/calls.
            if (standing) {
                for ((b, meta) in fieldMetas) {
                    val localGust = airField.sampleAt(meta.meanX, meta.meanZ)
                    val strength = kotlin.math.abs(localGust)
                    if (strength > 0.004f) {
                        meta.colorAt(b, height = (1f - strength * 0.55f).coerceIn(0.84f, 1f), sway = localGust * 0.20f)
                    } else meta.colorAt(b)
                }
            }
        }
        if (mistBatches.isNotEmpty() && (timeSec - lastMistUpdateSec >= 0.10f || timeSec < lastMistUpdateSec)) {
            lastMistUpdateSec = timeSec
            for ((idx, mb) in mistBatches) {
                val drift = sin(timeSec * 0.14f + idx * 0.9f) * 0.55f
                pieces[mb]?.apply(mb.inkEntity, x = drift)
                PaintedBatchRenderer.setTransform(mb.colorEntity, pos = Vector3(drift, 0f, 0f))
                mb.colorOpaqueEntity?.let { PaintedBatchRenderer.setTransform(it, pos = Vector3(drift, 0f, 0f)) }
            }
        }
        if (suppressReactions) return

        // The creature turns its front toward the person when touched; its turn, the float, the swell and the handover
        // push-back all pass through placeSculpture, so there is one place that sets where the subject is.
        val subjectTouch = touch?.takeIf { it.target === subjectTarget }
        val creatureTouch = subjectTouch?.takeIf { it.target.kind == TouchKind.CREATURE }
        val followSkin = life?.openingRetreat != null
        val call = if (life != null) {
            // Forward each distinct touch event once (never re-triggering while held).
            life.stands = standing
            life.forwardTouch(subjectTouch, subjectTouch?.atSec ?: 0f, head)
            life.advance(timeSec, head) { ev -> motionSound(ev, life) }
        } else false
        if (life != null && !followSkin) followLife(life, call, dt, timeSec, head)
        acts.clock = timeSec
        val localHead = head?.let { h ->
            val ox = life?.offsetX ?: 0f; val oy = life?.offsetY ?: 0f; val oz = life?.offsetZ ?: 0f
            val turn = -(life?.yaw ?: 0f)
            val c = kotlin.math.cos(turn); val s = kotlin.math.sin(turn)
            val dx = h[0] - ox; val dz = h[2] - oz
            val k = life?.scale ?: 1f
            floatArrayOf((dx * c + dz * s) / k, (h[1] - oy) / k, (dz * c - dx * s) / k)
        }
        // Run skinning/uploads every frame on capable headsets (avgFrameMs < 24 ms) and always while the body walks;
        // only fall back to ~28 Hz when idle and frame time is short of room (IW-76 3b).
        val shortOfRoom = avgFrameMs >= PACE_TRIGGER_MS
        val bodyWalking = (life?.speedNow ?: 0f) > 0.02f || (life?.mouthOpen ?: 0f) > 1e-3f
        val openingPoseDue = life?.retreating == true || (life?.placed == true && rig.settlesUponOpening)
        val rigDue = !shortOfRoom || bodyWalking || openingPoseDue || lastRigUpdateSec < 0f || timeSec < lastRigUpdateSec ||
            (timeSec - lastRigUpdateSec) >= RIG_STEP_SEC ||
            touch !== lastRigTouchRef || debugWalkPhase != null
        if (rigDue) {
            val rigDt = if (lastRigUpdateSec < 0f || timeSec < lastRigUpdateSec) dt else (timeSec - lastRigUpdateSec).coerceIn(0f, 0.05f)
            lastRigUpdateSec = timeSec
            lastRigTouchRef = touch
            if (head != null) {
                val ox = life?.offsetX ?: 0f; val oy = life?.offsetY ?: 0f; val oz = life?.offsetZ ?: 0f
                val distM = kotlin.math.sqrt(
                    (head[0] - ox) * (head[0] - ox) +
                        (head[1] - oy - 0.5f) * (head[1] - oy - 0.5f) +
                        (head[2] - oz) * (head[2] - oz),
                )
                if (distM != lastContourDistance) {
                    lastContourDistance = distM
                    if (rig.updateContourDistance(distM, contourBatches)) rigChanged = true
                }
            }
            if (rig.update(rigDt, life, debugWalkPhase, localHead)) rigChanged = true
            if (standing) {
                acts.updateSubjectProximity(rigDt, localHead, subjectRadius, life?.scale ?: 1f)
            }
            acts.advance(if (standing) rigDt else 0f, rigChanged, if (standing) head else null)
            rigChanged = false
        }
        if (life != null && followSkin) followLife(life, call, dt, timeSec, head)
        clockSec = timeSec
        personHead = head
        animateOthers(timeSec, dt, head)
        lifeFx.animate(timeSec, head) { bodyPlace() }
        shake(timeSec)
        lightWorld(lifeFx.light)
        val target = if (!fixedSubjectFacing && !creatureMoves && creatureTouch != null && head != null) {
            TouchReaction.creatureTurnAngle(creatureTouch.target.frontAngle, head[0], head[2], timeSec - creatureTouch.atSec)
        } else 0f
        // Frame-rate independent exponential smoothing toward the target turn (no snap on Return).
        val alpha = if (dt <= 0f) 0f else 1f - exp(-TouchNumbers.CREATURE_TURN_RATE * dt)
        subjectTurn += (target - subjectTurn) * alpha
        if (kotlin.math.abs(subjectTurn) < 1e-4f) subjectTurn = 0f
        if (isRawDrawing) {
            // Gentle breathing thickness when the drawing stands on its own with no AI answer (IW-77).
            drawingBreathZ = 1f + sin(timeSec * 1.35f) * 0.12f
        }
        if (floats) lift = FLOAT * sin(timeSec * FLOAT_PACE)

        val schoolTouch = touch?.takeIf { it.target.kind == TouchKind.SCHOOL }
        animateMovers(timeSec, dt, head, schoolTouch, shortOfRoom)
        if (standing) nearOutlines.animate(timeSec, head)
        animateTouchBubbles(timeSec, touch?.takeIf { it.target.kind == TouchKind.SEABED })
    }

    private fun followLife(life: CreatureLife, call: Boolean, dt: Float, timeSec: Float, head: FloatArray?) {
        if (call) {
            // A loud call shakes nearby grass and leaves proportional to voice strength (IW-85).
            airField.pulse(life.offsetX, life.offsetZ, strength = (0.42f + life.lastCallGainScale * 0.58f).coerceIn(0.25f, 1.0f), durationSec = 0.85f, freqHz = 3.8f)
            if (standing) roar.call(
                life.voice.family, maxOf(life.size, 2f * subjectRadius * life.scale), life.lastCallGainScale,
                life.offsetX, life.offsetZ, headPlace(), head, timeSec, facing(),
            )
            if (life.voice.family != dev.inkweaver.app.form.VoiceFamily.NONE) {
                onSubjectVoice?.invoke(life.voice, life.size, life.lastCallGainScale, null)
            } else if (creatureMoves) {
                onVoice?.invoke()
            }
        }
        // Jump landing & fast run wake feed the same general air force (zero animal names, IW-85).
        if (dt > 1e-4f) {
            val vy = (life.offsetY - prevOffsetY) / dt
            if (prevOffsetY > 0.08f && life.offsetY <= 0.02f && prevVertSpeed < -0.50f) {
                airField.pulse(life.offsetX, life.offsetZ, strength = (-prevVertSpeed * 0.48f).coerceIn(0.28f, 1.0f), durationSec = 0.72f, freqHz = 2.6f)
            }
            prevOffsetY = life.offsetY
            prevVertSpeed = vy
        }
        if (life.speedNow > 0.55f && (timeSec - lastRunGustSec >= 0.22f || timeSec < lastRunGustSec)) {
            lastRunGustSec = timeSec
            val dir = if (sin(life.yaw) >= 0f) 1f else -1f
            airField.pulse(life.offsetX, life.offsetZ, strength = (life.speedNow * 0.42f).coerceIn(0.22f, 0.85f), durationSec = 0.55f, freqHz = 2.2f, dirX = dir)
        }
        life.worldFx?.let { showLifeFx(it, timeSec) }
        if (creatureMoves) {
            // Keep the collider over the moving body only when its position actually changed.
            subjectTarget?.let {
                val fy = life.touchHeight(it.y)
                if (life.offsetX != lastFollowX || fy != lastFollowY || life.offsetZ != lastFollowZ || life.scale != lastFollowScale) {
                    lastFollowX = life.offsetX; lastFollowY = fy; lastFollowZ = life.offsetZ; lastFollowScale = life.scale
                    touchColliders?.follow(it, life.offsetX, fy, life.offsetZ, life.scale)
                }
            }
            // Keep the baked sun-projected shadow oriented away from Painter.LIGHT (never rotating into the sun with life.yaw).
            val airLift = (life.offsetY - 0.14f).coerceAtLeast(0f)
            val airShrink = (1f - (airLift / SHADOW_AIR_FADE)).coerceIn(SHADOW_MIN_SCALE, 1f)
            val shadowScale = airShrink * life.scale
            shadowPlacement.apply(subjectShadowRoot, x = life.offsetX, z = life.offsetZ, sx = shadowScale, sz = shadowScale)
        }
        thing?.let { moveThing(it, dt, head) }
    }

    private fun motionSound(ev: dev.inkweaver.app.touch.MotionSoundEvent, of: CreatureLife) {
        val listener = onMotionCue ?: return
        motionJitterSeed = motionJitterSeed * 1103515245 + 12345
        val jitter = (((motionJitterSeed ushr 16) and 0x7fff) / 16383.5f) - 1f
        listener(dev.inkweaver.app.sound.MotionSoundMap.resolve(ev, of.material, of.ground, of.setting, jitter))
    }

    /** Each further subject moves, going round where the others are now. */
    private fun animateOthers(timeSec: Float, dt: Float, head: FloatArray?) {
        if (others.isEmpty()) return
        if (subjectTarget != null) avoidance.update(0, life?.offsetX ?: 0f, life?.offsetZ ?: 0f, subjectRadius)
        // Resets and handovers can move a companion before it takes its turn.
        for ((n, other) in others.withIndex()) avoidance.update(n + 1, other.x, other.z, other.reach)
        for ((n, other) in others.withIndex()) {
            if (avoidance.refresh(n)) {
                var slot = 0
                val first = if (subjectTarget == null) 1 else 0
                for (i in first until avoidance.bodies.size) {
                    if (i == n + 1) continue
                    val body = avoidance.bodies[i]
                    val d = kotlin.math.hypot(body[0] - other.prepared.homeX, body[1] - other.prepared.homeZ)
                    val point = round[slot++]
                    point[0] = body[0]; point[1] = body[1]; point[2] = minOf(body[2] * 0.7f, d * 0.45f)
                }
                other.keepClearOf(round)
            }
            other.animate(timeSec, dt, head, standing, ::motionSound)
            avoidance.update(n + 1, other.x, other.z, other.reach)
            val target = other.prepared.target
            val x = target.x + other.x - other.prepared.homeX
            val z = target.z + other.z - other.prepared.homeZ
            touchColliders?.let { colliders ->
                if (companionColliders[n].position(x, target.y, z)) colliders.follow(target, x, target.y, z)
            }
        }
    }

    /** Each near thing answers once by itself when its moment on the world clock has come. */
    private fun introduce(timeSec: Float) {
        if (stoodAtSec.isNaN()) stoodAtSec = timeSec
        timeStoodSec = timeSec - stoodAtSec
        for (target in touchTargets) {
            val cue = target.nearCue ?: continue
            if (timeStoodSec < cue.atSec || !introduced.add(target)) continue
            acts.clock = timeSec
            if (target.kind != TouchKind.SCHOOL) acts.touchScenery(target.x, target.z)
        }
    }

    private fun animateMovers(timeSec: Float, dt: Float, head: FloatArray?, schoolTouch: TouchEvent?, shortOfRoom: Boolean) {
        val sinceAmbient = timeSec - lastAmbientMoverSec
        val ambientDue = !shortOfRoom || sinceAmbient.isNaN() || sinceAmbient < 0f || sinceAmbient >= AMBIENT_STEP_SEC
        val ambientDt = if (sinceAmbient.isNaN() || sinceAmbient < 0f) dt else sinceAmbient.coerceAtMost(0.05f)
        if (ambientDue) lastAmbientMoverSec = timeSec
        val hx = head?.get(0) ?: 0f
        val hy = head?.get(1) ?: 1.65f
        val hz = head?.get(2) ?: TheMaking.PERSON_Z
        for (mover in group.movers) {
            val kind = mover.kind
            if (!kind.schooling && !ambientDue) continue
            val frames = mover.frames
            val live = frames.live
            val flock = if (standing && (kind.schooling || kind == WorldKind.BUTTERFLY || kind == WorldKind.CRANE)) {
                flocks.getOrPut(mover) { Flock(live.size) }
            } else null
            val moverDt = if (kind.schooling) dt else ambientDt
            if (head != null) flock?.person(moverDt, hx, hy, hz)
            for (school in frames.schools) {
                val target = schoolTargets[school]
                val touched = schoolTouch != null && schoolTouch.target === target
                if (touched && schoolTouch !== lastSchoolTouch && flock != null) {
                    lastSchoolTouch = schoolTouch
                    flock.burst(school.members)
                }
                val fullRate = !kind.schooling || touched || school.near(live, hx, hy, hz) ||
                    (flock != null && school.members.any(flock::disturbed))
                val elapsed = school.cadence.elapsed(timeSec, moverDt, fullRate) ?: continue
                for (i in school.members) {
                    val pose = MoverAnimator.computePose(kind, mover.basePoses[i], i, timeSec, mover.turns?.get(i) ?: 0f)
                    live[i] = if (flock != null) steerFlock(mover, flock, i, pose, timeSec, elapsed) else pose
                }
                // The near school, or the near crane, passes close by once it has introduced itself.
                val cue = touchTargets.firstOrNull { it.nearCue != null && (it === target || kind == WorldKind.CRANE && it.nearCue.scenery == kind) }?.nearCue
                if (cue != null && timeStoodSec >= cue.atSec) {
                    val since = timeStoodSec - cue.atSec
                    val pass = TouchReaction.nearPass(kind, since)
                    val grown = 1f + 0.15f * TouchReaction.nearStir(since)
                    for (i in school.members) {
                        val p = live[i]
                        live[i] = InstancePose(p.x + pass[0], p.y + pass[1], p.z + pass[2], p.yawRad, p.scale * grown, p.pitchRad, p.noseZ)
                    }
                }
                moverTargets[mover]?.forEach { movingTarget ->
                    val replyAt = moverReplies[movingTarget]
                    val reply = if (replyAt == null) 0f else TouchReaction.nearStir(timeSec - replyAt)
                    // Only the copies just posed, so that no copy swells twice.
                    for (i in movingTarget.members) if (i in school.members) {
                        val p = live[i]
                        val scale = p.scale * (1f + 0.2f * reply)
                        live[i] = p.copy(scale = scale)
                        // A box stands round a whole column and stays where it is.
                        if (movingTarget.shape != TouchShape.BOX) {
                            touchColliders?.follow(movingTarget, p.x, p.y, p.z, scale / mover.basePoses[i].scale)
                        }
                    }
                }
                for (i in school.members) {
                    val p = live[i]
                    // Keep the fish below the bottom of the scroll.
                    val pose = if (kind.schooling && p.x > 1.2f && p.z > -0.8f && p.z < 2.2f && p.y > 2.25f) {
                        p.copy(y = 2.25f)
                    } else p
                    live[i] = pose
                    mover.instanced.instances.update(frames.ids[i], pose.toTransform())
                }
                if (target != null) followTarget(target, school.members, live)
            }
        }
    }

    /** Lays the flock's own movement over the path, with every nose along the way it really goes. */
    private fun steerFlock(mover: MountedMover, flock: Flock, i: Int, path: InstancePose, timeSec: Float, dt: Float): InstancePose {
        val noseZ = mover.kind.schooling || mover.kind == WorldKind.BUTTERFLY || mover.kind == WorldKind.CRANE
        flock.step(i, dt, path.x, path.y, path.z)
        if (!flock.disturbed(i)) return path
        val before = MoverAnimator.computePose(mover.kind, mover.basePoses[i], i, timeSec - PATH_DT, mover.turns?.get(i) ?: 0f)
        val o = i * 3
        val vx = flock.velocity[o] + (path.x - before.x) / PATH_DT
        val vy = flock.velocity[o + 1] + (path.y - before.y) / PATH_DT
        val vz = flock.velocity[o + 2] + (path.z - before.z) / PATH_DT
        val flat = kotlin.math.hypot(vx, vz)
        val moving = flat * flat + vy * vy > 0.0025f
        fun yawAlong(x: Float, z: Float) = if (noseZ) kotlin.math.atan2(x, z) else kotlin.math.atan2(-z, x)
        val going = if (moving) yawAlong(vx, vz) else path.yawRad
        // The head leads: the nose is away from the person before the body follows.
        val yaw = going + LifePlayer.wrapAngle(yawAlong(flock.leadX[i], flock.leadZ[i]) - going) * flock.lead[i]
        return InstancePose(
            path.x + flock.offset[o], path.y + flock.offset[o + 1], path.z + flock.offset[o + 2],
            yaw,
            path.scale,
            if (moving) kotlin.math.atan2(vy, flat) else 0f,
            noseZ,
        )
    }

    private fun followTarget(target: TouchTarget, members: IntArray, live: Array<InstancePose>) {
        if (members.isEmpty()) return
        var sx = 0f; var sy = 0f; var sz = 0f
        for (i in members) { sx += live[i].x; sy += live[i].y; sz += live[i].z }
        val n = members.size
        touchColliders?.follow(target, sx / n, sy / n, sz / n)
    }

    private fun animateTouchBubbles(timeSec: Float, seabedTouch: TouchEvent?) {
        touchBubbles?.animate(timeSec)
        if (seabedTouch != null && seabedTouch !== lastSeabedTouch) {
            lastSeabedTouch = seabedTouch
            touchBubbles?.start(seabedTouch.x, seabedTouch.z, timeSec)
        }
    }

    fun release() {
        letPetalsFall(false)
        petals = null
        weatherCurtain = null
        fieldMetas.clear()
        airField.clear()
        heartGlowEnt = null
        heartGlowMat = null
        mistBatches.clear()
        lastMistUpdateSec = -1f
        lastCurrentUpdateSec = -1f
        lightWorld(0f)
        stillTheRoar()
        lifeFx.release()
        reflection = null
        currents.clear()
        lines.clear()
        pieces.clear()
        touchColliders?.release()
        touchColliders = null
        touchBubbles = null
        lastSeabedTouch = null
        flocks.clear()
        lastSchoolTouch = null
        schoolTargets.clear()
        moverTargets.clear()
        moverReplies.clear()
        lastAnimateSec = Float.NaN
        lastRigUpdateSec = -1f
        lastRigTouchRef = null
        avgFrameMs = 16.6f
        group.release()
        seaLight?.release()
        seaLight = null
        skin?.close()
        skin = null
    }

    companion object {
        private const val BEING_SHINE = 0.55f
        private const val CARPET_SHINE = 0.6f
        private const val GROUND_SHINE = 0.5f
        /** A roar's push this many times over lays the grass flat. */
        private const val FLATTEN = 1.6f
        private const val ROAR_LEAN = 0.12f
        /** Metres before the mouth where the lean of the bending plants is read. */
        private const val ROAR_LEAN_AT = 5f
        private const val WARM_STEPS = 20
        /** The step over which the speed along a path is measured. */
        private const val PATH_DT = 0.05f

        private const val ARMS_LENGTH = 0.8f

        /** The depth of a drawing that still lies on its plane. */
        const val FLAT = 0.04f

        /** A floating subject rises and sinks by this many metres, once in about 14 seconds. */
        private const val FLOAT = 0.04f
        private const val FLOAT_PACE = 0.45f

        /** Height over which a flyer's shadow shrinks to its smallest, and that smallest scale (IW-30C / IW-71). */
        private const val SHADOW_AIR_FADE = 4.2f
        private const val SHADOW_MIN_SCALE = 0.72f

        /** Only pace idle rig updates when smoothed frame time exceeds this threshold (never while walking). */
        private const val PACE_TRIGGER_MS = 24f
        private const val RIG_STEP_SEC = 0.036f
        private const val AMBIENT_STEP_SEC = 0.033f
    }
}

/** How much of a blade or blossom shows at [bloom] of its colour: faint and few in ink, whole in colour. */
internal fun inkShare(flower: Boolean, bloom: Float): Float {
    val ink = if (flower) 0f else INK_GRASS
    return ink + (1f - ink) * bloom.coerceIn(0f, 1f)
}

private const val INK_GRASS = 0.3f
