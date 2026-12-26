package dev.inkweaver.app.look

import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Face
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.madeUpHead
import kotlin.random.Random
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.paint.WorldLight
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.touch.ActPlayer
import dev.inkweaver.app.paint.Contours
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
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.system.exitProcess

private const val USE = """look.sh <answer.json> [--from person|front|three|side] [--at metres] [--times 0,2,4] [--being]
    [--mood dawn] [--ground grass] [--light sun] [--setting land] [--seed 7] [--size 640x480] [--before name] [--face a|b|c] [--from head|headfront] out.png (made-SEED.json is a made-up being)"""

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
    options["face"]?.let { Face.style = named<Face.Style>(it, Face.Style.TODAY) }
    val text = if (plain[0].substringAfterLast('/').startsWith("made-")) {
        madeUpHead(Random(plain[0].substringAfterLast("made-").removeSuffix(".json").toLong()))
    } else File(plain[0]).readText()
    val parsed = DesignParser.parse(text)
    if (parsed !is DesignResult.Success) { println("not read: ${plain[0]}: $parsed"); exitProcess(1) }
    var picture = frames(withWorld(parsed.design, options), options)
    options["join"]?.let { path ->
        val before = DataInputStream(File(path).inputStream().buffered()).use { s ->
            val w = s.readInt(); val h = s.readInt()
            Picture(w, h, ByteArray(w * h * 3).also { s.readFully(it) })
        }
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

private inline fun <reified T : Enum<T>> named(text: String?, other: T): T = if (text == null) other else enumValueOf<T>(text.uppercase())

private fun withWorld(d: FormDesign, o: Map<String, String>): FormDesign {
    if (listOf("mood", "ground", "light", "setting").none { it in o }) return d
    val w = d.world
    val ground = named<Ground>(o["ground"], w.ground)
    val plan = WorldPlan(
        mood = named<Mood>(o["mood"], w.mood), ground = ground, ridge = w.ridge, light = named<SkyLight>(o["light"], w.light),
        scatter = w.scatter, place = w.place, setting = o["setting"]?.let { named<Setting>(it, Setting.LAND) } ?: w.setting,
    )
    return FormDesign(d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, plan, d.nature, d.life)
}

private fun frames(d: FormDesign, o: Map<String, String>): Picture {
    val seed = o["seed"]?.toLong() ?: 7L
    val (width, height) = (o["size"] ?: "640x480").split("x").map { it.toInt() }
    val being = "being" in o
    val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
    val mine = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
    require(mine.isNotEmpty()) { "no body" }

    var x0 = 1e9f; var x1 = -1e9f; var y0 = 1e9f; var y1 = -1e9f; var z0 = 1e9f; var z1 = -1e9f
    for (b in mine) for (k in b.positions.indices step 3) {
        x0 = minOf(x0, b.positions[k]); x1 = maxOf(x1, b.positions[k])
        y0 = minOf(y0, b.positions[k + 1]); y1 = maxOf(y1, b.positions[k + 1])
        z0 = minOf(z0, b.positions[k + 2]); z1 = maxOf(z1, b.positions[k + 2])
    }
    val midX = (x0 + x1) / 2; val midY = (y0 + y1) / 2; val midZ = (z0 + z1) / 2
    val front = BodyFront.angle(d)
    val reach = world.sculptureReach

    // Where the person stands: at the start of the app, or [at] metres from the middle of the being, never inside it.
    val from = o["from"] ?: "person"
    val turn = when (from) { "front" -> 0f; "three" -> 35f; "side" -> 90f; "head" -> 35f; "headfront" -> 0f; "person" -> null; else -> error("--from $from") }
    val angle = if (turn == null) (PI / 2).toFloat() else front + turn * PI.toFloat() / 180f
    val at = o["at"]?.toFloat()
    val away = max(at ?: if (turn == null) 7f - midZ else reach * 2f + 1.5f, max(x1 - x0, z1 - z0) / 2 + 0.15f)
    // A close view of the head: the middle of the eyes, seen from level with it.
    val headOnly = from.startsWith("head")
    val eyes = d.details.filterIsInstance<Eye>().flatMap { e -> (if (e.mirror) listOf(1f, -1f) else listOf(1f)).map { P3(e.center.x, e.center.y, e.center.z * it) } }
    val face = if (headOnly && eyes.isNotEmpty()) P3(eyes.map { it.x }.average().toFloat(), eyes.map { it.y }.average().toFloat(), eyes.map { it.z }.average().toFloat()) else null
    val headR = face?.let { f ->
        d.parts.filterIsInstance<Ball>().filter { !it.cut && hypot(hypot(it.center.x - f.x, it.center.y - f.y), it.center.z - f.z) < 1.6f * it.radii.x }
            .maxOfOrNull { (it.radii.x + it.radii.y + it.radii.z) / 3f }
    } ?: (reach * 0.3f)
    val eye = if (face != null) floatArrayOf(face.x + cos(angle) * headR * 4.2f, face.y + headR * 0.25f, face.z + sin(angle) * headR * 4.2f)
    else if (turn == null && at == null) floatArrayOf(0f, 1.6f, 7f)
    else floatArrayOf(midX + cos(angle) * away, if (away < 1.5f) midY + 0.25f else 1.6f, midZ + sin(angle) * away)

    // The real motor, as the stage runs it, with the person standing still where the eye is.
    val rigs = d.effectiveLife().let { it.moves || it.motion != null } || d.nature.moves || d.kind == DesignKind.CREATURE
    val rig = if (rigs) PartRig.create(d, groundY = y0, frontAngle = front) else null
    val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
    if (rig != null) {
        var skin: PartRig.SkinBinding? = null
        mine.forEachIndexed { n, b ->
            if (b.texture != PaintTexture.GRAIN) {
                binds[n] = rig.bindSmooth(b.positions, indices = b.indices)
                if (b.texture == PaintTexture.SKIN) skin = binds[n]
            }
        }
        mine.forEachIndexed { n, b -> if (b.texture == PaintTexture.GRAIN) binds[n] = rig.bindDetailsByComponent(b.positions, b.indices, skinBind = skin) }
    }
    val drive = RigDrive(if (rig != null && binds.isNotEmpty()) PreparedPartRig(rig, binds) else null, midX, midZ)
    val life = CreatureLife(d, reach, world.worldItems.map { Obstacle(it.x, it.z, it.core) }, seed, legCount = rig?.legCount ?: 0, frontAngle = front)
    val plan = SubjectActPlan.of(d, mine.map { it.positions }, mine.map { it.indices }, BooleanArray(mine.size) { mine[it].texture == PaintTexture.SOLID })
    val player = plan?.let { p ->
        ActPlayer(p.rules) { rule ->
            val step = rule.step
            if (rule.kind == ActKind.STEP && step != null) life.play(LifeStep(step, strength = 0.7f, secs = maxOf(0.6f, rule.secs)))
        }
    }
    val prox = ProximityState()

    val ground = if (being) null else ground(world)
    val skin = skinSampler(world)
    val around = if (being) emptyList() else surroundings(world)

    val times = (o["times"] ?: "0").split(",").map { it.toFloat() }.sorted()
    val pictures = ArrayList<Picture>()
    val dt = 1f / 30f
    var t = 0f
    var first = true
    for (moment in times) {
        while (first || t < moment - dt / 2) {
            if (!first) t += dt
            val step = dt
            first = false
            life.advance(t, eye)
            val c = cos(-life.yaw); val s = sin(-life.yaw); val k = life.scale
            val dx = eye[0] - life.offsetX - midX; val dz = eye[2] - life.offsetZ - midZ
            val local = floatArrayOf(midX + (dx * c + dz * s) / k, (eye[1] - life.offsetY) / k, midZ + (dz * c - dx * s) / k)
            drive.update(step, life, localHead = local)
            if (plan != null) {
                prox.radius = (reach * k).coerceAtLeast(0.25f)
                prox.y = (reach * k * 0.5f).coerceIn(0.4f, 1.8f)
                prox.x = midX * k; prox.z = midZ * k
                prox.update(step, floatArrayOf(local[0] * k, local[1] * k, local[2] * k))
                val tag = if (prox.zone.ordinal >= ProximityZone.NEAR.ordinal) plan.parts.nearest(local[0], local[1], local[2]) else ""
                player!!.proximity(tag, prox.zone, prox.rushing)
                player.advance(step)
            }
        }

        // The body as it stands in the world at this moment.
        val cy = cos(life.yaw); val sy = sin(life.yaw)
        val pitch = life.pitchDeg * PI.toFloat() / 180f
        val roll = (life.rollDeg + life.rollSpinDeg) * PI.toFloat() / 180f
        val squash = life.squashY.coerceIn(0.6f, 1.45f)
        val wide = life.scaleMul / sqrt(squash)
        val posed = mine.mapIndexed { n, b ->
            val pose = (binds[n]?.outPos ?: b.positions).copyOf()
            if (plan != null && player!!.visible) plan.deform(n, pose, player::value)
            // Outlines are as wide as the distance asks; their shift from rest goes along with the pose.
            if (b.contourBase != null) {
                val far = Contours.batchAtDistance(b, away).positions
                for (k in pose.indices) pose[k] += far[k] - b.positions[k]
            }
            for (k in pose.indices step 3) {
                val px = (pose[k] - midX) * wide; val py = pose[k + 1] * life.scaleMul * squash; val pz = (pose[k + 2] - midZ) * wide
                val rx = px * cos(roll) - py * sin(roll); val ry = px * sin(roll) + py * cos(roll)
                val qy = ry * cos(pitch) - pz * sin(pitch); val qz = ry * sin(pitch) + pz * cos(pitch)
                pose[k] = midX + life.offsetX + rx * cy + qz * sy
                pose[k + 1] = life.offsetY + qy
                pose[k + 2] = midZ + life.offsetZ + qz * cy - rx * sy
            }
            with(b) { PaintedBatch(texture, layer, pose, uvs, colors, inkColors, indices, transparent, twoSided) }
        }

        val target = if (face != null) floatArrayOf(face.x + life.offsetX, life.offsetY + (face.y - headR * 0.15f) * life.scaleMul * squash, face.z + life.offsetZ)
        else floatArrayOf(midX + life.offsetX, life.offsetY + midY * life.scaleMul * squash, midZ + life.offsetZ)
        val render = Renderer(width, height, eye, target, if (face != null) 40f else if (away < 1.5f) 70f else 55f)
        val palette = world.palette
        if (being) Painter.rgb(0xece5d4).let { render.sky(it, it, it) }
        else render.sky(Painter.rgb(palette.top), Painter.rgb(palette.paper), Painter.rgb(palette.paper))
        ground?.let { (mesh, texture) -> render.draw(mesh, texture) }
        val all = around + posed
        for (b in all.filter { !it.transparent } + all.filter { it.transparent }) {
            render.draw(b, if (b.texture == PaintTexture.SKIN && skin != null) skin else sheetTexture(b.texture))
        }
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
        for (v in intArrayOf(a, a + side, a + 1, a + 1, a + side, a + side + 1)) idx[at++] = v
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

private fun copy(b: PaintedBatch, x: Float, y: Float, z: Float, yaw: Float, scale: Float): PaintedBatch {
    val c = cos(yaw); val s = sin(yaw)
    val p = FloatArray(b.positions.size)
    for (k in p.indices step 3) {
        val px = b.positions[k] * scale; val pz = b.positions[k + 2] * scale
        p[k] = x + px * c + pz * s; p[k + 1] = y + b.positions[k + 1] * scale; p[k + 2] = z + pz * c - px * s
    }
    return PaintedBatch(b.texture, b.layer, p, b.uvs, b.colors, b.inkColors, b.indices, b.transparent, b.twoSided)
}
