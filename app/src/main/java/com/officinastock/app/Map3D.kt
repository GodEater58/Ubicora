package com.officinastock.app

import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Pure perspective camera for the read-only 3D map: metres in (z up), pixels and a depth out. */
object Map3DProjection {
    const val WALL_HEIGHT_M = 2.4f
    const val PITCH_MIN = 25f
    const val PITCH_MAX = 80f
    const val ZOOM_MIN = .6f
    const val ZOOM_MAX = 3f

    /** [depth] grows towards the viewer: draw ascending for back-to-front. */
    data class Point(val x: Float, val y: Float, val depth: Float)

    class Camera internal constructor(
        private val centreX: Float, private val centreY: Float,
        yawDeg: Float, pitchDeg: Float,
        /** Pixels per metre at the room centre. */
        val pxPerMetre: Float,
        private val distance: Float, private val originX: Float, private val originY: Float
    ) {
        private val cosYaw = cos(Math.toRadians(yawDeg.toDouble())).toFloat()
        private val sinYaw = sin(Math.toRadians(yawDeg.toDouble())).toFloat()
        private val cosPitch = cos(Math.toRadians(pitchDeg.toDouble())).toFloat()
        private val sinPitch = sin(Math.toRadians(pitchDeg.toDouble())).toFloat()

        fun project(xM: Float, yM: Float, zM: Float): Point {
            val dx = xM - centreX; val dy = yM - centreY
            val rx = dx * cosYaw - dy * sinYaw
            val ry = dx * sinYaw + dy * cosYaw
            val up = zM * cosPitch - ry * sinPitch
            val towards = ry * cosPitch + zM * sinPitch
            // The floor on the denominator keeps a point behind the lens from flipping the picture.
            val f = distance / (distance - towards).coerceAtLeast(distance * .1f)
            return Point(originX + rx * pxPerMetre * f, originY - up * pxPerMetre * f, towards)
        }

        /** Positive when a vertical face with this outward world normal looks at the viewer. */
        fun facing(nx: Float, ny: Float): Float = (nx * sinYaw + ny * cosYaw) * cosPitch
        /** Sideways component of the normal on screen, for shading. */
        fun lateral(nx: Float, ny: Float): Float = nx * cosYaw - ny * sinYaw
    }

    /**
     * [focus] (minX, minY, maxX, maxY in metres) is what the camera frames; by default the whole room.
     * 4.29.1: with a route, the route and its shelf fill the view instead of the whole warehouse.
     */
    fun camera(roomW: Float, roomH: Float, yawDeg: Float, pitchDeg: Float, zoom: Float, canvasW: Float, canvasH: Float,
               focus: FloatArray? = null): Camera {
        val w = roomW.coerceAtLeast(.5f); val h = roomH.coerceAtLeast(.5f)
        val f = focus?.takeIf { it.size == 4 && it.all(Float::isFinite) && it[2] >= it[0] && it[3] >= it[1] }
        val radius = if (f == null) hypot(w, h) / 2f else (hypot(f[2] - f[0], f[3] - f[1]) / 2f).coerceAtLeast(2.5f)
        val cx = if (f == null) w / 2f else (f[0] + f[2]) / 2f
        val cy = if (f == null) h / 2f else (f[1] + f[3]) / 2f
        // The tilted room is about half as tall as it is wide on screen: let the height count less, so it fills the view.
        val fit = minOf(canvasW.coerceAtLeast(1f) / (2f * radius), canvasH.coerceAtLeast(1f) / (1.3f * radius))
        val px = fit * 1.05f * zoom.coerceIn(ZOOM_MIN, ZOOM_MAX)
        // The lens stays as far as for the whole room: a close lens (small focus) would balloon the shelves in front of the route.
        return Camera(cx, cy, yawDeg, pitchDeg.coerceIn(1f, 90f), px, 3f * hypot(w, h) / 2f + WALL_HEIGHT_M, canvasW / 2f, canvasH / 2f)
    }

    fun project(xM: Float, yM: Float, zM: Float, roomW: Float, roomH: Float, yawDeg: Float, pitchDeg: Float,
                zoom: Float, canvasW: Float, canvasH: Float): Point =
        camera(roomW, roomH, yawDeg, pitchDeg, zoom, canvasW, canvasH).project(xM, yM, zM)

    /** Doors, gates and corridors are flat on the floor (0), columns reach the ceiling, shelves grow with their levels. */
    /** True when ([x],[y]) falls on the screen outline of a box nearer than box [self] (higher depth = nearer). */
    fun hiddenBehind(x: Float, y: Float, self: Int, solids: List<Pair<androidx.compose.ui.geometry.Rect, Float>>): Boolean {
        val own = solids.getOrNull(self)?.second ?: return false
        return solids.withIndex().any { (i, s) -> i != self && s.second > own && s.first.deflate(4f).contains(androidx.compose.ui.geometry.Offset(x, y)) }
    }

    fun boxHeightM(kind: String, levels: Int): Float = when (kind) {
        "Colonna" -> WALL_HEIGHT_M
        "Corridoio", "Porta", "Cancello" -> 0f
        else -> (levels.coerceAtLeast(1) * .9f).coerceIn(.6f, WALL_HEIGHT_M)
    }
}

private val Floor3d = Color(0xFF16181B)
private val Lime3d = Color(0xFFC8FF3E)
private val Cyan3d = Color(0xFF3DF5FF)
private val WallTint = Color(0xFFDCE8F1)
private val Neutral3d = Color(0xFF4A525C)
private val Column3d = Color(0xFF59646E)
private val Door3d = Color(0xFF8B6B4A)
private const val BEAM_M = 4f

private class Layer3d(val depth: Float, val draw: DrawScope.() -> Unit)
private class Label3d(val text: String, val x: Float, val y: Float, val topWidth: Float, val depth: Float, val lit: Boolean, val solid: Int)

private fun Color.shade(f: Float): Color =
    Color((red * f).coerceIn(0f, 1f), (green * f).coerceIn(0f, 1f), (blue * f).coerceIn(0f, 1f), alpha)

private fun corners3d(p: Placement): List<PointMetres> {
    val t = Math.toRadians(p.rotation.toDouble()); val c = cos(t).toFloat(); val s = sin(t).toFloat()
    val hw = p.width / 2f; val hd = p.depth / 2f
    return listOf(-hw to -hd, hw to -hd, hw to hd, -hw to hd).map { (lx, ly) -> PointMetres(p.x + lx * c - ly * s, p.y + lx * s + ly * c) }
}
// Outward normals of the edges c0-c1, c1-c2, c2-c3, c3-c0 in the placement's own axes.
private val LOCAL_NORMALS = listOf(0f to -1f, 1f to 0f, 0f to 1f, -1f to 0f)

private fun quad(a: Map3DProjection.Point, b: Map3DProjection.Point, c: Map3DProjection.Point, d: Map3DProjection.Point): Path =
    Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close() }

/** Read-only 3D view: drag turns and tilts, pinch zooms. It never edits and has no tap targets. */
@Composable
fun Map3DView(
    placements: List<Placement>,
    walls: List<Wall>,
    roomWidth: Float,
    roomHeight: Float,
    litIds: Set<Long>,
    walk: List<PointMetres>?,
    motion: Boolean,
    modifier: Modifier = Modifier
) {
    var yaw by remember { mutableFloatStateOf(if (motion) -40f else 25f) }
    var pitch by remember { mutableFloatStateOf(50f) }
    var touched by remember { mutableStateOf(false) }
    // Opening sweep, then a slow orbit that stops at the first touch (never with animations off).
    LaunchedEffect(motion) {
        if (!motion) return@LaunchedEffect
        // The infinite-animation variant lets UI tests (and the screenshot run) stop the orbit instead of waiting forever.
        val start = withInfiniteAnimationFrameNanos { it }
        // One slow turn after the opening sweep, then still: an orbit forever would redraw the scene 60 times a second.
        var t = 0f
        while (!touched && t < 1.6f + 90f) withInfiniteAnimationFrameNanos { now ->
            if (touched) return@withInfiniteAnimationFrameNanos   // a touch during this frame wins over the orbit
            t = (now - start) / 1_000_000_000f
            yaw = if (t < 1.6f) -40f + 65f * (1f - (1f - t / 1.6f).let { it * it * it }) else 25f + (t - 1.6f) * 4f
        }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    val density = LocalDensity.current
    val labelPx = with(density) { 12.sp.toPx() }
    val labelPaint = remember(labelPx) {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            textSize = labelPx; color = android.graphics.Color.WHITE
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textAlign = AndroidPaint.Align.CENTER
            setShadowLayer(4f, 0f, 1f, android.graphics.Color.argb(220, 7, 18, 31))
        }
    }
    // Static when the system animations are off; the State is read only while drawing.
    val pulse: State<Float>? = if ((litIds.isNotEmpty() || walk != null) && motion) rememberInfiniteTransition(label = "beam3d").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "beam3dPulse") else null

    // What the camera frames: computed once per route, not on every frame of the orbit.
    val focus = remember(placements, litIds, walk) {
        val pts = (walk ?: emptyList()) + placements.filter { it.id in litIds && walk != null }.map { PointMetres(it.x, it.y) }
        if (pts.size >= 2) floatArrayOf(pts.minOf { it.x } - 1f, pts.minOf { it.y } - 1f, pts.maxOf { it.x } + 1f, pts.maxOf { it.y } + 1f) else null
    }
    Canvas(modifier.fillMaxSize().pointerInput(Unit) {
        detectTransformGestures { _, pan, zoomChange, _ ->
            touched = true
            yaw = (yaw + pan.x * .4f) % 360f
            pitch = (pitch + pan.y * .2f).coerceIn(Map3DProjection.PITCH_MIN, Map3DProjection.PITCH_MAX)
            zoom = (zoom * zoomChange).coerceIn(Map3DProjection.ZOOM_MIN, Map3DProjection.ZOOM_MAX)
        }
    }) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF0B0C0E), Color(0xFF131518))))
        val w = size.width; val h = size.height
        if (w < 2f || h < 2f) return@Canvas
        val rw = roomWidth.coerceAtLeast(.5f); val rh = roomHeight.coerceAtLeast(.5f)
        val cam = Map3DProjection.camera(rw, rh, yaw, pitch, zoom, w, h, focus)
        val dimming = litIds.isNotEmpty()

        // Floor, faint grid and outline.
        val centre = cam.project(rw / 2f, rh / 2f, 0f)
        drawPath(quad(cam.project(0f, 0f, 0f), cam.project(rw, 0f, 0f), cam.project(rw, rh, 0f), cam.project(0f, rh, 0f)),
            Brush.radialGradient(listOf(Color(0xFF20242A), Floor3d, Color(0xFF101215)), center = Offset(centre.x, centre.y),
                radius = (maxOf(rw, rh) * cam.pxPerMetre * .75f).coerceAtLeast(1f)))
        val step = maxOf(1f, kotlin.math.ceil(maxOf(rw, rh) / 40f))
        for (i in 0..(rw / step).toInt()) {
            val a = cam.project(i * step, 0f, 0f); val b = cam.project(i * step, rh, 0f)
            drawLine(Color.White.copy(alpha = .05f), Offset(a.x, a.y), Offset(b.x, b.y), strokeWidth = 1f)
        }
        for (i in 0..(rh / step).toInt()) {
            val a = cam.project(0f, i * step, 0f); val b = cam.project(rw, i * step, 0f)
            drawLine(Color.White.copy(alpha = .05f), Offset(a.x, a.y), Offset(b.x, b.y), strokeWidth = 1f)
        }
        drawPath(quad(cam.project(0f, 0f, 0f), cam.project(rw, 0f, 0f), cam.project(rw, rh, 0f), cam.project(0f, rh, 0f)),
            Color.White.copy(alpha = .23f), style = Stroke(width = 1.3f))

        // Flat things (corridors, doors, gates) sit on the floor, under everything else.
        for (p in placements) {
            if (Map3DProjection.boxHeightM(p.kind, p.levels) > 0f) continue
            val c = corners3d(p).map { cam.project(it.x, it.y, .01f) }
            val colour = if (p.kind == "Corridoio") Color(0xFF2DDEB3).copy(alpha = .14f) else Door3d
            drawPath(quad(c[0], c[1], c[2], c[3]), colour)
        }

        // Soft contact shadows, and a pool of lime light under what was found.
        for (p in placements) {
            if (Map3DProjection.boxHeightM(p.kind, p.levels) <= 0f) continue
            val c = corners3d(p).map { cam.project(it.x + .18f, it.y + .18f, 0f) }
            drawPath(quad(c[0], c[1], c[2], c[3]), Color.Black.copy(alpha = .38f))
            if (p.id in litIds) {
                val f = cam.project(p.x, p.y, 0f)
                val r = (maxOf(p.width, p.depth) * 1.6f + 1.2f) * cam.pxPerMetre
                if (r > 1f) drawCircle(Brush.radialGradient(listOf(Lime3d.copy(alpha = .38f), Lime3d.copy(alpha = 0f)), center = Offset(f.x, f.y), radius = r),
                    radius = r, center = Offset(f.x, f.y))
            }
        }
        // The walk glows on the floor.
        var entranceBox: Rect? = null
        if (walk != null && walk.size >= 2) {
            val path = Path()
            walk.forEachIndexed { i, pt ->
                val s = cam.project(pt.x, pt.y, .02f)
                if (i == 0) path.moveTo(s.x, s.y) else path.lineTo(s.x, s.y)
            }
            // Glow, then a bright core whose dashes flow towards the shelf (still when animations are off).
            val phase = (pulse?.value ?: 0f) * 48f
            drawPath(path, Cyan3d.copy(alpha = .10f), style = Stroke(width = 26f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, Cyan3d.copy(alpha = .28f), style = Stroke(width = 11f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, Cyan3d, style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), -phase)))
            // Start: a dot where you are; end: a ring pulsing on the floor in front of the shelf.
            val first = cam.project(walk.first().x, walk.first().y, .02f); val last = cam.project(walk.last().x, walk.last().y, .02f)
            drawCircle(Cyan3d.copy(alpha = .25f), 18f, Offset(first.x, first.y)); drawCircle(Color.White, 8f, Offset(first.x, first.y))
            drawCircle(Cyan3d, 5f, Offset(first.x, first.y))
            val ringT = (pulse?.value ?: .4f)
            drawCircle(Lime3d.copy(alpha = .9f * (1f - ringT)), 10f + 26f * ringT, Offset(last.x, last.y), style = Stroke(width = 3f))
            drawCircle(Lime3d, 7f, Offset(last.x, last.y))
            labelPaint.color = android.graphics.Color.WHITE; labelPaint.alpha = 230
            drawIntoCanvas { cv -> cv.nativeCanvas.drawText("Ingresso", first.x, first.y + labelPx * 2f, labelPaint) }
            val w = labelPaint.measureText("Ingresso")
            entranceBox = Rect(first.x - w / 2f, first.y + labelPx, first.x + w / 2f, first.y + labelPx * 2.3f)
        }

        val layers = ArrayList<Layer3d>()
        val labels = ArrayList<Label3d>()
        val solids = ArrayList<Pair<Rect, Float>>()   // screen outline and nearest depth of each box, to hide names behind it
        val beams = ArrayList<Triple<Map3DProjection.Point, Map3DProjection.Point, Float>>()

        for (wall in walls) {
            val a = cam.project(wall.x1, wall.y1, 0f); val b = cam.project(wall.x2, wall.y2, 0f)
            val c = cam.project(wall.x2, wall.y2, Map3DProjection.WALL_HEIGHT_M); val d = cam.project(wall.x1, wall.y1, Map3DProjection.WALL_HEIGHT_M)
            val mid = cam.project((wall.x1 + wall.x2) / 2f, (wall.y1 + wall.y2) / 2f, Map3DProjection.WALL_HEIGHT_M / 2f)
            layers.add(Layer3d(mid.depth) {
                drawPath(quad(a, b, c, d), WallTint.copy(alpha = .10f))
                drawLine(WallTint.copy(alpha = .85f), Offset(d.x, d.y), Offset(c.x, c.y), strokeWidth = 2f, cap = StrokeCap.Round)
                drawLine(WallTint.copy(alpha = .35f), Offset(a.x, a.y), Offset(b.x, b.y), strokeWidth = 1f)
            })
        }

        for (p in placements) {
            val height = Map3DProjection.boxHeightM(p.kind, p.levels)
            if (height <= 0f) continue
            val lit = p.id in litIds
            val tone = if (dimming && !lit) .55f else 1f
            val base = when { lit -> Lime3d; p.kind == "Colonna" -> Column3d; else -> Neutral3d }
            val corners = corners3d(p)
            val top = corners.map { cam.project(it.x, it.y, height) }
            val bottom = corners.map { cam.project(it.x, it.y, 0f) }
            val centreTop = cam.project(p.x, p.y, height)
            val t = Math.toRadians(p.rotation.toDouble()); val rc = cos(t).toFloat(); val rs = sin(t).toFloat()
            // Ordered by the nearest bottom corner, not the centre: a long shelf no longer jumps over a small box in front of it.
            layers.add(Layer3d(bottom.maxOf { it.depth }) {
                for (i in 0..3) {
                    val j = (i + 1) % 4
                    val (lx, ly) = LOCAL_NORMALS[i]
                    val nx = lx * rc - ly * rs; val ny = lx * rs + ly * rc
                    if (cam.facing(nx, ny) <= 0f) continue
                    val side = (if (lit) .62f else .55f) + .2f * cam.lateral(nx, ny)
                    drawPath(quad(bottom[i], bottom[j], top[j], top[i]), base.shade(side.coerceIn(.3f, .9f) * tone))
                }
                val topPath = quad(top[0], top[1], top[2], top[3])
                drawPath(topPath, base.shade(if (lit) 1f else 1.35f).shade(tone))
                // Lit edges: a bright rim on the top and on the vertical corners facing us read as a solid object.
                drawPath(topPath, (if (lit) Color.White else Color.White.copy(alpha = .38f * tone)), style = Stroke(width = if (lit) 2f else 1.2f))
                for (i in 0..3) if (cam.facing(LOCAL_NORMALS[i].first * rc - LOCAL_NORMALS[i].second * rs, LOCAL_NORMALS[i].first * rs + LOCAL_NORMALS[i].second * rc) > 0f ||
                    cam.facing(LOCAL_NORMALS[(i + 3) % 4].first * rc - LOCAL_NORMALS[(i + 3) % 4].second * rs, LOCAL_NORMALS[(i + 3) % 4].first * rs + LOCAL_NORMALS[(i + 3) % 4].second * rc) > 0f)
                    drawLine(Color.White.copy(alpha = (if (lit) .5f else .16f) * tone), Offset(bottom[i].x, bottom[i].y), Offset(top[i].x, top[i].y), strokeWidth = 1f)
            })
            val all = top + bottom
            solids.add(Rect(all.minOf { it.x }, all.minOf { it.y }, all.maxOf { it.x }, all.maxOf { it.y }) to bottom.maxOf { it.depth })
            if (p.holdsStock || lit) {
                val text = p.label.ifBlank { p.kind }
                labels.add(Label3d(text, centreTop.x, centreTop.y, top.maxOf { it.x } - top.minOf { it.x }, centreTop.depth, lit, solids.lastIndex))
            }
            if (lit) beams.add(Triple(centreTop, cam.project(p.x, p.y, height + BEAM_M), maxOf(minOf(p.width, p.depth) * cam.pxPerMetre * .8f, 14f)))
        }

        // Back to front: the lower depth is the farther one.
        for (l in layers.sortedBy { it.depth }) l.draw(this)

        // Soft vertical beam over the found shelf: halo, beam, core; pulses unless animations are off.
        val alpha = pulse?.value?.let { .55f + .4f * (.5f - .5f * cos(it * 2f * Math.PI.toFloat())) } ?: .75f
        for ((foot, tip, beamW) in beams) {
            val beamH = foot.y - tip.y
            if (beamW <= 0f || beamH <= 1f) continue
            for ((wf, af) in listOf(2.6f to .12f, 1.4f to .26f, .7f to .5f, .18f to 1f)) {
                val bw = beamW * wf
                drawRect(Brush.verticalGradient(listOf(Lime3d.copy(alpha = 0f), Lime3d.copy(alpha = alpha * af * .35f), Lime3d.copy(alpha = alpha * af)),
                    startY = tip.y, endY = foot.y), topLeft = Offset(foot.x - bw / 2f, tip.y), size = androidx.compose.ui.geometry.Size(bw, beamH))
            }
        }

        // Names above the boxes: only where they fit, nearest first, never over another name.
        val placed = ArrayList<Rect>(listOfNotNull(entranceBox))
        val lineH = labelPx * 1.3f
        for (l in labels.sortedWith(compareBy<Label3d> { !it.lit }.thenByDescending { it.depth })) {
            labelPaint.color = if (l.lit) android.graphics.Color.rgb(200, 255, 62) else android.graphics.Color.WHITE
            val textW = labelPaint.measureText(l.text)
            if (!l.lit && l.topWidth * 2.2f < textW) continue
            labelPaint.alpha = if (l.lit) 255 else 210
            val box = Rect(l.x - textW / 2f, l.y - lineH - 6f, l.x + textW / 2f, l.y - 6f)
            if (placed.any { it.overlaps(box) }) continue
            // 4.29.2: a name whose shelf sits behind a nearer box would float over that box: skip it (the found one always shows).
            if (!l.lit && Map3DProjection.hiddenBehind(l.x, l.y, l.solid, solids)) continue
            placed.add(box)
            drawIntoCanvas { cv -> cv.nativeCanvas.drawText(l.text, l.x, box.bottom - labelPx * .3f, labelPaint) }
        }
    }
}
