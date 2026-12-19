package com.echoguard.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.echoguard.app.ui.theme.EchoTheme
import kotlin.math.round

/** Two square steps form each corner, including on narrow controls. */
internal object PixelFrame : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val s = minOf(with(density) { 3.dp.roundToPx().toFloat() }, w/5, h/5)
        return Outline.Generic(Path().apply {
            moveTo(2*s,0f)
            lineTo(w-2*s,0f); lineTo(w-2*s,s); lineTo(w-s,s); lineTo(w-s,2*s); lineTo(w,2*s)
            lineTo(w,h-2*s); lineTo(w-s,h-2*s); lineTo(w-s,h-s); lineTo(w-2*s,h-s); lineTo(w-2*s,h)
            lineTo(2*s,h); lineTo(2*s,h-s); lineTo(s,h-s); lineTo(s,h-2*s); lineTo(0f,h-2*s)
            lineTo(0f,2*s); lineTo(s,2*s); lineTo(s,s); lineTo(2*s,s)
            close()
        })
    }
}

// Each character is one cell. Only the lantern uses fixed lacquer and gold.
internal enum class Motif(val rows: List<String>) {
    Lantern(listOf(
        "......##......","....######....","...#yyyyyy#...","..#rrrrrrrr#..",
        ".#rrryrryrrr#.",".#roryrryrrr#.",".#roryrryrrr#.",".#roryrryrrr#.",
        ".#rrryrryrrr#.","..#rrrrrrrr#..","...#yyyyyy#...","....######....",
        "......yy......",".....rrrr.....",".....r.rr.....",".....r..r....."
    )),
    Listen(listOf(
        "......#......","......#......","...#..#......","...#..#..#...",
        "#..#..#..#...","#..#..#..#..#","#..#..#..#..#","#..#..#..#..#",
        "...#..#..#..#","...#..#..#...","......#..#...","......#......","......#......"
    )),
    Bell(listOf(
        ".....###.....",".....#.#.....","...#######...","..##.....##..",
        "..#.......#..","..#...#...#..","..#..###..#..","..#...#...#..",
        ".##.......##.","#############",".....#.#.....",".....###.....","......#......"
    )),
    Watch(listOf(
        "...#######...","...#.....#...","..#########..",".##.......##.",
        ".#....#...#..",".#....#...##.",".#....###.##.",".#........#..",
        ".#........#..",".##.......##.","..#########..","...#.....#...","...#######..."
    )),
    Gear(listOf(
        ".....###.....","..##.###.##..",".###########.",".###.....###.",
        "..#..###..#..","###.#...#.###","###.#...#.###","###.#...#.###",
        "..#..###..#..",".###.....###.",".###########.","..##.###.##..",".....###....."
    )),
    Ticket(listOf(
        ".............",".............",".###########.","##..#......##",
        "#.......#...#","#...#..###..#",".#......#..#.","#...#.......#",
        "#...........#","##..#......##",".###########.",".............","............."
    )),
    Train(listOf(
        "...#######...","..##.....##..",".###########.",".#....#....#.",
        ".#....#....#.",".###########.",".#.........#.",".#.##...##.#.",
        ".#.........#.","..#########..","...##...##...","..#########..",".##.......##."
    )),
    Person(listOf(
        ".....###.....","....#####....",".....###.....","...#######...",
        "...##...##...","...#.....#...","...#.....#...","....#####....",
        "..###...###..",".#...#.#...#.","#.....#.....#","#....#......#","#############"
    )),
    Brush(listOf(
        "..........##.",".........#..#","........#..#.",".......#..#..",
        "......#..#...",".....#..#....","....#..#.....","...####......",
        "..#####......","..####.......",".####........","###..........","............."
    )),
    Moon(listOf(
        "....####.....","...###.......","..###........",".####........",
        ".####........",".####........",".#####.......",".######....#.",
        "..##########.","..#########..","...#######...",".....###.....","............."
    )),
    Sun(listOf(
        "......#......","..#...#...#..","...#.....#...",".....###.....",
        "....#####....","...#######...","##.#######.##","...#######...",
        "....#####....",".....###.....","...#.....#...","..#...#...#..","......#......"
    )),
    Cloud(listOf(
        "..................####..........",
        "................##....##........",
        "...........####.#..##..#........",
        ".........##....##.#..#.#.###....",
        "........#..##......##..##...##..",
        "........#.#..#.............#..#.",
        ".....####..##...#########...##.#",
        "...##.........##.........##....#",
        "##############...##############.",
        "................................",
        ".....#################..........",
        "...........................####."
    )),
    Camera(listOf(
        ".............","....#####....","...##...##...","#############",
        "#....###....#","#...#...#...#","#..#.....#..#","#..#.....#..#",
        "#...#...#...#","#....###....#","#############",".............","............."
    )),
    Gallery(listOf(
        ".............","#############","#...........#","#.##........#",
        "#.##....#...#","#......###..#","#..#..#####.#","#.###########",
        "#############","#############","#############",".............","............."
    )),
    Phone(listOf(
        "..#########..","..#.......#..","..#.#####.#..","..#.......#..",
        "..#.......#..","..#.......#..","..#.......#..","..#.......#..",
        "..#.......#..","..#.......#..","..#..###..#..","..#.......#..","..#########.."
    )),
    Seal(listOf(
        "...........##....#############.",
        "......#######....##...###...##.",
        "#####.###........##...###...##.",
        "##.##.##.........#############.",
        "##.##.##.........##...###...##.",
        "##.##.#########..##...###...##.",
        "##.##.##..##.....#############.",
        "##.##.##..##.........##.##.....",
        "##.##.##..##.......###...###...",
        "#####.##..##.....###.......###.",
        "##...##...##....##..##...##..##",
        ".....##...##........##...##....",
        "....##....##........##...##....",
        "...##.....##.......##....##....",
        "..........##......##.....##...."
    ))
}

@Composable
internal fun PixelIcon(
    motif: Motif,
    modifier: Modifier,
    tint: Color = EchoTheme.colors.textPrimary,
    description: String? = null
) {
    val rows = motif.rows
    val label = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(modifier.then(label)) {
        val dx = size.width / rows.first().length
        val dy = size.height / rows.size
        rows.forEachIndexed { y, line ->
            line.forEachIndexed { x, cell ->
                if (cell != '.') {
                    val fill = when (cell) {
                        'y' -> Color(0xFFEFA135)
                        'r' -> Color(0xFFCA3926)
                        'o' -> Color(0xFFFFD68A)
                        else -> tint
                    }
                    val left = round(x*dx)
                    val top = round(y*dy)
                    drawRect(fill, Offset(left,top), Size(round((x+1)*dx)-left,round((y+1)*dy)-top))
                }
            }
        }
    }
}

/** Parent toggleable row owns the touch target and TalkBack state. */
@Composable
internal fun PixelSwitchMark(checked: Boolean) {
    val c = EchoTheme.colors
    val track = if (checked) c.accent else c.cardBgSoft
    Box(Modifier.size(48.dp, 28.dp).clip(PixelFrame).background(track)
        .border(1.dp, if (checked) c.accent else c.textMuted, PixelFrame).padding(4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.size(20.dp).background(if (checked) c.onAccent else c.textMuted, PixelFrame))
    }
}
