package ru.miditrainer

import android.graphics.Paint
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

internal fun barsPerRow(width: Float, slot: Float, units: Int) =
    ((width-88)/(slot*units)).toInt().coerceIn(1,4)

@Composable
fun Staff(score: Exercise, position: Int?, result: Result?, hints: Hints,
          page: ScrollState, selection: IntRange?) = key(score) {
    val context = LocalContext.current
    val font = remember { context.resources.getFont(R.font.bravura) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewport = maxWidth
        val labelSize = 17.sp
        val labelHeight = with(androidx.compose.ui.platform.LocalDensity.current) { labelSize.toDp() * 1.35f }
        val slot = if (hints == Hints.OFF) 48.dp else maxOf(54.dp,labelHeight * 2.2f)
        val units = score.barUnits
        val perLine = minOf(score.bars,barsPerRow(viewport.value,slot.value,units))
        val ticks = units*perLine
        val width = maxOf(viewport,88.dp+slot*ticks)
        val active = if (position == null || position < 0) (selection?.first ?: 1)-1 else position/units
        var lineHeight by remember { mutableIntStateOf(0) }
        LaunchedEffect(active/perLine,lineHeight,position != null,page.maxValue) {
            if (position != null && lineHeight > 0) page.scrollTo(active/perLine*lineHeight)
        }
        Column {
            for (first in 0 until score.bars step perLine) {
                val origin = first*units
                val beat = position?.takeIf { it in origin until origin+ticks }?.minus(origin)
                val scroll = rememberScrollState()
                LaunchedEffect(beat,width,viewport) {
                    if (beat == null || width <= viewport) scroll.scrollTo(0)
                    else {
                        val x = 88f+(width.value-88f)*(beat+0.5f)/ticks
                        scroll.scrollTo(((x-viewport.value/2)*scroll.maxValue/(width-viewport).value).toInt().coerceAtLeast(0))
                    }
                }
                Column(Modifier.onSizeChanged { if (first == 0) lineHeight = it.height }
                    .horizontalScroll(scroll,enabled = position == null)) {
                    score.parts.forEach { part ->
                        val rows = remember(part,hints) { if (hints == Hints.OFF) 0 else part.steps.maxOf { it.notes.size } }
                        val indices = remember(part,origin,ticks) {
                            part.starts.indices.filter { part.starts[it] in origin until origin+ticks }
                        }
                        val left = part.hand == "left"
                        val extra = remember(part) {
                            val degrees = part.steps.flatMap { it.notes }.map { writtenPitch(it).degree(left) }
                            val above = (degrees.max()-10).coerceAtLeast(0)
                            val below = (-2-degrees.min()).coerceAtLeast(0)
                            5.5.dp * above to 5.5.dp * below
                        }
                        val height = 150.dp + extra.first + extra.second
                        Canvas(Modifier.width(width).height(height + labelHeight * rows + (if (result == null) 0.dp else 22.dp))) {
                            val canvas = drawContext.canvas.nativeCanvas
                            val gap = 11.dp.toPx()
                            val bottom = 8.5f*gap + extra.first.toPx()
                            val unit = (size.width-8*gap)/ticks
                            val white = 0xffe7eef7.toInt()
                            val mint = 0xff66e7c3.toInt()
                            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.dp.toPx() }
                            fun line(x: Float,y: Float,toX: Float,toY: Float,color: Int = white) {
                                p.color = color
                                canvas.drawLine(x,y,toX,toY,p)
                            }
                            fun symbol(glyph: Char,x: Float,y: Float,color: Int = white) {
                                p.color = color
                                p.textSize = gap*4
                                p.typeface = font
                                p.textAlign = Paint.Align.LEFT
                                canvas.drawText(glyph.toString(),x,y,p)
                            }
                            if (beat != null && beat >= 0) {
                                p.color = 0x3366e7c3
                                val x = 8*gap + unit*beat
                                canvas.drawRoundRect(x,gap,x+unit,height.toPx()-gap,gap,gap,p)
                            }
                            repeat(5) { line(0f,bottom-it*gap,size.width,bottom-it*gap,0xff9caec2.toInt()) }
                            symbol(if (left) '\ue062' else '\ue050', gap,bottom-(if (left) 3 else 1)*gap)
                            for (i in listOf(1,3)) symbol('\ue084',5*gap,bottom-i*gap)
                            val altered = mutableMapOf<Int,Char>()
                            for (i in indices) {
                                val step = part.steps[i]
                                val start = part.starts[i]-origin
                                if (start%score.barUnits == 0) {
                                    altered.clear()
                                    val bar = 8*gap+start*unit
                                    line(bar,bottom,bar,bottom-4*gap)
                                    if (part === score.parts.first()) {
                                        val number = (origin+start)/units+1
                                        p.typeface = android.graphics.Typeface.DEFAULT_BOLD
                                        p.textSize = 14.sp.toPx()
                                        p.textAlign = Paint.Align.LEFT
                                        p.color = if (selection == null || number in selection) mint else 0xff9caec2.toInt()
                                        canvas.drawText(number.toString(),bar+2,gap*1.5f,p)
                                    }
                                }
                                val x = 8*gap+(start+0.5f)*unit
                                val color = if (beat != null && beat in start until start+part.length(i)) mint else white
                                if (part.units == 3 && start%part.division == 0) {
                                    p.typeface = null
                                    p.textSize = gap
                                    p.color = mint
                                    p.textAlign = Paint.Align.CENTER
                                    canvas.drawText("3",x+unit*part.scale, gap,p)
                                }
                                val eighth = part.units > 1 && part.length(i)==part.scale
                                if (step.notes.isEmpty()) {
                                    symbol(if (eighth) '\ue4e6' else when(step.beats) { 1 -> '\ue4e5'; 2 -> '\ue4e4'; else -> '\ue4e3' },
                                        x-gap/2,bottom-(if (step.beats == 4) 3 else 2)*gap,color)
                                } else {
                                    val pitches = step.notes.map(::writtenPitch)
                                    val degrees = pitches.map { it.degree(left) }
                                    val up = degrees.first()+degrees.last() < 8
                                    val top = bottom-degrees.last()*gap/2
                                    val low = bottom-degrees.first()*gap/2
                                    val stem = x+(if (up) 0.55f else -0.55f)*gap
                                    if (step.beats != 4) line(stem,if (up) low else top,stem,
                                        if (up) top-3.5f*gap else low+3.5f*gap,color)
                                    if (eighth) symbol(if (up) '\ue240' else '\ue241',stem,
                                        if (up) top-3.5f*gap else low+3.5f*gap,color)
                                    var shifted = false
                                    step.notes.forEachIndexed { j,_ ->
                                        val d = degrees[j]
                                        val y = bottom-d*gap/2
                                        shifted = j > 0 && d-degrees[j-1]<=1 && !shifted
                                        val head = x + (if (shifted) 1.1f else 0f)*gap
                                        val ledger = if (d < 0) -2 downTo d step 2 else 10..d step 2
                                        for (level in ledger) {
                                            val ly = bottom-level*gap/2
                                            line(head-gap,ly,head+gap,ly,color)
                                        }
                                        val accidental = pitches[j].accidental
                                        if (altered[d] != accidental) {
                                            val sign = when (accidental) {
                                                '♭' -> '\ue260'
                                                '♯' -> '\ue262'
                                                else -> '\ue261'
                                            }
                                            symbol(sign,x-gap*(1.75f+0.85f*(j%2)),y,color)
                                            if (accidental == null) altered.remove(d) else altered[d] = accidental
                                        }
                                        symbol(when(step.beats) { 1 -> '\ue0a4'; 2 -> '\ue0a3'; else -> '\ue0a2' },
                                            head-gap*(if (step.beats == 4) 0.85f else 0.6f),y,color)
                                    }
                                    if (rows > 0) {
                                        p.typeface = android.graphics.Typeface.DEFAULT_BOLD
                                        p.textAlign = Paint.Align.CENTER
                                        p.textSize = labelSize.toPx()
                                        p.color = color
                                        pitches.asReversed().forEachIndexed { row,pitch ->
                                            canvas.drawText(pitch.label(hints),x,height.toPx()-2.dp.toPx()+labelHeight.toPx()*(row+1)-p.descent(),p)
                                        }
                                    }
                                    if (result != null) {
                                        val ms = result.offsets[score.targets.indexOf(origin+start)]
                                        p.typeface = null
                                        p.textAlign = Paint.Align.CENTER
                                        p.textSize = 13.dp.toPx()
                                        p.color = when { ms == null -> 0xffff8899.toInt(); abs(ms)<=80 -> mint; else -> 0xffffbc61.toInt() }
                                        canvas.drawText(if (ms == null) "×" else if (ms > 0) "+$ms" else "$ms",x,size.height-5.dp.toPx(),p)
                                    }
                                }
                            }
                            line(size.width-2,bottom,size.width-2,bottom-4*gap)
                        }
                    }
                }
            }
        }
    }
}
