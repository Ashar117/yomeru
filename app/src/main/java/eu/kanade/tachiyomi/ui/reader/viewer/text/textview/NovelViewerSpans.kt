package eu.kanade.tachiyomi.ui.reader.viewer.text.textview

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.LeadingMarginSpan
import android.text.style.LineBackgroundSpan
import android.text.style.LineHeightSpan
import android.text.style.UpdateAppearance
import tachiyomi.core.common.preference.Preference

/**
 * Html.fromHtml separates paragraphs with a blank line. That line becomes as tall as the spacing,
 * instead of adding a whole line of text to it.
 */
internal class ParagraphSpacingSpan(private val spacingPx: Int) : LineHeightSpan {
    override fun chooseHeight(
        text: CharSequence,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt,
    ) {
        if (end !in 1..text.length || text[end - 1] != '\n') return
        when {
            end - start == 1 -> {
                // A chunk starts with the line break of the paragraph that ended the chunk before it
                fm.ascent = if (start == 0) 0 else -spacingPx
                fm.descent = 0
            }
            text.getOrNull(end) != '\n' -> fm.descent += spacingPx
        }
        fm.top = fm.ascent
        fm.bottom = fm.descent
    }
}

/** Android multiplies [lineHeight] with the height of the font. OpenDyslexic is half again as tall as the others. */
internal fun lineSpacing(paint: Paint, lineHeight: Float): Float =
    lineHeight * minOf(1f, 1.3f * paint.textSize / paint.fontSpacing)

/** Android multiplies the height of a picture by the line height too, which leaves a big gap above it. */
internal class PictureLineSpan(private val lineHeight: Preference<Float>) : LineHeightSpan.WithDensity {
    override fun chooseHeight(
        text: CharSequence,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt,
        paint: TextPaint,
    ) {
        if ((text as Spanned).getSpanStart(this) !in start until end) return
        fm.ascent = (fm.ascent / lineSpacing(paint, this.lineHeight.get())).toInt()
        fm.top = fm.ascent
    }

    override fun chooseHeight(
        text: CharSequence,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt,
    ) = Unit
}

internal class ParagraphIndentSpan(private val indentPx: Int) : LeadingMarginSpan {
    override fun getLeadingMargin(first: Boolean): Int = if (first) indentPx else 0

    override fun drawLeadingMargin(
        c: Canvas,
        p: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout,
    ) {
    }
}

/** The color behind a highlighted quote. Not a BackgroundColorSpan, because reading aloud removes those. */
internal class HighlightSpan(val quoteId: String) : CharacterStyle(), UpdateAppearance {
    override fun updateDrawState(tp: TextPaint) {
        tp.bgColor = 0x55FFC107
    }
}

internal class RoundedOutlineSpan(
    private val color: Int,
    private val strokeWidthPx: Float = 3f,
    private val cornerRadiusPx: Float = 10f,
) : LineBackgroundSpan {

    private val path = android.graphics.Path()
    private val radii = FloatArray(8)

    override fun drawBackground(
        c: Canvas,
        p: Paint,
        left: Int,
        right: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence,
        start: Int,
        end: Int,
        lineNumber: Int,
    ) {
        val spanned = text as? Spanned
        val spanStart = spanned?.getSpanStart(this) ?: start
        val spanEnd = spanned?.getSpanEnd(this) ?: end
        val lineStart = maxOf(start, spanStart)
        val lineEnd = minOf(end, spanEnd)
        if (lineEnd <= lineStart) return

        val isFirstLine = spanStart in start until end
        val isLastLine = spanEnd in start..end
        val topR = if (isFirstLine) cornerRadiusPx else 0f
        val botR = if (isLastLine) cornerRadiusPx else 0f
        radii[0] = topR
        radii[1] = topR // top-left
        radii[2] = topR
        radii[3] = topR // top-right
        radii[4] = botR
        radii[5] = botR // bottom-right
        radii[6] = botR
        radii[7] = botR // bottom-left

        val originalStyle = p.style
        val originalColor = p.color
        val originalStroke = p.strokeWidth

        val prefixWidth = p.measureText(text, start, lineStart)
        val contentWidth = p.measureText(text, lineStart, lineEnd)
        val drawLeft = left + prefixWidth - strokeWidthPx
        val drawRight = drawLeft + contentWidth + (strokeWidthPx * 2f)

        path.rewind()
        path.addRoundRect(
            RectF(drawLeft, top.toFloat(), drawRight, bottom.toFloat()),
            radii,
            android.graphics.Path.Direction.CW,
        )

        p.style = Paint.Style.STROKE
        p.color = color
        p.strokeWidth = strokeWidthPx
        c.drawPath(path, p)

        p.style = originalStyle
        p.color = originalColor
        p.strokeWidth = originalStroke
    }
}
