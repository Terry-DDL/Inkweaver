package dev.inkweaver.app.content

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import java.text.BreakIterator
import java.util.Locale
import kotlinx.coroutines.delay

/** The name of a completed drawing: horizontal scroll for English/Latin, vertical columns for Chinese/CJK. */
internal object InscriptionText {
    const val MOST = 12
    const val MOST_HORIZONTAL = 24

    fun isCjk(name: String): Boolean = name.any { c ->
        val block = Character.UnicodeBlock.of(c)
        block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
            block == Character.UnicodeBlock.HIRAGANA ||
            block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            block == Character.UnicodeBlock.BOPOMOFO
    }

    /** Plain trimmed display title for horizontal English/Latin scrolls. */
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
    private fun letterList(text: String): List<String> {
        val breaks = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
        return generateSequence(breaks.first()) { breaks.next().takeIf { it != BreakIterator.DONE } }.zipWithNext { a, b -> text.substring(a, b) }.toList()
    }
}

/** Hangs beside and above the subject for a few seconds after the world stands in all its colours. */
internal class Inscription(val entity: Entity, private val scale: Float) {
    fun unroll(amount: Float, horizontal: Boolean = false) {
        entity.components[TransformComponent::class.java]?.apply {
            if (amount > 0.01f) {
                if (horizontal) {
                    // Positioned high above swimming fish schools so nothing swims through the English banner.
                    setPosition(Vector3(2.85f, HORIZ_TOP_Y, SCROLL_Z))
                    setScaleVector(Vector3(scale * amount, scale, scale))
                } else {
                    setPosition(Vector3(2.95f, VERT_TOP_Y - HEIGHT_M / 2 * amount, SCROLL_Z))
                    setScaleVector(Vector3(scale, scale * amount, scale))
                }
            } else {
                setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f))
            }
        }
    }

    companion object {
        const val WIDTH_DP = 172f
        const val HEIGHT_DP = 480f
        const val HEIGHT_M = 2.0f
        const val HORIZ_WIDTH_DP = 460f
        const val HORIZ_HEIGHT_DP = 136f
        const val HORIZ_WIDTH_M = 2.15f
        private const val VERT_TOP_Y = 3.55f
        const val HORIZ_TOP_Y = 3.05f
        const val SCROLL_Z = -6.3f
    }
}

/**
 * @param name the name to show now, or null.
 * @param inPanel what every panel of the stage has to hold besides its own content.
 */
@Composable
internal fun rememberInscription(name: String?, inPanel: @Composable () -> Unit): Inscription {
    val isVertical = name?.let(InscriptionText::isCjk) == true
    val letters = remember(name) { name?.let(InscriptionText::letters).orEmpty() }
    val title = remember(name) { name?.let(InscriptionText::horizontalTitle).orEmpty() }
    val panelW = if (isVertical) Inscription.WIDTH_DP else Inscription.HORIZ_WIDTH_DP
    val panelH = if (isVertical) Inscription.HEIGHT_DP else Inscription.HORIZ_HEIGHT_DP
    val meters = LocalPhysicalLengthConverter.current.dpToLength(
        (if (isVertical) Inscription.HEIGHT_DP else Inscription.HORIZ_WIDTH_DP).dp,
        LengthUnit.Meters,
    ).coerceAtLeast(0.05f)
    val scale = (if (isVertical) Inscription.HEIGHT_M else Inscription.HORIZ_WIDTH_M) / meters
    val panel = attachmentPanelComponent(size = panelSize(panelW.dp, panelH.dp)) {
        inPanel()
        if (isVertical) VerticalScroll(letters) else HorizontalScroll(title)
    }
    val inscription = remember(isVertical) {
        Inscription(Entity().apply { setName("Inscription"); components[AttachmentPanelComponent::class.java] = panel }, scale).also { it.unroll(0f, !isVertical) }
    }
    LaunchedEffect(name, isVertical) {
        val amount = Animatable(0f)
        try {
            if ((isVertical && letters.isEmpty()) || (!isVertical && title.isEmpty())) return@LaunchedEffect
            amount.animateTo(1f, tween(900)) { unrollSafely(inscription, value, !isVertical) }
            delay(6_000)
            amount.animateTo(0f, tween(700)) { unrollSafely(inscription, value, !isVertical) }
        } finally {
            unrollSafely(inscription, 0f, !isVertical)
        }
    }
    return inscription
}

/** The name is an ornament: if the engine refuses it, the world goes on. */
private fun unrollSafely(inscription: Inscription, amount: Float, horizontal: Boolean) {
    runCatching { inscription.unroll(amount, horizontal) }.onFailure { Log.w("InkweaverWorld", "inscription skipped", it) }
}

@Composable
private fun HorizontalScroll(title: String) {
    Row(
        Modifier.fillMaxSize().background(PaperSheetStyle.PaperWarmFallback).border(2.dp, PaperSheetStyle.PaperEdgeBorder).padding(horizontal = 28.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = PaperSheetStyle.InkPrimary,
            fontSize = 36.sp,
            lineHeight = 40.sp,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            modifier = Modifier.weight(1f).padding(end = 18.dp),
        )
        Seal()
    }
}

@Composable
private fun VerticalScroll(letters: List<String>) {
    Column(
        // Paper from edge to edge, so that the room never shows through the panel.
        Modifier.fillMaxSize().background(PaperSheetStyle.PaperWarmFallback).border(2.dp, PaperSheetStyle.PaperEdgeBorder).padding(vertical = 22.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Split longer two-word names (e.g. "Silk Octopus") into two bold vertical columns so they stay legible in VR (IW-74 PM #5).
        val columns: List<List<String>> = if (letters.size > 6 && " " in letters) {
            val splitAt = letters.indexOf(" ")
            val first = letters.subList(0, splitAt)
            val second = letters.subList(splitAt + 1, letters.size)
            listOf(first, second).filter { it.isNotEmpty() }
        } else {
            listOf(letters)
        }
        val longest = columns.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
        val size = (300f / longest).coerceIn(30f, 54f).sp
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.Top) {
            for (col in columns) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    for (letter in col) {
                        Text(letter, color = PaperSheetStyle.InkPrimary, fontSize = size, lineHeight = size * 0.96f, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        Seal()
    }
}

/** A red seal with a cut brush stroke instead of characters. */
@Composable
private fun Seal() = Canvas(Modifier.size(38.dp)) {
    drawRect(PaperSheetStyle.SealVermilion)
    val paper: Color = PaperSheetStyle.PaperWarmFallback
    val u = size.width / 8
    drawRect(paper, Offset(u, u), Size(u * 6, u * 0.7f))
    drawRect(paper, Offset(u * 3.6f, u), Size(u * 0.8f, u * 6))
    drawRect(paper, Offset(u * 1.6f, u * 3.2f), Size(u * 0.7f, u * 3.8f))
    drawRect(paper, Offset(u * 5.7f, u * 3.2f), Size(u * 0.7f, u * 3.8f))
    drawRect(paper, Offset(u * 1.6f, u * 6.3f), Size(u * 4.8f, u * 0.7f))
}
