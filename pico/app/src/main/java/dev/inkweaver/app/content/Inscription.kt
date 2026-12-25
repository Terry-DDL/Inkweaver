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

/** The name of a completed drawing as the letters of a short vertical inscription. The name comes from outside and is only text. */
internal object InscriptionText {
    const val MOST = 12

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

/** Hangs beside the subject for a few seconds after the world stands in all its colours. */
internal class Inscription(val entity: Entity, private val scale: Float) {
    fun unroll(amount: Float) {
        entity.components[TransformComponent::class.java]?.apply {
            if (amount > 0.01f) {
                // It hangs from its upper edge.
                setPosition(Vector3(2.95f, TOP - HEIGHT_M / 2 * amount, -6.1f))
                setScaleVector(Vector3(scale, scale * amount, scale))
            } else {
                setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f))
            }
        }
    }

    companion object {
        const val WIDTH_DP = 172f
        const val HEIGHT_DP = 480f
        const val HEIGHT_M = 2.0f
        private const val TOP = 3.05f
    }
}

/** @param name the name to show now, or null. */
@Composable
internal fun rememberInscription(name: String?): Inscription {
    var letters by remember { mutableStateOf(emptyList<String>()) }
    val meters = LocalPhysicalLengthConverter.current.dpToLength(Inscription.HEIGHT_DP.dp, LengthUnit.Meters).coerceAtLeast(0.05f)
    val panel = attachmentPanelComponent(size = panelSize(Inscription.WIDTH_DP.dp, Inscription.HEIGHT_DP.dp)) { Scroll(letters) }
    val inscription = remember {
        Inscription(Entity().apply { setName("Inscription"); components[AttachmentPanelComponent::class.java] = panel }, Inscription.HEIGHT_M / meters).also { it.unroll(0f) }
    }
    LaunchedEffect(name) {
        val amount = Animatable(0f)
        try {
            letters = name?.let(InscriptionText::letters).orEmpty()
            if (letters.isEmpty()) return@LaunchedEffect
            amount.animateTo(1f, tween(900)) { unrollSafely(inscription, value) }
            delay(6_000)
            amount.animateTo(0f, tween(700)) { unrollSafely(inscription, value) }
        } finally {
            unrollSafely(inscription, 0f)
        }
    }
    return inscription
}

/** The name is an ornament: if the engine refuses it, the world goes on. */
private fun unrollSafely(inscription: Inscription, amount: Float) {
    runCatching { inscription.unroll(amount) }.onFailure { Log.w("InkweaverWorld", "inscription skipped", it) }
}

@Composable
private fun Scroll(letters: List<String>) {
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
