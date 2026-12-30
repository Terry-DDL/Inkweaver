package dev.inkweaver.app.look

import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.madeUpHead
import kotlin.random.Random
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.paint.CloudSea
import dev.inkweaver.app.paint.WorldLight
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.touch.ActPlayer
import dev.inkweaver.app.paint.CarpetLayout
import dev.inkweaver.app.paint.Contours
import dev.inkweaver.app.paint.SkyPanorama
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.touch.Obstacle
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.paint.PartRig
import dev.inkweaver.app.paint.PreparedPartRig
import dev.inkweaver.app.touch.ProximityState
import dev.inkweaver.app.touch.ProximityZone
import dev.inkweaver.app.paint.RigDrive
import dev.inkweaver.app.paint.SubjectActPlan
import dev.inkweaver.app.paint.NearOutline
import dev.inkweaver.app.paint.TouchWorld
import dev.inkweaver.app.touch.NearAttention
import dev.inkweaver.app.touch.TouchTarget
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.atan2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.system.exitProcess

private const val USE = """look.sh <answer.json> [--from person|level|front|three|side] [--at metres] [--times 0,2,4] [--being] [--near-sign guqin]
    [--sky panorama.rgb] [--sea sea.rgb] [--fov 79] [--mood dawn] [--ground grass] [--light sun] [--setting land] [--seed 7] [--size 640x480] [--before name] [--from head|headfront] out.png (made-SEED.json is a made-up being)"""

/** One picture of an answer as the app paints and moves it, without an emulator (docs/fast-loop.md). */
fun main(args: Array<String>) {
    val options = HashMap<String, String>()
    val plain = ArrayList<String>()
    var i = 0
    while (i < args.size) {
        val a = args[i++]
        if (a == "--being") options["being"] = "yes"
        else if (a.startsWith("--") && i < args.size) options[a.drop(2)] = args[i++]
        else plain += a
    }
    if (plain.size != 2) { println(USE); exitProcess(2) }
    val name = plain[0].substringAfterLast('/')
    val text = if (name.startsWith("made-")) madeUpHead(Random(name.removePrefix("made-").removeSuffix(".json").toLong()))
    else File(plain[0]).readText()
    val parsed = DesignParser.parse(text)
    if (parsed !is DesignResult.Success) { println("not read: ${plain[0]}: $parsed"); exitProcess(1) }
    var picture = frames(withWorld(parsed.design, options), options)
    options["join"]?.let { path ->
        val before = readRawPicture(File(path))
        // One moment stands side by side; a row of moments stands above its other build.
        val beside = before.w <= before.h * 2
        val both = if (beside) Picture(before.w + picture.w + 8, max(before.h, picture.h)) else Picture(max(before.w, picture.w), before.h + picture.h + 8)
        both.put(before, 0, 0)
        both.put(picture, if (beside) before.w + 8 else 0, if (beside) 0 else before.h + 8)
        picture = both
    }
    val out = File(plain[1])
    if (options["raw"] != null) DataOutputStream(out.outputStream().buffered()).use { it.writeInt(picture.w); it.writeInt(picture.h); it.write(picture.rgb) }
    else writePng(out, picture)
}

/** The same big-endian dimensions and packed RGB bytes that --raw writes. */
private fun readRawPicture(file: File): Picture = DataInputStream(file.inputStream().buffered()).use { input ->
    val width = input.readInt()
    val height = input.readInt()
    val byteCount = width.toLong() * height * 3
    require(width > 0 && height > 0 && byteCount in 1..Int.MAX_VALUE && file.length() == byteCount + 8) {
        "Invalid raw picture dimensions or pixel count: ${file.name}"
    }
    Picture(width, height, ByteArray(byteCount.toInt()).also(input::readFully))
}

private inline fun <reified T : Enum<T>> named(text: String?, other: T): T = if (text == null) other else enumValueOf<T>(text.uppercase())

private fun withWorld(d: FormDesign, o: Map<String, String>): FormDesign {
    if (listOf("mood", "ground", "light", "setting").none { it in o }) return d
    val w = d.world
    val ground = named<Ground>(o["ground"], w.ground)
    val plan = WorldPlan(
        mood = named<Mood>(o["mood"], w.mood), ground = ground, ridge = w.ridge, light = named<SkyLight>(o["light"], w.light),
        scatter = w.scatter, place = w.place, setting = o["setting"]?.let { named<Setting>(it, Setting.LAND) } ?: w.setting,
        space = w.space, landmark = w.landmark,
    )
    return FormDesign(d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, plan, d.nature, d.life)
}

/** Subject-only build limits: identical clay/skin/detail quality, zero background world items. */
val SUBJECT_FORM_LIMITS = FormLimits(
    sculptureTriangles = PaintLimits.FORM.sculptureTriangles,
    detailTriangles = PaintLimits.FORM.detailTriangles,
    sculptureStep = PaintLimits.FORM.sculptureStep,
    fieldCells = PaintLimits.FORM.fieldCells,
    fieldSamples = PaintLimits.FORM.fieldSamples,
    worldItems = 0,
)

/** Subject-only paint limits: skips grass/plant fields while keeping subject painting identical. */
val SUBJECT_PAINT_LIMITS = PaintLimits(fields = 0)

/** Copies [d] without background scatter/placed items so building only the being stays fast. */
fun subjectOnlyDesign(d: FormDesign): FormDesign {
    val w = d.world
    val plan = WorldPlan(w.mood, w.ground, w.ridge, w.light, emptyList(), emptyList(), w.setting)
    return FormDesign(
        d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, plan, d.nature, d.life,
        declaredLegs = d.declaredLegs, others = d.others, drawnLines = d.drawnLines,
    )
}

/** Real-world scale of [d] once out of the drawing, matching [CreatureLife]. */
fun worldScaleOf(d: FormDesign, batches: List<PaintedBatch>): Float {
    val life = d.effectiveLife()
    val stature = life.stature ?: return 1f
    var x0 = 1e9f; var x1 = -1e9f; var y0 = 1e9f; var y1 = -1e9f; var z0 = 1e9f; var z1 = -1e9f
    for (b in batches) for (k in b.positions.indices step 3) {
        x0 = min(x0, b.positions[k]); x1 = max(x1, b.positions[k])
        y0 = min(y0, b.positions[k + 1]); y1 = max(y1, b.positions[k + 1])
        z0 = min(z0, b.positions[k + 2]); z1 = max(z1, b.positions[k + 2])
    }
    val longest = max(x1 - x0, max(y1 - y0, z1 - z0)).coerceAtLeast(0.1f)
    val flyer = (life.can?.fly ?: 0f) > 0.3f || life.effectiveMotion(d).carry == dev.inkweaver.app.form.MotionCarry.FLOAT
    return (stature / longest).coerceIn(0.05f, if (flyer) 6f else 3f)
}

/** Eye-pair midpoint of [d], or the front-most 72% point along [frontAngle] when there are no eyes. */
fun faceCenterOf(d: FormDesign, batches: List<PaintedBatch>, frontAngle: Float): FloatArray {
    val eyes = d.details.filterIsInstance<Eye>()
    if (eyes.isNotEmpty()) {
        var x = 0f; var y = 0f; var z = 0f; var n = 0
        for (e in eyes) {
            x += e.center.x; y += e.center.y; z += e.center.z; n++
            if (e.mirror) { x += e.center.x; y += e.center.y; z -= e.center.z; n++ }
        }
        return floatArrayOf(x / n, y / n, z / n)
    }
    val fx = cos(frontAngle); val fz = sin(frontAngle)
    var x0 = 1e9f; var x1 = -1e9f; var y0 = 1e9f; var y1 = -1e9f; var z0 = 1e9f; var z1 = -1e9f
    var maxFwd = -1e9f
    for (b in batches) for (k in b.positions.indices step 3) {
        val x = b.positions[k]; val y = b.positions[k + 1]; val z = b.positions[k + 2]
        x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y); z0 = min(z0, z); z1 = max(z1, z)
        maxFwd = max(maxFwd, x * fx + z * fz)
    }
    val cx = (x0 + x1) * 0.5f; val cy = (y0 + y1) * 0.5f; val cz = (z0 + z1) * 0.5f
    val shift = (maxFwd - (cx * fx + cz * fz)).coerceAtLeast(0f) * 0.72f
    return floatArrayOf(cx + fx * shift, cy, cz + fz * shift)
}

/**
 * The real posing and life motor for one painted subject, shared by [LookKt] and the jury sheet.
 */
internal class SubjectStage(
    val design: FormDesign,
    val world: PaintedWorld,
    seed: Long,
    obstacles: List<Obstacle>? = null,
) {
    val mine: List<PaintedBatch> = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
    val x0: Float; val x1: Float; val y0: Float; val y1: Float; val z0: Float; val z1: Float
    val midX: Float; val midY: Float; val midZ: Float
    val front: Float = BodyFront.angle(design)
    val reach: Float = world.sculptureReach
    val worldScale: Float
    val rig: PartRig?
    val prepared: PreparedPartRig?
    val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
    val drive: RigDrive
    val life: CreatureLife
    val plan: SubjectActPlan?
    val player: ActPlayer?
    val prox = ProximityState()
    val skin: ((Float, Float, FloatArray) -> Unit)? = skinSampler(world)

    init {
        require(mine.isNotEmpty()) { "no body" }
        var lx0 = 1e9f; var lx1 = -1e9f; var ly0 = 1e9f; var ly1 = -1e9f; var lz0 = 1e9f; var lz1 = -1e9f
        for (b in mine) for (k in b.positions.indices step 3) {
            lx0 = min(lx0, b.positions[k]); lx1 = max(lx1, b.positions[k])
            ly0 = min(ly0, b.positions[k + 1]); ly1 = max(ly1, b.positions[k + 1])
            lz0 = min(lz0, b.positions[k + 2]); lz1 = max(lz1, b.positions[k + 2])
        }
        x0 = lx0; x1 = lx1; y0 = ly0; y1 = ly1; z0 = lz0; z1 = lz1
        midX = (x0 + x1) / 2; midY = (y0 + y1) / 2; midZ = (z0 + z1) / 2
        worldScale = worldScaleOf(design, mine)

        val rigs = design.effectiveLife().let { it.moves || it.motion != null } || design.nature.moves || design.kind == DesignKind.CREATURE
        rig = if (rigs) PartRig.create(design, groundY = y0, frontAngle = front) else null
        if (rig != null) {
            var skinBind: PartRig.SkinBinding? = null
            mine.forEachIndexed { n, b ->
                if (b.texture != PaintTexture.GRAIN || b.smoothSkin) {
                    val sb = rig.bindSmooth(b.positions, indices = b.indices)
                    sb.onSkin = b.contourBase
                    binds[n] = sb
                    if (b.texture == PaintTexture.SKIN) skinBind = sb
                }
            }
            mine.forEachIndexed { n, b ->
                if (b.texture == PaintTexture.GRAIN && !b.smoothSkin) {
                    binds[n] = rig.bindDetailsByComponent(b.positions, b.indices, skinBind = skinBind).also { it.onSkin = b.contourBase }
                }
            }
        }
        prepared = if (rig != null && binds.isNotEmpty()) {
            PreparedPartRig(rig, binds, shells = world.legShells[0], fans = world.movingFans[0].orEmpty())
        } else null
        drive = RigDrive(prepared, midX, midZ)
        val obs = obstacles ?: world.worldItems.map { Obstacle(it.x, it.z, it.core, it.kind) }
        life = CreatureLife(design, reach, obs, seed, legCount = rig?.legCount ?: 0, frontAngle = front)
        plan = SubjectActPlan.of(design, mine.map { it.positions }, mine.map { it.indices }, BooleanArray(mine.size) { mine[it].texture == PaintTexture.SOLID })
        player = plan?.let { p ->
            ActPlayer(p.rules) { rule ->
                val step = rule.step
                if (rule.kind == ActKind.STEP && step != null) life.play(LifeStep(step, strength = 0.7f, secs = maxOf(0.6f, rule.secs)))
            }
        }
    }

    fun touch(t: Float, eye: FloatArray) {
        life.touch(t, eye[0], eye[2])
        player?.touch("")
    }

    fun step(dt: Float, t: Float, eye: FloatArray) {
        life.advance(t, eye)
        val c = cos(-life.yaw); val s = sin(-life.yaw); val k = life.scale
        val dx = eye[0] - life.offsetX - midX; val dz = eye[2] - life.offsetZ - midZ
        val local = floatArrayOf(midX + (dx * c + dz * s) / k, (eye[1] - life.offsetY) / k, midZ + (dz * c - dx * s) / k)
        drive.update(dt, life, localHead = local)
        if (plan != null && player != null) {
            prox.radius = (reach * k).coerceAtLeast(0.25f)
            prox.y = (reach * k * 0.5f).coerceIn(0.4f, 1.8f)
            prox.x = midX * k; prox.z = midZ * k
            prox.update(dt, floatArrayOf(local[0] * k, local[1] * k, local[2] * k))
            val tag = if (prox.zone.ordinal >= ProximityZone.NEAR.ordinal) plan.parts.nearest(local[0], local[1], local[2]) else ""
            player.proximity(tag, prox.zone, prox.rushing)
            player.advance(dt)
        }
    }

    /** Current world-space posed batches, including distance-adaptive outlines. */
    fun posedBatches(away: Float): List<PaintedBatch> {
        val cy = cos(life.yaw); val sy = sin(life.yaw)
        val pitch = life.pitchDeg * PI.toFloat() / 180f
        val roll = (life.rollDeg + life.rollSpinDeg) * PI.toFloat() / 180f
        val cr = cos(roll); val sr = sin(roll)
        val cp = cos(pitch); val sp = sin(pitch)
        val squash = life.squashY.coerceIn(0.6f, 1.45f)
        val wide = life.scaleMul / sqrt(squash)
        val spin = life.rollSpinDeg * PI.toFloat() / 180f
        val axle = max(0.25f, midY)
        val shiftX = axle * sin(spin) * cy; val shiftY = axle * (1f - cos(spin)); val shiftZ = -axle * sin(spin) * sy
        return mine.mapIndexed { n, b ->
            val pose = (binds[n]?.outPos ?: b.positions).copyOf()
            if (plan != null && player != null && player.visible) plan.deform(n, pose, player::value)
            if (b.contourBase != null) {
                val far = if (binds[n] != null) b.positions else Contours.batchAtDistance(b, away).positions
                for (k in pose.indices) pose[k] += far[k] - b.positions[k]
            }
            for (k in pose.indices step 3) {
                val px = (pose[k] - midX) * wide; val py = pose[k + 1] * life.scaleMul * squash; val pz = (pose[k + 2] - midZ) * wide
                val rx = px * cr - py * sr; val ry = px * sr + py * cr
                val qy = ry * cp - pz * sp; val qz = ry * sp + pz * cp
                pose[k] = shiftX + midX + life.offsetX + rx * cy + qz * sy
                pose[k + 1] = shiftY + life.offsetY + qy
                pose[k + 2] = shiftZ + midZ + life.offsetZ + qz * cy - rx * sy
            }
            with(b) { PaintedBatch(texture, layer, pose, uvs, colors, inkColors, indices, transparent, twoSided) }
        }
    }

    /** Current local posed positions for batch [n] (no world offset/rotation, optional squash/deform). */
    fun localPositions(n: Int): FloatArray {
        val base = binds[n]?.outPos ?: mine[n].positions
        if (plan != null && player != null && player.visible) {
            val copy = base.copyOf()
            plan.deform(n, copy, player::value)
            return copy
        }
        return base
    }
}

/**
 * Computes `(eye, target)` looking from azimuth [yawRad] and elevation [elevRad] so [batches] fill about [fill]
 * (default two thirds) of a [width] x [height] viewport, whatever the being's size.
 */
fun frameTwoThirds(
    batches: List<PaintedBatch>,
    yawRad: Float,
    elevRad: Float,
    fovDeg: Float,
    width: Int,
    height: Int,
    fill: Float = 0.67f,
): Pair<FloatArray, FloatArray> {
    val src = batches.filter { it.contourBase == null }.ifEmpty { batches }
    val ce = cos(elevRad); val se = sin(elevRad)
    val dx = cos(yawRad) * ce; val dy = se; val dz = sin(yawRad) * ce
    // Forward is (-dx, -dy, -dz) from eye toward target; right and up match Renderer's camera basis.
    val fx = -dx; val fy = -dy; val fz = -dz
    val rl = sqrt(fx * fx + fz * fz).coerceAtLeast(1e-6f)
    val rx = -fz / rl; val rz = fx / rl
    val ux = -rz * fy; val uy = rz * fx - rx * fz; val uz = rx * fy

    var minR = 1e9f; var maxR = -1e9f; var minU = 1e9f; var maxU = -1e9f; var minD = 1e9f; var maxD = -1e9f
    for (b in src) {
        val p = b.positions
        for (i in p.indices step 3) {
            val x = p[i]; val y = p[i + 1]; val z = p[i + 2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            val pr = x * rx + z * rz
            val pu = x * ux + y * uy + z * uz
            val pd = x * dx + y * dy + z * dz
            if (pr < minR) minR = pr; if (pr > maxR) maxR = pr
            if (pu < minU) minU = pu; if (pu > maxU) maxU = pu
            if (pd < minD) minD = pd; if (pd > maxD) maxD = pd
        }
    }
    if (minR > maxR) return floatArrayOf(0f, 1.6f, 5f) to floatArrayOf(0f, 1f, 0f)
    val cr = (minR + maxR) * 0.5f; val cu = (minU + maxU) * 0.5f; val cd = (minD + maxD) * 0.5f
    val tx = rx * cr + ux * cu + dx * cd
    val ty = uy * cu + dy * cd
    val tz = rz * cr + uz * cu + dz * cd

    val halfV = tan(fovDeg * PI.toFloat() / 360f)
    val halfH = halfV * (width.toFloat() / height.toFloat())
    val limH = fill * halfH
    val limV = fill * halfV
    var away = 0.2f
    for (b in src) {
        val p = b.positions
        for (i in p.indices step 3) {
            val x = p[i] - tx; val y = p[i + 1] - ty; val z = p[i + 2] - tz
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            val pr = abs(x * rx + z * rz)
            val pu = abs(x * ux + y * uy + z * uz)
            val pd = x * dx + y * dy + z * dz
            val need = pd + max(pr / limH, pu / limV)
            if (need > away) away = need
        }
    }
    val eye = floatArrayOf(tx + dx * away, ty + dy * away, tz + dz * away)
    return eye to floatArrayOf(tx, ty, tz)
}

/** Renders [batches] cleanly on warm Xuan paper using [Renderer]. */
fun renderBeing(
    batches: List<PaintedBatch>,
    skin: ((Float, Float, FloatArray) -> Unit)?,
    eye: FloatArray,
    target: FloatArray,
    fovDeg: Float,
    width: Int,
    height: Int,
    paperHex: Int = 0xece5d4,
): Picture {
    val render = Renderer(width, height, eye, target, fovDeg)
    Painter.rgb(paperHex).let { render.sky(it, it, it) }
    for (b in batches.filter { !it.transparent } + batches.filter { it.transparent }) {
        render.draw(b, if (b.texture == PaintTexture.SKIN && skin != null) skin else sheetTexture(b.texture))
    }
    return render.picture()
}

private fun frames(d: FormDesign, o: Map<String, String>): Picture {
    val seed = o["seed"]?.toLong() ?: 7L
    val (width, height) = (o["size"] ?: "640x480").split("x").map { it.toInt() }
    val being = "being" in o
    val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
    val stage = if (world.batches.any { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }) SubjectStage(d, world, seed) else null
    val midX = stage?.midX ?: 0f; val midY = stage?.midY ?: 0f; val midZ = stage?.midZ ?: 0f
    val front = stage?.front ?: 0f; val reach = stage?.reach ?: 0f

    // Where the person stands: at the start of the app, or [at] metres from the middle of the being, never inside it.
    val from = o["from"] ?: "person"
    val turn = when (from) { "front" -> 0f; "three" -> 35f; "side" -> 90f; "head" -> 35f; "headfront" -> 0f; "person", "level" -> null; else -> error("--from $from") }
    val angle = if (turn == null) (PI / 2).toFloat() else front + turn * PI.toFloat() / 180f
    val at = o["at"]?.toFloat()
    val away = max(at ?: if (turn == null) 7f - midZ else reach * 2f + 1.5f, (stage?.let { max(it.x1 - it.x0, it.z1 - it.z0) } ?: 0f) / 2 + 0.15f)
    // A close view of the head: the middle of the eyes, seen from level with it.
    val eyes = d.details.filterIsInstance<Eye>().flatMap { e -> (if (e.mirror) listOf(1f, -1f) else listOf(1f)).map { P3(e.center.x, e.center.y, e.center.z * it) } }
    val face = if (from.startsWith("head") && eyes.isNotEmpty()) P3(eyes.map { it.x }.average().toFloat(), eyes.map { it.y }.average().toFloat(), eyes.map { it.z }.average().toFloat()) else null
    val headR = face?.let { f ->
        d.parts.filterIsInstance<Ball>().filter { !it.cut && hypot(hypot(it.center.x - f.x, it.center.y - f.y), it.center.z - f.z) < 1.6f * it.radii.x }
            .maxOfOrNull { (it.radii.x + it.radii.y + it.radii.z) / 3f }
    } ?: (reach * 0.3f)
    val given = o["eye"]?.split(",")?.map { it.toFloat() }?.toFloatArray()
    val eye = given ?: if (face != null) floatArrayOf(face.x + cos(angle) * headR * 5f, face.y + headR * 0.25f, face.z + sin(angle) * headR * 5f)
    else if (turn == null && at == null) floatArrayOf(0f, 1.6f, 7f)
    else floatArrayOf(midX + cos(angle) * away, if (away < 1.5f) midY + 0.25f else 1.6f, midZ + sin(angle) * away)

    val ground = if (being) null else ground(world)
    val around = if (being) emptyList() else surroundings(world)
    val above = if (being) null else o["sky"]?.let { readRawPicture(File(it)) }
    val panorama = SkyPanorama.of(world.mood, world.light, world.setting)
    // A sea of cloud fills the lower half of the sphere, turned until its light agrees with the sky's.
    val sky = above?.let { top ->
        val sea = o["sea"]?.let { readRawPicture(File(it)) } ?: return@let top
        require(sea.w == top.w && sea.h == top.h) { "Sky and sea must be the same size" }
        val turn = CloudSea.of(world.mood).sky.offsetU(world.sunDir) - (panorama ?: return@let top).offsetU(world.sunDir)
        val shift = Math.floorMod(Math.round(turn * sea.w), sea.w) * 3
        val row = sea.w * 3
        val both = top.rgb.copyOf(row * top.h * 2)
        for (y in 0 until sea.h) {
            sea.rgb.copyInto(both, (top.h + y) * row + shift, y * row, (y + 1) * row - shift)
            sea.rgb.copyInto(both, (top.h + y) * row, (y + 1) * row - shift, (y + 1) * row)
        }
        Picture(top.w, top.h * 2, both)
    }
    val near = o["near-sign"]?.let { name ->
        TouchWorld.targetsOf(world, d).firstOrNull { it.nearCue?.scenery?.name.equals(name, ignoreCase = true) }
            ?: error("No near target named $name")
    }
    val warm = near?.let { nearSignBatches(world, it, eye) }.orEmpty()

    val times = (o["times"] ?: "0").split(",").map { it.toFloat() }.sorted()
    val pictures = ArrayList<Picture>()
    val dt = 1f / 30f
    var t = 0f
    var first = true
    for (moment in times) {
        while (first || t < moment - dt / 2) {
            if (!first) t += dt
            first = false
            stage?.step(dt, t, eye)
        }
        val posed = stage?.posedBatches(away).orEmpty()
        val life = stage?.life
        val squash = life?.squashY?.coerceIn(0.6f, 1.45f) ?: 1f
        // --from level: the person looks straight ahead, as the headset does, not up at the being.
        val target = if (given != null || from == "level") floatArrayOf(eye[0], eye[1], eye[2] - 7f)
        else if (near != null) floatArrayOf(near.x, near.y, near.z)
        else if (life == null) floatArrayOf(eye[0], eye[1] + 2.1f, eye[2] - 7f)
        else if (face != null) floatArrayOf(face.x + life.offsetX, life.offsetY + (face.y - headR * 0.15f) * life.scaleMul * squash, face.z + life.offsetZ)
        else floatArrayOf(midX + life.offsetX, life.offsetY + midY * life.scaleMul * squash, midZ + life.offsetZ)
        val fov = o["fov"]?.toFloat() ?: if (stage == null) 74f else if (face != null) 40f else if (away < 1.5f) 70f else 55f
        val render = Renderer(width, height, eye, target, fov)
        val palette = world.palette
        // Storm has no sky painting: its sea of cloud lies under the colours of the palette.
        val stormSea = if (panorama == null && !being) o["sea"]?.let { readRawPicture(File(it)) } else null
        if (stormSea != null) {
            val upper = Painter.rgb(palette.top); val lower = Painter.rgb(palette.paper)
            val bytes = ByteArray(stormSea.rgb.size * 2)
            for (i in stormSea.rgb.indices) {
                val k = i / 3 / stormSea.w / (stormSea.h - 1f)
                bytes[i] = ((upper[i % 3] + (lower[i % 3] - upper[i % 3]) * k) * 255f).toInt().coerceIn(0, 255).toByte()
            }
            stormSea.rgb.copyInto(bytes, stormSea.rgb.size)
            render.panorama(Picture(stormSea.w, stormSea.h * 2, bytes), 0f, world.sunDir, floatArrayOf(0f, 0f, 0f), 0f)
        } else if (being) Painter.rgb(0xece5d4).let { render.sky(it, it, it) }
        else if (sky != null && panorama != null) {
            render.panorama(sky, panorama.offsetU(world.sunDir), world.sunDir,
                Painter.rgb(panorama.discColor).map(WorldLight::srgbToLinear).toFloatArray(),
                if (world.light == SkyLight.MOON) 0.066f else 0.05f)
        } else render.sky(Painter.rgb(palette.top), Painter.rgb(palette.paper), Painter.rgb(palette.paper))
        ground?.let { (mesh, texture) -> render.draw(mesh, texture) }
        val grass = if (sky == null) emptyList() else carpetAt(world, eye, target)
        val all = around + posed + grass
        if (sky != null) println("preview triangles: ${all.sumOf { it.triangles } + (ground?.first?.triangles ?: 0)}")
        for (b in all.filter { !it.transparent } + all.filter { it.transparent }) {
            render.draw(b, if (b.texture == PaintTexture.SKIN && stage?.skin != null) stage.skin else sheetTexture(b.texture))
        }
        for (outline in warm) render.draw(outline, null)
        pictures += render.picture()
    }
    val row = Picture(width * pictures.size + 8 * (pictures.size - 1), height)
    pictures.forEachIndexed { n, p -> row.put(p, n * (width + 8), 0) }
    return row
}

/** The being's own skin picture, as a texture of linear colours; null when it has none. */
fun skinSampler(world: PaintedWorld): ((Float, Float, FloatArray) -> Unit)? = world.skinPicture?.let { pic ->
    val lin = FloatArray(pic.width * pic.height * 3)
    for (k in pic.pixels.indices) for (c in 0..2) lin[k * 3 + c] = WorldLight.srgbToLinear((pic.pixels[k] shr (16 - c * 8) and 0xFF) / 255f)
    val sample: (Float, Float, FloatArray) -> Unit = { u, v, out ->
        val x = (u * pic.width).toInt().coerceIn(0, pic.width - 1); val y = (v * pic.height).toInt().coerceIn(0, pic.height - 1)
        val k = (y * pic.width + x) * 3
        out[0] = lin[k]; out[1] = lin[k + 1]; out[2] = lin[k + 2]; out[3] = 1f
    }
    sample
}

/** The ground as a mesh that follows the land, with the app's own near ground painting on it. */
private fun ground(world: PaintedWorld): Pair<PaintedBatch, (Float, Float, FloatArray) -> Unit> {
    val painting = world.paintGround()
    val reach = 60
    val side = reach * 2 + 1
    val pos = FloatArray(side * side * 3); val uv = FloatArray(side * side * 2)
    for (j in 0 until side) for (i in 0 until side) {
        val k = j * side + i; val x = (i - reach).toFloat(); val z = (j - reach).toFloat()
        pos[k * 3] = x; pos[k * 3 + 1] = world.land.height(x, z) - 0.01f; pos[k * 3 + 2] = z
        uv[k * 2] = x; uv[k * 2 + 1] = z
    }
    val idx = IntArray(reach * reach * 4 * 6)
    var at = 0
    for (j in 0 until side - 1) for (i in 0 until side - 1) {
        val a = j * side + i
        // Beyond the foot of a summit there is no ground; the triangle stays empty.
        val x = i - reach + 0.5f; val z = j - reach + 0.5f
        val ahead = z - WorldLayout.VIEWER_Z
        val gone = hypot(x, ahead) > world.land.end(atan2(ahead, x))
        for (v in intArrayOf(a, a + side, a + 1, a + 1, a + side, a + side + 1)) idx[at++] = if (gone) a else v
    }
    val white = FloatArray(side * side * 4) { 1f }
    val mesh = PaintedBatch(PaintTexture.SOLID, PaintLayer.NEAR, pos, uv, white, white, idx)
    // Beyond the painting the ground keeps the average colour of its middle.
    val mean = FloatArray(3); var n = 0
    val size = painting.size
    for (y in size / 4 until size * 3 / 4 step 16) for (x in size / 4 until size * 3 / 4 step 16) {
        val p = painting.color[y * size + x]
        for (c in 0..2) mean[c] += (p shr (16 - c * 8) and 0xFF) / 255f
        n++
    }
    for (c in 0..2) mean[c] /= n.toFloat()
    val per = size / painting.width
    return mesh to { x, z, out ->
        val px = floor((x + painting.width / 2) * per).toInt(); val py = floor((z + painting.width / 2) * per).toInt()
        val p = if (px in 0 until size && py in 0 until size) painting.color[py * size + px] else 0
        val a = (p ushr 24) / 255f
        for (c in 0..2) out[c] = WorldLight.srgbToLinear(mean[c] + ((p shr (16 - c * 8) and 0xFF) / 255f - mean[c]) * a)
        out[3] = 1f
    }
}

/** Everything that stands around the being: the still meshes, the moving items at rest, the plant fields and shadows. */
private fun surroundings(world: PaintedWorld): List<PaintedBatch> {
    val all = ArrayList<PaintedBatch>()
    all += world.batches.filter { it.layer != PaintLayer.SCULPTURE || it.subject != 0 }
    for (m in world.movers) for (item in m.items) all += copy(m.batch, item.x, item.y, item.z, item.yaw, item.scale)
    for (field in world.fields) for (k in field.copies.indices step 5) {
        val c = field.copies
        all += copy(field.batch, c[k], c[k + 1], c[k + 2], c[k + 3], c[k + 4])
    }
    world.shadows?.let { all += it }
    world.subjectShadow?.let { all += it }
    return all
}

private fun carpetAt(world: PaintedWorld, eye: FloatArray, target: FloatArray): List<PaintedBatch> {
    val carpet = world.carpet ?: return emptyList()
    val dx = target[0] - eye[0]; val dz = target[2] - eye[2]
    val line = max(hypot(dx, dz), 1e-5f)
    return buildList {
        for ((i, ring) in carpet.rings.withIndex()) {
            val layout = CarpetLayout(ring, carpet.open[i], carpet.ground, carpet.clear)
            layout.follow(eye[0], eye[2]) { _, _, _ -> }
            for ((s, sector) in layout.copies.withIndex()) {
                if (!layout.seen(s, dx / line, dz / line)) continue
                for (c in sector.filterNotNull()) {
                    add(copy(world.carpetBatches[i], c.x, c.y, c.z, c.yaw, 1f, c.height, if (c.mirrored) -1f else 1f))
                }
            }
        }
        for ((i, ribbon) in carpet.ribbonMeshes.withIndex()) {
            if (ribbon.seen(eye[0], eye[2], dx / line, dz / line)) add(world.carpetBatches[carpet.rings.size + i])
        }
    }
}

private fun copy(
    b: PaintedBatch, x: Float, y: Float, z: Float, yaw: Float, scale: Float,
    height: Float = scale, width: Float = scale,
): PaintedBatch {
    val c = cos(yaw); val s = sin(yaw)
    val p = FloatArray(b.positions.size)
    for (k in p.indices step 3) {
        val px = b.positions[k] * scale; val pz = b.positions[k + 2] * width
        p[k] = x + px * c + pz * s; p[k + 1] = y + b.positions[k + 1] * height; p[k + 2] = z + pz * c - px * s
    }
    return PaintedBatch(b.texture, b.layer, p, b.uvs, b.colors, b.inkColors, b.indices, b.transparent, b.twoSided)
}

/** Shows the actual outline batches at the peak of one attention cue. Movers are at their layout pose. */
private fun nearSignBatches(world: PaintedWorld, target: TouchTarget, eye: FloatArray): List<PaintedBatch> {
    val cue = NearAttention(listOf(target))
    cue.advance(0f, target, null, 0f)
    val opacity = cue.strength(target, 0.3f)
    val still = world.nearOutlines.filterKeys { NearOutline.matches(target, it) }.values.map {
        val d = NearOutline.depthOffset(target.x, target.y, target.z, eye)
        copy(it, d[0], d[1], d[2], 0f, 1f)
    }
    val moving = world.movers.flatMap { mover ->
        val shell = mover.nearOutline ?: return@flatMap emptyList()
        NearOutline.members(target, mover.kind, mover.items).map { i ->
            val item = mover.items[i]
            val d = NearOutline.depthOffset(item.x, item.y, item.z, eye)
            copy(shell, item.x + d[0], item.y + d[1], item.z + d[2], item.yaw, item.scale)
        }
    }
    return (still + moving).map { b ->
        val paint = b.colors.copyOf()
        for (i in 3 until paint.size step 4) paint[i] *= opacity
        PaintedBatch(b.texture, b.layer, b.positions, b.uvs, paint, b.inkColors, b.indices, transparent = true)
    }.also { check(it.isNotEmpty()) { "No outline for ${target.nearCue?.scenery}" } }
}
