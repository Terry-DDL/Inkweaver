package dev.inkweaver.app.content

import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.isActive

/** Sanitizes and splits text shown on the scroll (keeping legacy short-title helpers for existing callers). */
internal object InscriptionText {
    const val MOST = 12
    const val MOST_HORIZONTAL = 24
    const val MAX_NAME_CHARS = 40
    const val MAX_STORY_CHARS = 200
    const val MAX_MOOD_CHARS = dev.inkweaver.app.form.LifeParser.MAX_MOOD_CHARS

    fun isCjk(name: String): Boolean = name.any(::isCjkChar)

    internal fun isCjkChar(c: Char): Boolean {
        val block = Character.UnicodeBlock.of(c)
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
            block == Character.UnicodeBlock.HIRAGANA ||
            block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            block == Character.UnicodeBlock.BOPOMOFO
    }

    /** Strips control/format characters, collapses whitespace, and caps at [maxGraphemes], after a whole word. */
    fun sanitize(raw: String?, maxGraphemes: Int): String {
        if (raw.isNullOrBlank() || maxGraphemes <= 0) return ""
        val cleaned = buildString(raw.length) {
            var pendingSpace = false
            for (c in raw) {
                if (isPlain(c)) {
                    if (pendingSpace) {
                        append(' ')
                        pendingSpace = false
                    }
                    append(c)
                } else if (isNotEmpty()) {
                    pendingSpace = true
                }
            }
        }
        if (cleaned.isEmpty()) return ""
        val graphemes = letterList(cleaned)
        if (graphemes.size <= maxGraphemes) return cleaned
        val most = graphemes.take(maxGraphemes).joinToString("").length
        return dev.inkweaver.app.form.LifeParser.wholeWords(cleaned, most)
    }

    /** Plain trimmed display title for short horizontal banners. */
    fun horizontalTitle(name: String): String {
        val clean = name.map { if (isPlain(it)) it else ' ' }.joinToString("").trim().replace(Regex("\\s+"), " ")
        if (clean.length <= MOST_HORIZONTAL) return clean
        val words = clean.split(' ').filter { it.isNotEmpty() }
        val kept = ArrayDeque<String>()
        for (word in words.asReversed()) {
            val len = kept.sumOf { it.length + 1 } + word.length
            if (len > MOST_HORIZONTAL) break
            kept.addFirst(word)
        }
        return if (kept.isEmpty()) words.lastOrNull()?.take(MOST_HORIZONTAL).orEmpty() else kept.joinToString(" ")
    }

    /** The last whole words that fit, because the noun stands last: "Silkfin Brocade Carp" becomes "Brocade Carp". */
    fun letters(name: String): List<String> {
        val words = letterList(name.map { if (isPlain(it)) it else ' ' }.joinToString("")).joinToString("").split(' ').filter { it.isNotEmpty() }.map(::letterList)
        val kept = ArrayDeque<List<String>>()
        for (word in words.asReversed()) {
            if (kept.sumOf { it.size + 1 } + word.size > MOST) break
            kept.addFirst(word)
        }
        if (kept.isEmpty()) return words.lastOrNull()?.take(MOST).orEmpty()
        return kept.reduce { line, word -> line + " " + word }
    }

    private fun isPlain(c: Char) = !c.isWhitespace() && !c.isISOControl() && Character.getType(c) != Character.FORMAT.toInt()

    /** As a reader counts them, so that no accent or surrogate is torn off. */
    internal fun letterList(text: String): List<String> {
        val breaks = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
        return generateSequence(breaks.first()) { breaks.next().takeIf { it != BreakIterator.DONE } }.zipWithNext { a, b -> text.substring(a, b) }.toList()
    }
}

/** The sanitized lines shown on the scroll; any empty field is omitted when laid out and rendered. */
internal data class ScrollContent(
    val name: String = "",
    val story: String = "",
    val mood: String = "",
) {
    val isEmpty: Boolean get() = name.isEmpty() && story.isEmpty() && mood.isEmpty()
    val hasName: Boolean get() = name.isNotEmpty()
    val hasStory: Boolean get() = story.isNotEmpty()
    val hasMood: Boolean get() = mood.isNotEmpty()

    companion object {
        val EMPTY = ScrollContent()

        fun of(name: String?, story: String?, mood: String?): ScrollContent = ScrollContent(
            name = InscriptionText.sanitize(name, InscriptionText.MAX_NAME_CHARS),
            story = InscriptionText.sanitize(story, InscriptionText.MAX_STORY_CHARS),
            mood = InscriptionText.sanitize(mood, InscriptionText.MAX_MOOD_CHARS),
        )
    }
}

/** Reading duration and unroll/close animation timing for the scroll. */
internal object ScrollTiming {
    const val WORDS_PER_SECOND = 3.0f
    const val BASE_SECONDS = 2.5f
    const val MIN_HOLD_SECONDS = 6.0f
    const val MAX_HOLD_SECONDS = 14.0f
    const val OPEN_SECONDS = 0.65f
    const val CLOSE_SECONDS = 0.60f
    const val RETURN_CLOSE_SECONDS = 0.25f

    /** Counts words across Latin tokens and CJK characters (2 CJK characters ≈ 1 word). */
    fun wordCount(text: String): Int {
        if (text.isBlank()) return 0
        var words = 0
        var cjk = 0
        var inToken = false
        for (c in text) {
            if (InscriptionText.isCjkChar(c)) {
                if (inToken) {
                    words++
                    inToken = false
                }
                cjk++
            } else if (c.isWhitespace()) {
                if (inToken) {
                    words++
                    inToken = false
                }
            } else {
                inToken = true
            }
        }
        if (inToken) words++
        return words + (cjk + 1) / 2
    }

    fun wordCount(content: ScrollContent): Int =
        wordCount(content.name) + wordCount(content.story) + wordCount(content.mood)

    /** How long the scroll stays open: about 3 words a second, clamped to 6..14 s. */
    fun readSeconds(content: ScrollContent): Float {
        val words = wordCount(content)
        return (BASE_SECONDS + words / WORDS_PER_SECOND).coerceIn(MIN_HOLD_SECONDS, MAX_HOLD_SECONDS)
    }
}

/** Computed wrapped lines and panel geometry so nothing is ever cut off. */
internal data class ScrollMetrics(
    val widthDp: Float,
    val heightDp: Float,
    val widthM: Float,
    val heightM: Float,
    val nameLines: List<String>,
    val storyLines: List<String>,
    val moodLines: List<String>,
)

/**
 * Physical typography and conservative line-wrapping for the 1.5 m reading scroll.
 * At 0.80 m across 560 dp (1.429 mm/dp):
 * - Name at 50 sp -> 7.14 cm em-height (~5.0 cm cap-height, >= 5 cm)
 * - Story and mood at 25 sp -> 3.57 cm em-height (~2.5 cm cap-height, >= 2.5 cm)
 * - Angular width at 1.5 m is 25.8° (< 1/3 of headset view).
 */
internal object ScrollLayout {
    const val DISTANCE_M = 1.5f
    const val PANEL_WIDTH_DP = 480f
    const val PANEL_WIDTH_M = 0.80f * PANEL_WIDTH_DP / 560f
    const val METERS_PER_DP = PANEL_WIDTH_M / PANEL_WIDTH_DP

    const val NAME_FONT_SP = 52f
    const val NAME_LINE_HEIGHT_DP = 60f
    const val STORY_FONT_SP = 26f
    const val STORY_LINE_HEIGHT_DP = 35f
    const val MOOD_FONT_SP = 26f
    const val MOOD_LINE_HEIGHT_DP = 34f

    const val ROLLER_WIDTH_DP = 14f
    const val HORIZONTAL_PAD_DP = 24f
    const val VERTICAL_PAD_DP = 22f
    const val SEAL_SIZE_DP = 46f
    const val SEAL_GAP_DP = 16f
    const val DIVIDER_TOTAL_DP = 21f
    const val MOOD_GAP_DP = 12f
    const val MOOD_DOT_GUTTER_DP = 18f
    const val BOTTOM_SAFETY_DP = 20f
    const val MIN_HEIGHT_DP = 156f
    const val SPARE_DP = 2f * STORY_LINE_HEIGHT_DP

    const val BODY_TEXT_WIDTH_DP = PANEL_WIDTH_DP - 2f * ROLLER_WIDTH_DP - 2f * HORIZONTAL_PAD_DP
    const val HEADER_TEXT_WIDTH_DP = BODY_TEXT_WIDTH_DP - SEAL_SIZE_DP - SEAL_GAP_DP

    private const val WIDTH_SAFETY = 1.04f
    private const val CAP_HEIGHT_RATIO = 0.70f

    /** Conservative visible capital-letter height in metres at [DISTANCE_M]. */
    fun capHeightMeters(fontSp: Float): Float = fontSp * METERS_PER_DP * CAP_HEIGHT_RATIO

    fun measure(content: ScrollContent): ScrollMetrics {
        val nameLines = if (content.hasName) wrap(content.name, HEADER_TEXT_WIDTH_DP, NAME_FONT_SP) else emptyList()
        val storyWidth = if (content.hasName) BODY_TEXT_WIDTH_DP else HEADER_TEXT_WIDTH_DP
        val storyLines = if (content.hasStory) wrap(content.story, storyWidth, STORY_FONT_SP) else emptyList()
        val moodBaseWidth = if (content.hasName || content.hasStory) BODY_TEXT_WIDTH_DP else HEADER_TEXT_WIDTH_DP
        val moodLines = if (content.hasMood) wrap(content.mood, moodBaseWidth - MOOD_DOT_GUTTER_DP, MOOD_FONT_SP) else emptyList()

        val nameH = if (nameLines.isNotEmpty()) maxOf(nameLines.size * NAME_LINE_HEIGHT_DP, SEAL_SIZE_DP) else 0f
        val dividerH = if (nameLines.isNotEmpty() && (storyLines.isNotEmpty() || moodLines.isNotEmpty())) DIVIDER_TOTAL_DP else 0f
        val storyH = if (storyLines.isNotEmpty()) {
            maxOf(storyLines.size * STORY_LINE_HEIGHT_DP, if (nameLines.isEmpty()) SEAL_SIZE_DP else 0f)
        } else {
            0f
        }
        val moodGapH = if (storyLines.isNotEmpty() && moodLines.isNotEmpty()) MOOD_GAP_DP else 0f
        val moodH = if (moodLines.isNotEmpty()) {
            maxOf(moodLines.size * MOOD_LINE_HEIGHT_DP, if (nameLines.isEmpty() && storyLines.isEmpty()) SEAL_SIZE_DP else 0f)
        } else {
            0f
        }

        val heightDp = (VERTICAL_PAD_DP * 2f + nameH + dividerH + storyH + moodGapH + moodH + BOTTOM_SAFETY_DP)
            .coerceAtLeast(MIN_HEIGHT_DP)
        return ScrollMetrics(
            widthDp = PANEL_WIDTH_DP,
            heightDp = heightDp,
            widthM = PANEL_WIDTH_M,
            heightM = heightDp * METERS_PER_DP,
            nameLines = nameLines,
            storyLines = storyLines,
            moodLines = moodLines,
        )
    }

    /** Wraps [text] into lines that fit within [maxWidthDp] at [fontSp] without dropping any characters. */
    fun wrap(text: String, maxWidthDp: Float, fontSp: Float): List<String> {
        if (text.isBlank()) return emptyList()
        val limit = maxWidthDp.coerceAtLeast(fontSp * 2f)
        val tokens = tokenize(text)
        val lines = ArrayList<String>()
        val current = StringBuilder()
        var currentW = 0f
        val spaceW = charWidthDp(' ', fontSp)

        fun flush() {
            if (current.isNotEmpty()) {
                lines.add(current.toString())
                current.setLength(0)
                currentW = 0f
            }
        }

        for (token in tokens) {
            val tokenW = tokenWidthDp(token.text, fontSp)
            if (current.isEmpty()) {
                if (tokenW <= limit) {
                    current.append(token.text)
                    currentW = tokenW
                } else {
                    appendBrokenWord(token.text, limit, fontSp, lines, current) { currentW = it }
                }
            } else {
                val sep = if (token.spaceBefore) " " else ""
                val sepW = if (token.spaceBefore) spaceW else 0f
                if (currentW + sepW + tokenW <= limit) {
                    current.append(sep).append(token.text)
                    currentW += sepW + tokenW
                } else {
                    flush()
                    if (tokenW <= limit) {
                        current.append(token.text)
                        currentW = tokenW
                    } else {
                        appendBrokenWord(token.text, limit, fontSp, lines, current) { currentW = it }
                    }
                }
            }
        }
        flush()
        return lines
    }

    private class Token(val text: String, val spaceBefore: Boolean)

    private fun tokenize(text: String): List<Token> {
        val out = ArrayList<Token>()
        val buf = StringBuilder()
        var pendingSpace = false
        for (g in InscriptionText.letterList(text)) {
            val first = g[0]
            if (first.isWhitespace()) {
                if (buf.isNotEmpty()) {
                    out.add(Token(buf.toString(), pendingSpace && out.isNotEmpty()))
                    buf.setLength(0)
                }
                pendingSpace = true
            } else if (InscriptionText.isCjkChar(first)) {
                if (buf.isNotEmpty()) {
                    out.add(Token(buf.toString(), pendingSpace && out.isNotEmpty()))
                    buf.setLength(0)
                    pendingSpace = false
                }
                out.add(Token(g, pendingSpace && out.isNotEmpty()))
                pendingSpace = false
            } else {
                buf.append(g)
                // A joined word may break after its hyphen, not in the middle of a part.
                if (g == "-") {
                    out.add(Token(buf.toString(), pendingSpace && out.isNotEmpty()))
                    buf.setLength(0)
                    pendingSpace = false
                }
            }
        }
        if (buf.isNotEmpty()) out.add(Token(buf.toString(), pendingSpace && out.isNotEmpty()))
        return out
    }

    private fun appendBrokenWord(
        word: String,
        limit: Float,
        fontSp: Float,
        lines: MutableList<String>,
        current: StringBuilder,
        setCurrentW: (Float) -> Unit,
    ) {
        var w = 0f
        for (g in InscriptionText.letterList(word)) {
            val gw = tokenWidthDp(g, fontSp)
            if (current.isNotEmpty() && w + gw > limit) {
                lines.add(current.toString())
                current.setLength(0)
                w = 0f
            }
            current.append(g)
            w += gw
        }
        setCurrentW(w)
    }

    internal fun tokenWidthDp(text: String, fontSp: Float): Float {
        var total = 0f
        for (c in text) total += charWidthDp(c, fontSp)
        return total
    }

    private fun charWidthDp(c: Char, fontSp: Float): Float {
        val ratio = when {
            InscriptionText.isCjkChar(c) -> 1.02f
            c == ' ' -> 0.28f
            c in "WMQG@%" -> 0.84f
            c.isUpperCase() || c.isDigit() -> 0.68f
            c in "ilIjtfr1.,:;'!|()-" -> 0.32f
            else -> 0.50f
        }
        return fontSp * ratio * WIDTH_SAFETY
    }
}

/** Where the open scroll stands in stage metres, turned toward the person's eye. */
internal data class ScrollPose(
    val x: Float,
    val y: Float,
    val z: Float,
    val yawDeg: Float,
    val pitchDeg: Float,
    /** Below 1 where the head leaves no room beside it. */
    val scale: Float = 1f,
) {
    /** True when the open scroll here, [heightM] high at full size, would hide the being, as the person sees both. */
    fun liesOver(head: HeadView?, being: FloatArray?, heightM: Float): Boolean {
        val h = head ?: return false
        val dx = x - h.x; val dy = y - h.y; val dz = z - h.z
        val far = hypot(dx, dz).coerceAtLeast(0.05f)
        return InView.hides(
            h, being,
            bearing = atan2(-dx, -dz) / RAD_DEG, elevation = atan2(dy, far) / RAD_DEG,
            halfWide = atan2(ScrollLayout.PANEL_WIDTH_M * 0.5f * scale, DISTANCE_M) / RAD_DEG,
            halfHigh = atan2(heightM * 0.5f * scale, DISTANCE_M) / RAD_DEG,
        )
    }

    fun toward(to: ScrollPose, k: Float) = ScrollPose(
        x + (to.x - x) * k, y + (to.y - y) * k, z + (to.z - z) * k,
        lerpAngleDeg(yawDeg, to.yawDeg, k), pitchDeg + (to.pitchDeg - pitchDeg) * k, scale + (to.scale - scale) * k,
    )

    companion object {
        private const val RAD_DEG = (Math.PI / 180.0).toFloat()
        /** So much farther aside than usual the scroll may stand and still be in the picture. */
        private const val FARTHER = 1.7f
        const val SMALL = 0.7f
        const val DISTANCE_M = ScrollLayout.DISTANCE_M
        /** Aside, so that who stands straight ahead stays in sight and the outer end stays in a narrow picture. */
        const val SIDE_LEFT_DEG = 15f
        /** The top edge is this far under the eye, the bottom edge no further than [LOWEST_EDGE_DEG]. */
        private const val TOP_EDGE_DEG = 2f
        private const val LOWEST_EDGE_DEG = 20f
        private const val MIN_ELEVATION_DEG = -20f
        private const val MAX_ELEVATION_DEG = 6f
        private const val RAD = (Math.PI / 180.0).toFloat()

        /**
         * [being] is where it is in stage metres: x and z over the floor, its reach, and where it has a head also the
         * head's x, height, z and radius. The scroll takes the side where the head is not; where the head is in the way
         * there too, it hangs lower and is smaller.
         */
        fun inFrontOf(head: HeadView?, being: FloatArray? = null, heightM: Float = 0.3f): ScrollPose {
            val h = head ?: referenceHead()
            val heading = if (hypot(h.fx, h.fz) > 0.3f) atan2(-h.fx, -h.fz) / RAD else 0f
            val headPitch = asin(h.fy.coerceIn(-1f, 1f)) / RAD
            // Keep reading height comfortable even when the person looked down at the control bar to tap the scroll.
            val half = atan2(heightM * 0.5f, DISTANCE_M) / RAD
            val below = minOf(TOP_EDGE_DEG + half, LOWEST_EDGE_DEG - half)
            val elevation = (headPitch * 0.25f - below).coerceIn(MIN_ELEVATION_DEG, MAX_ELEVATION_DEG)
            val side = aside(h, heading, being)
            return free(h, being, heightM)
                // Nowhere free: small and low on the side the being is not.
                ?: at(h, wrapDeg(heading + side), low(headPitch, heightM, elevation), SMALL)
        }

        /**
         * A place where the scroll lies neither over the being's head nor over more than [MOST_COVERED] of its body:
         * first beside it at full size, the side the being is not before the other one, then a little farther out, then
         * the same places lower and smaller. Null when there is none.
         */
        fun free(head: HeadView?, being: FloatArray?, heightM: Float): ScrollPose? {
            val h = head ?: referenceHead()
            val heading = if (hypot(h.fx, h.fz) > 0.3f) atan2(-h.fx, -h.fz) / RAD else 0f
            val headPitch = asin(h.fy.coerceIn(-1f, 1f)) / RAD
            val half = atan2(heightM * 0.5f, DISTANCE_M) / RAD
            val below = minOf(TOP_EDGE_DEG + half, LOWEST_EDGE_DEG - half)
            val elevation = (headPitch * 0.25f - below).coerceIn(MIN_ELEVATION_DEG, MAX_ELEVATION_DEG)
            val side = aside(h, heading, being)
            for ((tilt, scale) in listOf(elevation to 1f, low(headPitch, heightM, elevation) to SMALL)) {
                for (deg in floatArrayOf(side, -side, side * FARTHER, -side * FARTHER)) {
                    val pose = at(h, wrapDeg(heading + deg), tilt, scale)
                    if (!pose.liesOver(h, being, heightM)) return pose
                }
            }
            return null
        }

        private fun low(headPitch: Float, heightM: Float, elevation: Float): Float {
            val smallHalf = atan2(heightM * SMALL * 0.5f, DISTANCE_M) / RAD
            return (headPitch * 0.25f - (LOWEST_EDGE_DEG - smallHalf)).coerceIn(MIN_ELEVATION_DEG, elevation.coerceAtLeast(MIN_ELEVATION_DEG))
        }

        private fun at(h: HeadView, bearing: Float, elevation: Float, scale: Float): ScrollPose {
            val e = elevation * RAD
            val flat = DISTANCE_M * cos(e)
            val b = bearing * RAD
            return ScrollPose(
                x = h.x - flat * sin(b),
                y = h.y + DISTANCE_M * sin(e),
                z = h.z - flat * cos(b),
                yawDeg = bearing,
                pitchDeg = elevation,
                scale = scale,
            )
        }

        private fun referenceHead() = HeadView(
            ContractToWorldTransform.REFERENCE_EYE_WORLD.x,
            ContractToWorldTransform.REFERENCE_EYE_WORLD.y,
            ContractToWorldTransform.REFERENCE_EYE_WORLD.z,
            0f, 0f, -1f,
        )

        /** Left positive: on the side the being is not. */
        private fun aside(h: HeadView, heading: Float, being: FloatArray?): Float {
            if (being == null) return SIDE_LEFT_DEG
            val head = being.size >= 7
            val at = wrapDeg(atan2(h.x - being[if (head) 3 else 0], h.z - being[if (head) 5 else 1]) / RAD - heading)
            return if (at > 0f) -SIDE_LEFT_DEG else SIDE_LEFT_DEG
        }

        internal fun wrapDeg(deg: Float): Float = (((deg % 360f) + 540f) % 360f) - 180f

        internal fun lerpAngleDeg(from: Float, to: Float, t: Float): Float =
            wrapDeg(from + wrapDeg(to - from) * t)
    }
}

/** Per-frame 3D transform of the open scroll entity. */
internal data class ScrollTransform(
    val visible: Boolean,
    val x: Float,
    val y: Float,
    val z: Float,
    val pitchDeg: Float,
    val yawDeg: Float,
    val scaleX: Float,
    val scaleY: Float,
    val scaleZ: Float,
) {
    companion object {
        val HIDDEN = ScrollTransform(false, 0f, -10f, 5f, 0f, 0f, 0.001f, 0.001f, 0.001f)
    }
}

internal enum class ScrollPhase { HIDDEN, OPENING, OPEN, CLOSING, ROLLED }

/**
 * Pure-Kotlin state machine driving the scroll's lifecycle:
 * auto-open when the world stands in colour -> reading hold -> auto-close to the control bar ->
 * re-open on touch as often as wanted -> re-open on late AI name change -> clear cleanly on Return/Enter.
 */
internal class ScrollController {
    var phase: ScrollPhase = ScrollPhase.HIDDEN
        private set
    var content: ScrollContent = ScrollContent.EMPTY
        private set
    var layout: ScrollMetrics = ScrollLayout.measure(ScrollContent.EMPTY)
        private set
    var progress: Float = 0f
        private set
    var holdSeconds: Float = ScrollTiming.MIN_HOLD_SECONDS
        private set
    var openElapsedSeconds: Float = 0f
        private set
    var openedByTouch: Boolean = false
        private set
    var openPose: ScrollPose = ScrollPose.inFrontOf(null)
        private set

    private var goal: ScrollPose? = null
    /** Where it is on its way to, or null. */
    val glidingTo: ScrollPose? get() = goal
    private var sinceMove = MOVE_EVERY_SECONDS

    private var entered: Boolean = false
    private var lastOpenedName: String? = null
    private var closingForReturn: Boolean = false

    val isLoopActive: Boolean
        get() = phase == ScrollPhase.OPENING || phase == ScrollPhase.OPEN || phase == ScrollPhase.CLOSING

    val buttonState: ScrollButtonState
        get() = when {
            !entered || phase == ScrollPhase.HIDDEN || closingForReturn || content.isEmpty -> ScrollButtonState.HIDDEN
            phase == ScrollPhase.OPENING || phase == ScrollPhase.OPEN -> ScrollButtonState.OPEN
            else -> ScrollButtonState.ROLLED
        }

    /** Begins a fresh Enter session. */
    fun onEnterWorld() {
        entered = true
        phase = ScrollPhase.HIDDEN
        content = ScrollContent.EMPTY
        layout = ScrollLayout.measure(ScrollContent.EMPTY)
        progress = 0f
        openElapsedSeconds = 0f
        openedByTouch = false
        lastOpenedName = null
        closingForReturn = false
    }

    /** Leaves the world on Return or Reset: rolls away smoothly if open, or hides at once if already rolled. */
    fun onExitWorld() {
        entered = false
        lastOpenedName = null
        if (progress > 0.01f && (phase == ScrollPhase.OPENING || phase == ScrollPhase.OPEN || phase == ScrollPhase.CLOSING)) {
            closingForReturn = true
            phase = ScrollPhase.CLOSING
        } else {
            phase = ScrollPhase.HIDDEN
            content = ScrollContent.EMPTY
            layout = ScrollLayout.measure(ScrollContent.EMPTY)
            progress = 0f
            openElapsedSeconds = 0f
            closingForReturn = false
        }
    }

    /** Supplies the current steady-world content. Re-opens once more if a late AI answer changes the name. */
    fun onContent(next: ScrollContent, head: HeadView?, being: FloatArray? = null) {
        if (!entered || next.isEmpty) return
        if (phase == ScrollPhase.HIDDEN) {
            content = next
            layout = ScrollLayout.measure(next)
            lastOpenedName = next.name
            holdSeconds = ScrollTiming.readSeconds(next)
            place(head, being)
            progress = 0f
            openElapsedSeconds = 0f
            openedByTouch = false
            closingForReturn = false
            phase = ScrollPhase.OPENING
            return
        }
        val nameChanged = next.name != lastOpenedName
        if (nameChanged) {
            content = next
            layout = ScrollLayout.measure(next)
            lastOpenedName = next.name
            holdSeconds = ScrollTiming.readSeconds(next)
            openElapsedSeconds = 0f
            openedByTouch = false
            closingForReturn = false
            if (phase == ScrollPhase.ROLLED || phase == ScrollPhase.CLOSING) {
                if (phase == ScrollPhase.ROLLED) place(head, being)
                phase = ScrollPhase.OPENING
            }
        } else if (next != content) {
            content = next
            layout = ScrollLayout.measure(next)
            holdSeconds = ScrollTiming.readSeconds(next)
        }
    }

    private fun place(head: HeadView?, being: FloatArray?) {
        openPose = ScrollPose.inFrontOf(head, being, layout.heightM)
        goal = null
        sinceMove = MOVE_EVERY_SECONDS
    }

    /** A touch anywhere on the open scroll closes it at once. */
    fun onTouchOpenScroll() {
        if (phase == ScrollPhase.OPEN || phase == ScrollPhase.OPENING) {
            closingForReturn = false
            phase = ScrollPhase.CLOSING
        }
    }

    /** A touch on the rolled scroll opens it before the person; a second touch closes it. */
    fun onTouchRolledScroll(head: HeadView?, being: FloatArray? = null) {
        if (!entered || content.isEmpty || phase == ScrollPhase.HIDDEN || closingForReturn) return
        when (phase) {
            ScrollPhase.ROLLED, ScrollPhase.CLOSING -> {
                if (phase == ScrollPhase.ROLLED) place(head, being)
                holdSeconds = ScrollTiming.readSeconds(content)
                openElapsedSeconds = 0f
                openedByTouch = true
                closingForReturn = false
                phase = ScrollPhase.OPENING
            }
            ScrollPhase.OPEN, ScrollPhase.OPENING -> {
                closingForReturn = false
                phase = ScrollPhase.CLOSING
            }
            ScrollPhase.HIDDEN -> Unit
        }
    }

    /**
     * While the scroll is open the being may come behind it. It then glides to a free place, at most once in
     * [MOVE_EVERY_SECONDS]; where there is none, one that opened by itself rolls up early and waits at the bar.
     */
    fun follow(head: HeadView?, being: FloatArray?, dtSec: Float) {
        val dt = dtSec.coerceIn(0f, 0.1f)
        sinceMove += dt
        if (phase != ScrollPhase.OPEN && phase != ScrollPhase.OPENING) { goal = null; return }
        goal?.let { to ->
            val k = 1f - exp(-dt / GLIDE_SECONDS)
            openPose = openPose.toward(to, k)
            if (hypot(to.x - openPose.x, to.z - openPose.z) < 0.01f) { openPose = to; goal = null }
        }
        if (sinceMove < MOVE_EVERY_SECONDS || !(goal ?: openPose).liesOver(head, being, layout.heightM)) return
        val free = ScrollPose.free(head, being, layout.heightM)
        if (free != null) {
            goal = free
            sinceMove = 0f
        } else if (!openedByTouch && phase == ScrollPhase.OPEN && openElapsedSeconds >= READ_AT_LEAST_SECONDS) {
            closingForReturn = false
            phase = ScrollPhase.CLOSING
        }
    }

    /** Advances animations and the automatic reading timer by [dtSec]. */
    fun step(dtSec: Float) {
        val dt = dtSec.coerceIn(0f, 0.1f)
        when (phase) {
            ScrollPhase.OPENING -> {
                progress = (progress + dt / ScrollTiming.OPEN_SECONDS).coerceAtMost(1f)
                if (progress >= 1f) {
                    progress = 1f
                    openElapsedSeconds = 0f
                    phase = ScrollPhase.OPEN
                }
            }
            ScrollPhase.OPEN -> {
                openElapsedSeconds += dt
                if (openElapsedSeconds >= holdSeconds) {
                    closingForReturn = false
                    phase = ScrollPhase.CLOSING
                }
            }
            ScrollPhase.CLOSING -> {
                val closeDur = if (closingForReturn) ScrollTiming.RETURN_CLOSE_SECONDS else ScrollTiming.CLOSE_SECONDS
                progress = (progress - dt / closeDur).coerceAtLeast(0f)
                if (progress <= 0f) {
                    progress = 0f
                    if (closingForReturn) {
                        closingForReturn = false
                        content = ScrollContent.EMPTY
                        layout = ScrollLayout.measure(ScrollContent.EMPTY)
                        phase = ScrollPhase.HIDDEN
                    } else {
                        phase = ScrollPhase.ROLLED
                    }
                }
            }
            ScrollPhase.ROLLED, ScrollPhase.HIDDEN -> Unit
        }
    }

    /** Interpolates smoothly between the rolled scroll on the left end of the control bar and [openPose]. */
    fun transform(barPose: BarPose?, baseScale: Float): ScrollTransform {
        if (progress <= 0.01f || phase == ScrollPhase.HIDDEN || phase == ScrollPhase.ROLLED) {
            return ScrollTransform.HIDDEN
        }
        val t = progress * progress * (3f - 2f * progress)
        val bar = barPose ?: BarFollow().step(null, 0f)
        val anchor = bar.leftOf(ROLLED_ANCHOR_LEFT_M)
        val x = anchor[0] + (openPose.x - anchor[0]) * t
        val y = anchor[1] + (openPose.y - anchor[1]) * t
        val z = anchor[2] + (openPose.z - anchor[2]) * t
        val yaw = ScrollPose.lerpAngleDeg(bar.yawDeg, openPose.yawDeg, t)
        val pitch = bar.pitchDeg + (openPose.pitchDeg - bar.pitchDeg) * t
        val sx = baseScale * (0.10f + (openPose.scale - 0.10f) * t)
        val sy = baseScale * (0.22f + (openPose.scale - 0.22f) * t)
        return ScrollTransform(
            visible = true,
            x = x,
            y = y,
            z = z,
            pitchDeg = pitch,
            yawDeg = yaw,
            scaleX = sx,
            scaleY = sy,
            scaleZ = baseScale,
        )
    }

    companion object {
        /** Distance from the control bar's centre to the rolled scroll button on its left end (metres). */
        const val ROLLED_ANCHOR_LEFT_M = 0.165f
        const val MOVE_EVERY_SECONDS = 4f
        /** Time constant of the glide: slow enough to keep reading. */
        private const val GLIDE_SECONDS = 0.8f
        private const val READ_AT_LEAST_SECONDS = 1.5f
    }
}

/** Holds the scroll entity and connects it to the control bar's rolled scroll button. */
internal class Inscription(
    val entity: Entity,
    val buttonState: ScrollButtonState,
    private val onRolledClick: () -> Unit,
) {
    fun onRolledScrollClick() = onRolledClick()

    companion object {
        const val WIDTH_DP = ScrollLayout.PANEL_WIDTH_DP
        const val WIDTH_M = ScrollLayout.PANEL_WIDTH_M
    }
}

/**
 * Mounts and drives the world's story scroll: unrolls before the person when the world stands in colour,
 * stays while read, rolls softly to the left end of the control bar, and opens again at a touch.
 */
@Composable
internal fun rememberInscription(
    entered: Boolean,
    name: String?,
    story: String?,
    mood: String?,
    head: () -> HeadView?,
    barPose: () -> BarPose?,
    inPanel: @Composable () -> Unit,
    being: () -> FloatArray? = { null },
): Inscription {
    val controller = remember { ScrollController() }
    var version by remember { mutableIntStateOf(0) }
    var wasEntered by remember { mutableStateOf(false) }

    if (entered != wasEntered) {
        wasEntered = entered
        if (entered) controller.onEnterWorld() else controller.onExitWorld()
        version++
    }

    val incoming = remember(name, story, mood) { ScrollContent.of(name, story, mood) }
    LaunchedEffect(entered, incoming) {
        if (entered && !incoming.isEmpty) {
            controller.onContent(incoming, head(), being())
            Log.i("InkweaverWorld", "scroll ${controller.phase} yaw=${controller.openPose.yawDeg} h=${controller.layout.heightM} being=${being()?.joinToString { "%.1f".format(Locale.US, it) }}")
            version++
        }
    }

    // Reading [version] ensures Compose re-reads controller state on transitions.
    @Suppress("UNUSED_VARIABLE")
    val snap = version
    val shownContent = controller.content
    val metrics = controller.layout
    val meters = LocalPhysicalLengthConverter.current.dpToLength(
        metrics.widthDp.dp,
        LengthUnit.Meters,
    ).coerceAtLeast(0.05f)
    val baseScale = metrics.widthM / meters

    val onOpenScrollTouch: () -> Unit = {
        controller.onTouchOpenScroll()
        version++
    }
    val onRolledScrollTouch: () -> Unit = {
        controller.onTouchRolledScroll(head(), being())
        version++
    }

    // A panel keeps the size it was first made with: another size of text needs another panel.
    // The line count is an estimate: the panel has room to spare and the paper is as high as its text turns out.
    val panelHeightDp = metrics.heightDp + ScrollLayout.SPARE_DP
    val panel = key(panelHeightDp) {
        attachmentPanelComponent(size = panelSize(metrics.widthDp.dp, panelHeightDp.dp)) {
            inPanel()
            ScrollCard(content = shownContent, onDismiss = onOpenScrollTouch)
        }
    }
    val entity = remember {
        Entity().apply {
            setName("Inscription")
            runCatching { components[SortAsUIElementComponent::class.java] = SortAsUIElementComponent(0f) }
                .onFailure { Log.w("InkweaverWorld", "inscription sort skipped", it) }
        }.also { applyTransformSafely(it, ScrollTransform.HIDDEN) }
    }
    SideEffect {
        runCatching { entity.components[AttachmentPanelComponent::class.java] = panel }
            .onFailure { Log.w("InkweaverWorld", "inscription panel skipped", it) }
    }

    val activeLoop = controller.isLoopActive
    LaunchedEffect(activeLoop) {
        if (!activeLoop) {
            applyTransformSafely(entity, ScrollTransform.HIDDEN)
            return@LaunchedEffect
        }
        var lastNanos = 0L
        var lastButton = controller.buttonState
        var toldGlide: Float? = null
        try {
            while (isActive && controller.isLoopActive) {
                val now = withFrameNanos { it }
                val dt = if (lastNanos == 0L) 0f else (now - lastNanos) / 1_000_000_000f
                lastNanos = now
                val seen = being()
                controller.follow(head(), seen, dt)
                if (controller.glidingTo?.yawDeg != toldGlide) {
                    toldGlide = controller.glidingTo?.yawDeg
                    Log.i("InkweaverWorld", "scroll glides to yaw=$toldGlide being=${seen?.joinToString { "%.1f".format(Locale.US, it) }}")
                }
                controller.step(dt)
                applyTransformSafely(entity, controller.transform(barPose(), baseScale))
                val nextButton = controller.buttonState
                if (nextButton != lastButton || !controller.isLoopActive) {
                    lastButton = nextButton
                    version++
                }
            }
        } finally {
            if (!controller.isLoopActive) applyTransformSafely(entity, ScrollTransform.HIDDEN)
        }
    }

    return Inscription(
        entity = entity,
        buttonState = controller.buttonState,
        onRolledClick = onRolledScrollTouch,
    )
}

/** The scroll is an ornament: if the engine refuses it, the world goes on. */
private fun applyTransformSafely(entity: Entity, pose: ScrollTransform) {
    runCatching {
        entity.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(pose.x, pose.y, pose.z))
            setEulerAngles(EulerAngles(pose.pitchDeg, pose.yawDeg, 0f))
            setScaleVector(Vector3(pose.scaleX, pose.scaleY, pose.scaleZ))
        }
    }.onFailure { Log.w("InkweaverWorld", "inscription skipped", it) }
}

@Composable
private fun ScrollCard(content: ScrollContent, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(PaperSheetStyle.PaperWarmFallback)
            .clickable(onClick = onDismiss),
    ) {
        ScrollRollerEdge(isLeft = true)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(PaperSheetStyle.PaperWarmFallback)
                .border(1.5.dp, PaperSheetStyle.PaperEdgeBorder)
                .padding(horizontal = ScrollLayout.HORIZONTAL_PAD_DP.dp, vertical = ScrollLayout.VERTICAL_PAD_DP.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                var sealPlaced = false
                if (content.hasName) {
                    sealPlaced = true
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            // The system does not break after a hyphen by itself; it would tear the next part instead.
                            text = content.name.replace("-", "-\u200B"),
                            color = PaperSheetStyle.InkPrimary,
                            fontSize = ScrollLayout.NAME_FONT_SP.sp,
                            lineHeight = ScrollLayout.NAME_LINE_HEIGHT_DP.sp,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f).padding(end = ScrollLayout.SEAL_GAP_DP.dp),
                        )
                        Seal()
                    }
                    if (content.hasStory || content.hasMood) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(PaperSheetStyle.MarginHairline),
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }
                if (content.hasStory) {
                    if (!sealPlaced) {
                        sealPlaced = true
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = content.story,
                                color = PaperSheetStyle.InkPrimary,
                                fontSize = ScrollLayout.STORY_FONT_SP.sp,
                                lineHeight = ScrollLayout.STORY_LINE_HEIGHT_DP.sp,
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Normal,
                                modifier = Modifier.weight(1f).padding(end = ScrollLayout.SEAL_GAP_DP.dp),
                            )
                            Seal()
                        }
                    } else {
                        Text(
                            text = content.story,
                            color = PaperSheetStyle.InkPrimary,
                            fontSize = ScrollLayout.STORY_FONT_SP.sp,
                            lineHeight = ScrollLayout.STORY_LINE_HEIGHT_DP.sp,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Normal,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (content.hasMood) {
                    if (content.hasStory) Spacer(Modifier.height(ScrollLayout.MOOD_GAP_DP.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).padding(end = if (!sealPlaced) ScrollLayout.SEAL_GAP_DP.dp else 0.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Canvas(Modifier.padding(top = 12.dp, end = 10.dp).size(8.dp)) {
                                drawCircle(PaperSheetStyle.SealVermilion)
                            }
                            Text(
                                text = content.mood,
                                color = PaperSheetStyle.InkMuted,
                                fontSize = ScrollLayout.MOOD_FONT_SP.sp,
                                lineHeight = ScrollLayout.MOOD_LINE_HEIGHT_DP.sp,
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                            )
                        }
                        if (!sealPlaced) Seal()
                    }
                }
            }
        }
        ScrollRollerEdge(isLeft = false)
    } }
}

/** Wooden handscroll end roller framing the left and right edges of the Xuan paper. */
@Composable
private fun ScrollRollerEdge(isLeft: Boolean) = Canvas(
    modifier = Modifier
        .width(ScrollLayout.ROLLER_WIDTH_DP.dp)
        .fillMaxHeight(),
) {
    drawRect(PaperSheetStyle.WoodDark)
    val highlightX = if (isLeft) size.width - 3.dp.toPx() else 0f
    drawRect(PaperSheetStyle.WoodEdge, Offset(highlightX, 0f), Size(3.dp.toPx(), size.height))
    val capH = 12.dp.toPx()
    drawRect(PaperSheetStyle.InkPrimary.copy(alpha = 0.35f), Offset.Zero, Size(size.width, capH))
    drawRect(PaperSheetStyle.InkPrimary.copy(alpha = 0.35f), Offset(0f, size.height - capH), Size(size.width, capH))
}

@Composable
private fun Seal() = Canvas(Modifier.size(ScrollLayout.SEAL_SIZE_DP.dp)) { drawRedSeal(Offset.Zero, size.width) }
