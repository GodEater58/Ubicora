package com.officinastock.app

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 4.20: the logic behind "where is it" on the map, without any drawing, so it can be tested on the JVM:
 * the search, the walk from the entrance, the front view of a shelf and where the names go on the plan.
 */
data class MapResults(
    /** Matching articles: the ones with a place first, then those still without one. */
    val items: List<StockItem> = emptyList(),
    /** Structures whose own name matches (for example "sc2"). */
    val structures: List<Placement> = emptyList(),
    /** Structure id → how many of [items] are in it. */
    val countByPlacement: Map<Long, Int> = emptyMap(),
) {
    /** Structures to light up on the plan. */
    val lit: Set<Long> get() = countByPlacement.keys + structures.map { it.id }
    val isEmpty: Boolean get() = items.isEmpty() && structures.isEmpty()
}

/** 4.21: one rule for every article search: each word typed is looked for in code, name, category and description. */
fun StockItem.matchesSearch(query: String): Boolean = query.isBlank() || MapSearch.matches(this, query)

object MapSearch {
    fun words(text: String) = text.lowercase(Locale.ITALY).split(' ', '\t', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }
    private fun fold(text: String) = text.lowercase(Locale.ITALY)

    /** Every word typed must appear in the name, code, category or description ("m12 90" finds "connettore M12 F 90°"). */
    fun matches(item: StockItem, query: String): Boolean {
        val wanted = words(query)
        if (wanted.isEmpty()) return false
        val hay = fold(listOf(item.name, item.sku, item.category, item.note).joinToString(" "))
        return wanted.all { it in hay }
    }

    fun matches(placement: Placement, query: String): Boolean {
        val wanted = words(query)
        if (wanted.isEmpty()) return false
        val hay = fold(placement.label + " " + placement.kind)
        return wanted.all { it in hay }
    }

    fun results(query: String, items: List<StockItem>, placements: List<Placement>): MapResults {
        if (words(query).isEmpty()) return MapResults()
        val placeById = placements.associateBy { it.id }
        // An article pointing to a structure that no longer exists counts as "without a place".
        fun placed(item: StockItem) = item.placementId?.let { placeById[it] } != null
        val found = items.filter { matches(it, query) }
            .sortedWith(compareBy<StockItem>({ !placed(it) }, { it.name.lowercase(Locale.ITALY) }))
        val counts = found.filter { placed(it) }.groupingBy { it.placementId!! }.eachCount()
        val shelves = placements.filter { it.holdsStock && matches(it, query) }.sortedBy { it.label.lowercase(Locale.ITALY) }
        return MapResults(found, shelves, counts)
    }
}

/** Walk on the plan from the entrance to a structure: a hint drawn on the plan, not turn-by-turn directions. */
data class MapWalk(val from: Placement, val path: List<PointMetres>, val to: Placement,
    /** 4.29.1: false for the right-angled hint drawn when no real way was found (it ignores walls). */
    val routed: Boolean = true) {
    /** 4.20.1: where the walk starts: the middle of the opening of [from]. */
    val start: PointMetres get() = path.first()
    /** Length of the drawn path, in metres. */
    val metres: Float get() = MapRoute.lengthMetres(path)
}

object MapRoute {
    /** Length of a path of points in metres: the sum of its segments. */
    fun lengthMetres(path: List<PointMetres>): Float = path.zipWithNext { a, b -> kotlin.math.hypot(b.x - a.x, b.y - a.y) }.sum()

    /** Average step length in metres. */
    const val STEP_METRES = .75f

    /** Steps for a distance in metres. */
    fun steps(metres: Float): Int = (metres / STEP_METRES).roundToInt()

    /** "12 m · ≈ 16 passi": one decimal under 10 m, whole metres above; null when there is no usable path. */
    fun distanceText(walk: MapWalk?): String? {
        val m = walk?.metres ?: return null
        // A hint that ignores the walls has no real length: better no number than a wrong one.
        if (!walk.routed || !m.isFinite() || walk.path.size < 2) return null
        val shown = if (m < 10f) String.format(Locale.ITALY, "%.1f", m) else m.roundToInt().toString()
        return "$shown m · ≈ ${steps(m)} passi"
    }

    /** The door or gate called "ingresso" (or entrance, entrata), else the one nearest to [target], else null. */
    fun entrance(placements: List<Placement>, target: Placement?): Placement? {
        val doors = placements.filter { PlacementKinds.isPassage(it.kind) && it.id != target?.id }
        if (doors.isEmpty()) return null
        doors.firstOrNull { d -> listOf("ingress", "entrat", "entranc").any { d.label.contains(it, ignoreCase = true) } }?.let { return it }
        if (target == null) return doors.first()
        return doors.minBy { abs(it.x - target.x) + abs(it.y - target.y) }
    }

    /**
     * 4.20.2: with the size of the room, the walk goes around the structures and the inner walls (a shortest path
     * on a 20 cm grid, then straightened). Without it, or when no way is found, the right-angled hint of before.
     */
    fun walk(placements: List<Placement>, target: Placement, walls: List<Wall> = emptyList(),
             roomWidth: Float = 0f, roomHeight: Float = 0f): MapWalk? {
        val door = entrance(placements, target) ?: return null
        val start = PlanGeometry.passageMid(door)
        val centre = PointMetres(target.x, target.y)
        val others = placements.filter { it.id != target.id }
        if (roomWidth > 0f && roomHeight > 0f) {
            // 4.29.1: the walk ends where you stand to take the article, in front of the side facing the way in,
            // not in the middle of the shelf; the centre stays as the last resort.
            for (front in accessPoints(target, start, others, walls, roomWidth, roomHeight) + centre)
                MapPath.find(start, front, others, walls, roomWidth, roomHeight)?.let { return MapWalk(door, it, target) }
        }
        return MapWalk(door, listOf(start, PickRoute.elbow(start, centre, others), centre), target, routed = false)
    }

    /** Points 35 cm in front of each side of [target], free and inside the room, nearest to [from] first. */
    fun accessPoints(target: Placement, from: PointMetres, others: List<Placement>, walls: List<Wall>,
                     roomWidth: Float, roomHeight: Float): List<PointMetres> {
        val t = Math.toRadians(target.rotation.toDouble()); val c = kotlin.math.cos(t).toFloat(); val sn = kotlin.math.sin(t).toFloat()
        val gap = .35f
        return listOf(0f to -(target.depth / 2f + gap), (target.width / 2f + gap) to 0f, 0f to (target.depth / 2f + gap), -(target.width / 2f + gap) to 0f)
            .map { (lx, ly) -> PointMetres(target.x + lx * c - ly * sn, target.y + lx * sn + ly * c) }
            .filter { p -> p.x in 0f..roomWidth && p.y in 0f..roomHeight &&
                others.none { o -> o.kind != "Corridoio" && !PlacementKinds.isPassage(o.kind) && PlanGeometry.contains(p, o, MapPath.CLEARANCE) } &&
                walls.none { w -> PlanGeometry.distanceToWall(p, w) < MapPath.CLEARANCE + .1f } }
            .sortedBy { kotlin.math.hypot(it.x - from.x, it.y - from.y) }
    }

    /** "Scaffale sc2 · Ripiano 2 · Posizione 1": where the article is, in full words. */
    fun placeText(place: Placement, item: StockItem): String {
        val name = place.label.ifBlank { place.kind }
        val head = if (name.contains(place.kind, ignoreCase = true)) name else "${place.kind} $name"
        val level = item.shelfLevel?.takeIf { place.levels > 1 && it in 1..place.levels }?.let { "Ripiano $it" }
        val slot = item.shelfSlot?.takeIf { place.slots > 1 && it in 1..place.slots }?.let { "Posizione $it" }
        return listOfNotNull(head, level, slot).joinToString(" · ")
    }

    /** "Circa 19 m dall'ingresso", in words for the screen. */
    fun describe(walk: MapWalk): String {
        val m = walk.metres
        val door = walk.from.label.ifBlank { walk.from.kind.lowercase() }
        val name = when {
            door.contains("ingress", ignoreCase = true) -> "dall'ingresso"
            door.equals("cancello", ignoreCase = true) -> "dal cancello"
            door.equals("porta", ignoreCase = true) -> "dalla porta"
            else -> "da $door"
        }
        val by = if (walk.from.kind == "Cancello") "Accanto al cancello" else "Accanto alla porta"
        // 4.31: the right-angled hint ignores the walls: its length is not a real distance (as in distanceText).
        if (!walk.routed) return "Percorso indicativo: nessun passaggio libero trovato"
        return if (m < 1.5f) by else "Circa ${m.roundToInt()} m $name"
    }
}

/** One cell of the front view: a position of a shelf with what is in it. */
data class ShelfCell(val level: Int?, val slot: Int?, val items: List<StockItem>)
data class ShelfRow(val level: Int?, val cells: List<ShelfCell>, val withoutSlot: List<StockItem> = emptyList())
/** The shelf seen from the front: [rows] from the top shelf to the bottom one, [loose] = in it but with no shelf given. */
data class ShelfView(val rows: List<ShelfRow>, val loose: List<StockItem>) {
    val count: Int get() = rows.sumOf { r -> r.cells.sumOf { it.items.size } + r.withoutSlot.size } + loose.size
}

object ShelfLayout {
    /** More positions than this are drawn in a row that scrolls sideways. */
    const val WIDE = 4

    fun of(p: Placement, items: List<StockItem>): ShelfView {
        val inside = items.filter { it.placementId == p.id }.sortedBy { it.name.lowercase(Locale.ITALY) }
        if (!p.hasPositions) return ShelfView(listOf(ShelfRow(null, listOf(ShelfCell(null, null, inside)))), emptyList())
        val levels = p.levels.coerceAtLeast(1); val slots = p.slots.coerceAtLeast(1)
        fun levelOf(item: StockItem): Int? = if (levels > 1) item.shelfLevel?.takeIf { it in 1..levels } else 1
        fun slotOf(item: StockItem): Int? = if (slots > 1) item.shelfSlot?.takeIf { it in 1..slots } else 1
        val loose = inside.filter { levelOf(it) == null }
        val rows = (levels downTo 1).map { level ->
            val here = inside.filter { levelOf(it) == level }
            val cells = (1..slots).map { slot -> ShelfCell(if (levels > 1) level else null, if (slots > 1) slot else null, here.filter { slotOf(it) == slot }) }
            ShelfRow(if (levels > 1) level else null, cells, here.filter { slotOf(it) == null })
        }
        return ShelfView(rows, loose)
    }

    /** Title of a row: "Ripiano 2 · in alto". */
    fun rowTitle(row: ShelfRow, levels: Int): String {
        val level = row.level ?: return if (levels > 1) "Ripiano non indicato" else "Contenuto"
        return "Ripiano $level" + when {
            levels <= 1 -> ""
            level == levels -> " · in alto"
            level == 1 -> " · in basso"
            else -> ""
        }
    }
}

/** A rectangle on screen, in pixels. */
data class ScreenBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun intersects(o: ScreenBox) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    fun inside(width: Float, height: Float) = left >= 0f && top >= 0f && right <= width && bottom <= height
}

object MapLabels {
    /** 4.23/4.33: the short code of a name ("A" of "A · Ricambi"), "" when there is none. One rule for plan, 3D and PDF. */
    fun code(label: String): String =
        if (" · " !in label) label.trim().takeIf { it.length in 1..3 } ?: "" else label.substringBefore(" · ").trim()

    /** 4.26: below this zoom a structure with its letter inside shows only the letter. */
    const val NAMES_FROM_ZOOM = 1.6f
    /**
     * 4.23: a wall from ([ax],[ay]) to ([bx],[by]) as small boxes along it, so a name is never written over a
     * wall. Boxes, not one bounding box: a diagonal wall must not block the whole rectangle around it.
     */
    fun wall(ax: Float, ay: Float, bx: Float, by: Float, half: Float): List<ScreenBox> {
        val steps = maxOf(1, kotlin.math.ceil(kotlin.math.hypot(bx - ax, by - ay) / (half * 2f)).toInt())   // spacing ≤ box width: no gaps
        return (0..steps).map { i ->
            val x = ax + (bx - ax) * i / steps; val y = ay + (by - ay) * i / steps
            ScreenBox(x - half, y - half, x + half, y + half)
        }
    }
    /** Screen box of a structure of [w]×[h] pixels centred at ([cx],[cy]) and turned by [degrees]. */
    fun footprint(cx: Float, cy: Float, w: Float, h: Float, degrees: Float): ScreenBox {
        val r = Math.toRadians(degrees.toDouble())
        val c = abs(cos(r)).toFloat(); val s = abs(sin(r)).toFloat()
        val ex = (c * w + s * h) / 2f; val ey = (s * w + c * h) / 2f
        return ScreenBox(cx - ex, cy - ey, cx + ex, cy + ey)
    }

    /**
     * Where the name of a structure goes: beside it (right, left, below, above), never over another
     * structure or another name and always inside the screen. Null = no free place: the name is not drawn.
     */
    fun place(structure: ScreenBox, textW: Float, textH: Float, gap: Float, taken: List<ScreenBox>,
              width: Float, height: Float): ScreenBox? = place(structure, textW, textH, gap, width, height) { box -> taken.none { it.intersects(box) } }

    /** As [place], with [free] telling whether a box is free: the map checks in place, without building lists per frame. */
    fun place(structure: ScreenBox, textW: Float, textH: Float, gap: Float, width: Float, height: Float,
              towardRoom: Pair<Float, Float>? = null, free: (ScreenBox) -> Boolean): ScreenBox? {
        val midY = (structure.top + structure.bottom) / 2f
        val midX = (structure.left + structure.right) / 2f
        val options = listOf(
            ScreenBox(structure.right + gap, midY - textH / 2f, structure.right + gap + textW, midY + textH / 2f),
            ScreenBox(structure.left - gap - textW, midY - textH / 2f, structure.left - gap, midY + textH / 2f),
            ScreenBox(midX - textW / 2f, structure.bottom + gap, midX + textW / 2f, structure.bottom + gap + textH),
            ScreenBox(midX - textW / 2f, structure.top - gap - textH, midX + textW / 2f, structure.top - gap),
        )
        // Sides toward the room centre first (dot product of candidate and room directions), so names stay inside the room.
        val sorted = if (towardRoom == null) options else options.sortedByDescending { b ->
            ((b.left + b.right) / 2f - midX) * (towardRoom.first - midX) + ((b.top + b.bottom) / 2f - midY) * (towardRoom.second - midY)
        }
        return sorted.firstOrNull { box -> box.inside(width, height) && free(box) }
    }
}

/** 4.20.2: shortest way on the floor between two points, around structures and walls. */
object MapPath {
    /** Space kept from structures and walls, in metres. */
    const val CLEARANCE = .12f

    fun find(start: PointMetres, end: PointMetres, placements: List<Placement>, walls: List<Wall>,
             roomWidth: Float, roomHeight: Float): List<PointMetres>? {
        var cell = .2f
        while ((roomWidth / cell) * (roomHeight / cell) > 60000f) cell *= 1.5f
        val cols = kotlin.math.ceil(roomWidth / cell).toInt().coerceAtLeast(1)
        val rows = kotlin.math.ceil(roomHeight / cell).toInt().coerceAtLeast(1)
        val obstacles = placements.filter { it.kind != "Corridoio" && !PlacementKinds.isPassage(it.kind) }
        fun centre(c: Int, r: Int) = PointMetres((c + .5f) * cell, (r + .5f) * cell)
        val blocked = BooleanArray(cols * rows) { i ->
            val p = centre(i % cols, i / cols)
            // 4.31: only the clearance, not half a cell more: on a coarse grid that closed 1 m openings. Thin walls
            // between two free centres are caught by [crosses] on every step instead.
            obstacles.any { PlanGeometry.contains(p, it, CLEARANCE) } || walls.any { PlanGeometry.distanceToWall(p, it) < CLEARANCE }
        }
        fun cellOf(p: PointMetres) = (p.x / cell).toInt().coerceIn(0, cols - 1) to (p.y / cell).toInt().coerceIn(0, rows - 1)
        val (sc, sr) = cellOf(start); val (ec, er) = cellOf(end)
        val s = sr * cols + sc; val e = er * cols + ec
        // The start lies on the opening and the end inside the target: they are always walkable. The cells right
        // around the opening too (4.29.1): a door set in a wall is closer to it than the clearance.
        val opening = BooleanArray(cols * rows)
        for (dr in -1..1) for (dc in -1..1) { val c = sc + dc; val r = sr + dr; if (c in 0 until cols && r in 0 until rows) { blocked[r * cols + c] = false; opening[r * cols + c] = true } }
        // 4.31: a step may not go through a wall, except right at the opening, where the door sits in the wall.
        fun throughWall(i: Int, n: Int, a: PointMetres, b: PointMetres) = !opening[i] && !opening[n] && walls.any { crosses(a, b, it) }
        blocked[s] = false; blocked[e] = false
        // The target itself is not an obstacle (it is excluded from [placements]), so the cells around its centre are free.
        val cost = FloatArray(cols * rows) { Float.MAX_VALUE }
        val came = IntArray(cols * rows) { -1 }
        val closed = BooleanArray(cols * rows)
        fun h(i: Int): Float { val dx = abs(i % cols - ec).toFloat(); val dy = abs(i / cols - er).toFloat(); return (dx + dy) + (1.4142f - 2f) * minOf(dx, dy) }
        val open = java.util.PriorityQueue<Pair<Float, Int>>(compareBy { it.first })
        cost[s] = 0f; open.add(h(s) to s)
        val steps = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)
        var found = false
        while (open.isNotEmpty()) {
            val i = open.poll()!!.second
            if (closed[i]) continue
            if (i == e) { found = true; break }
            closed[i] = true
            val c = i % cols; val r = i / cols
            for ((dc, dr) in steps) {
                val nc = c + dc; val nr = r + dr
                if (nc !in 0 until cols || nr !in 0 until rows) continue
                val n = nr * cols + nc
                if (blocked[n] || closed[n]) continue
                // No cutting corners: a diagonal step needs both straight neighbours free.
                if (dc != 0 && dr != 0 && (blocked[r * cols + nc] || blocked[nr * cols + c])) continue
                if (throughWall(i, n, centre(c, r), centre(nc, nr))) continue
                val next = cost[i] + if (dc != 0 && dr != 0) 1.4142f else 1f
                if (next < cost[n]) { cost[n] = next; came[n] = i; open.add((next + h(n)) to n) }
            }
        }
        if (!found) return null
        val cells = generateSequence(e) { came[it].takeIf { p -> p >= 0 } }.toList().reversed()
        val points = listOf(start) + cells.drop(1).dropLast(1).map { centre(it % cols, it / cols) } + listOf(end)
        // Straighten: from each point, go to the farthest one in plain sight.
        fun clear(a: PointMetres, b: PointMetres): Boolean {
            val len = kotlin.math.hypot(b.x - a.x, b.y - a.y)
            val n = (len / (cell / 4f)).toInt().coerceAtLeast(1)   // fine enough not to clip a blocked corner between samples
            var before = a; var beforeCell = -1
            for (k in 0..n) {
                val t = k / n.toFloat()
                val here = PointMetres(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                val (c, r) = cellOf(here)
                val i = r * cols + c
                if (blocked[i] && i != s && i != e) return false
                if (beforeCell >= 0 && throughWall(beforeCell, i, before, here)) return false
                before = here; beforeCell = i
            }
            return true
        }
        val out = mutableListOf(points.first()); var at = 0
        while (at < points.lastIndex) {
            var next = points.lastIndex
            while (next > at + 1 && !clear(points[at], points[next])) next--
            out.add(points[next]); at = next
        }
        return out
    }

    /** True when the segment [a]–[b] crosses or touches the wall; running along its line does not count. */
    fun crosses(a: PointMetres, b: PointMetres, w: Wall): Boolean {
        fun side(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float) = (qx - px) * (ry - py) - (qy - py) * (rx - px)
        val d1 = side(w.x1, w.y1, w.x2, w.y2, a.x, a.y); val d2 = side(w.x1, w.y1, w.x2, w.y2, b.x, b.y)
        val d3 = side(a.x, a.y, b.x, b.y, w.x1, w.y1); val d4 = side(a.x, a.y, b.x, b.y, w.x2, w.y2)
        return d1 * d2 <= 0f && d3 * d4 <= 0f && !(d1 == 0f && d2 == 0f)
    }
}
