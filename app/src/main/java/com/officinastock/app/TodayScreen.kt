package com.officinastock.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Frosted glass of the Nucleo look: a whisper of white and a hairline edge (the blur itself is the blobs behind). */
internal fun Modifier.todayGlass(shape: Shape): Modifier = background(GlassFill, shape).border(1.dp, GlassEdge, shape)

private val TeamViolet: Color get() = if (UiPrefs.light) Color(0xFF5B45B0) else Color(0xFFC9B8FF)

/** 4.15: what the first screen asks the operator to do (plain logic, no Android). */
object TodayTasks {
    const val LOAN_DAYS = 7
    /** Open loans older than [days]: tools that are probably forgotten somewhere. */
    fun overdueLoans(loans: List<Loan>, now: Long, days: Int = LOAN_DAYS): Int =
        loans.count { it.returnedAt == null && now - it.createdAt > days * 86_400_000L }
    fun overdueTeamLoans(loans: List<TeamLoan>, now: Long, days: Int = LOAN_DAYS): Int = loans.count { now - it.createdAt > days * 86_400_000L }
    /** "B · 2 ore fa": the phone that made the movement, when known. */
    fun who(actor: String?, time: String): String = if (actor.isNullOrBlank()) time else "$actor · $time"
    val LOAN_DAY_CHOICES = listOf(3, 7, 14, 30)
    fun signed(delta: Double): String = (if (delta > 0) "+" else "−") + amount(kotlin.math.abs(delta))
}

/**
 * 4.15 first screen ("Oggi"): no longer a wall of counters but the list of what needs attention
 * now, the state of the team in one line and the last movements. Settings open from the gear.
 */
@Composable fun DashboardScreen(
    model: StockViewModel, goStock: () -> Unit, goMap: () -> Unit, goMoves: () -> Unit, goManager: () -> Unit,
    goSettings: () -> Unit, goTeam: () -> Unit,
    onStockFocus: (StockFocus) -> Unit, onActivityFocus: (ActivityFocus, Int) -> Unit, onItemFocus: (Long) -> Unit
) {
    val u = model.ui
    val count = u.items.size
    val critical = u.items.count { it.lowStock }
    val unlocated = u.items.count { it.placementId == null }
    val loanDays = UiPrefs.loanDays
    // 4.15: tools lent from the other phones count too.
    // Loans of the other phones count only when the team works on this site.
    val teamLoans = u.team.takeIf { it.covers(u.warehouse?.id) }?.loans.orEmpty()
    val overdue = remember(u.loans, teamLoans, loanDays) { val now = System.currentTimeMillis()
        TodayTasks.overdueLoans(u.loans, now, loanDays) + TodayTasks.overdueTeamLoans(teamLoans, now, loanDays) }
    var askLoanDays by remember { mutableStateOf(false) }
    // Business mode: the indicators stay one tap away, closed by default, so the screen is the same for everyone.
    var showIndicators by rememberSaveable { mutableStateOf(false) }
    val team = u.team.takeIf { it.covers(u.warehouse?.id) }
    val conflicts = team?.conflicts?.size ?: 0
    // 4.21: card changes to validate (central) or sent back to be done again (satellite).
    val centralPhone = team?.role == TeamRole.CENTRAL
    val cardEdits = team?.edits?.count { if (centralPhone) it.status == "pending" else it.status == "rejected" } ?: 0
    val managerPending = if (!u.businessMode) 0 else u.orders.count { it.status in listOf("DRAFT", "APPROVED", "ORDERED") } +
        u.stockCounts.count { it.status == "PENDING" } + u.stockTransfers.count { it.status in listOf("REQUESTED", "IN_TRANSIT") } +
        u.maintenanceWork.count { it.status == "OPEN" }
    val recent = u.movements.take(4)
    val finishing = remember(u.items) { u.items.filter { it.lowStock }.sortedBy { it.quantity / maxOf(it.minimum, 1.0) }.take(12) }
    if (askLoanDays) LoanDaysDialog(loanDays) { askLoanDays = false }
    var pickSite by remember { mutableStateOf(false) }
    if (pickSite) SiteSheet(model) { pickSite = false }
    // 4.31: the day ticks at midnight, so the date and "prelievi di oggi" do not stay on yesterday.
    fun dayStart(at: Long) = Calendar.getInstance().apply { timeInMillis = at; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    var midnight by remember { mutableStateOf(dayStart(System.currentTimeMillis()).timeInMillis) }
    LaunchedEffect(midnight) {
        val next = dayStart(midnight).apply { add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
        kotlinx.coroutines.delay((next - System.currentTimeMillis()).coerceAtLeast(1000L))
        midnight = dayStart(System.currentTimeMillis()).timeInMillis
    }
    val today = remember(midnight) { SimpleDateFormat("EEEE d MMMM", Locale.ITALY).format(Date(midnight)).uppercase(Locale.ITALY) }
    val withdrawnToday = remember(u.movements, midnight) { u.movements.count { it.delta < 0 && it.createdAt >= midnight } }
    val lent = u.loans.size + teamLoans.size
    val teamState = team?.let { teamStatus(it) }
    // Static blobs (no animation, battery) behind the list; only on the dark theme, where the glass has something to frost.
    Box(Modifier.fillMaxSize().drawBehind {
        if (UiPrefs.light) return@drawBehind
        fun blob(color: Color, center: Offset, radius: Float) = drawCircle(
            Brush.radialGradient(0f to color, .65f to Color.Transparent, 1f to Color.Transparent, center = center, radius = radius), radius, center)
        blob(Color(0x8C28788C), Offset(size.width * .1f, size.height * .02f), 230.dp.toPx())
        blob(Color(0x478CBE28), Offset(size.width * 1.05f, size.height * .3f), 210.dp.toPx())
        blob(Color(0x593C46A0), Offset(size.width * .3f, size.height * .95f), 250.dp.toPx())
    }) {
    // imePadding: on Android 15+ (edge-to-edge) the keyboard would otherwise cover the «Cerca o chiedi» matches.
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(start = 20.dp, top = 22.dp, end = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(today, color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp, maxLines = 1)
                    // 4.17: the name of the site is the way to the other sites of the company.
                    Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Cambia sede") { pickSite = true },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(u.warehouse?.name ?: "Sede", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                        Icon(Icons.Outlined.ExpandMore, contentDescription = null, tint = TextSecondary, modifier = Modifier.padding(start = 2.dp))
                    }
                    Text("Oggi", fontFamily = Display, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                }
                SettingsGear(goSettings)
            }
        }
        item {
            HealthHero(if (count == 0) null else (count - critical).toFloat() / count, critical) {
                onStockFocus(if (critical > 0) StockFocus.CRITICAL else StockFocus.ALL)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TodayWidget(Icons.Outlined.Inventory2, critical.toString(), "Da riordinare", "sotto la scorta minima", Amber, Modifier.weight(1f).fillMaxHeight()) { onStockFocus(StockFocus.CRITICAL) }
                    TodayWidget(Icons.Outlined.SwapHoriz, lent.toString(), "In prestito", if (lent == 1) "utensile fuori" else "utensili fuori", Sky, Modifier.weight(1f).fillMaxHeight()) { onActivityFocus(ActivityFocus.LOANS, 0) }
                }
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TodayWidget(Icons.Outlined.ArrowUpward, withdrawnToday.toString(), "Prelievi", "oggi", Mint, Modifier.weight(1f).fillMaxHeight()) { onActivityFocus(ActivityFocus.OUTBOUND, 0) }
                    TodayWidget(Icons.Outlined.Groups,
                        if (team == null) "—" else if (centralPhone) team.peers.size.toString() else team.letter ?: "—", "Squadra",
                        teamState?.first ?: "Da solo", if (teamState?.second == true) Amber else TeamViolet, Modifier.weight(1f).fillMaxHeight(), onClick = goTeam)
                }
            }
        }
        item { AskBar(model, onItemFocus, Modifier.fillMaxWidth()) }
        // 4.24 «Vetrina»: what is finishing is shown with its photo, the first thing to look at.
        if (critical > 0) item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Stanno finendo", fontFamily = Display, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("  $critical", fontFamily = Display, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Amber, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onStockFocus(StockFocus.CRITICAL) }) { Text("Vedi tutti") }
                }
                // 4.26: without any photo the cards drop the empty picture box and show the whole name.
                val withPhotos = finishing.any { it.photoFile != null }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(finishing, key = { it.id }) { item ->
                        FinishingTile(item, withPhotos) { onItemFocus(item.id) }
                    }
                }
                // 4.26: the list to order sits under the cards it is made of, not at the end of the screen.
                ReorderShareButton(model, Modifier.fillMaxWidth())
            }
        }
        // With only articles finishing, the cards above already are the thing to do: no empty heading.
        if (critical == 0 || overdue + unlocated + conflicts + cardEdits + managerPending > 0) item { TodayLabel("DA FARE ADESSO") }
        if (overdue > 0) item {
            TodayTask(overdue, Sky, if (overdue == 1) "Utensile fuori da più di $loanDays giorni" else "Utensili fuori da più di $loanDays giorni",
                "Vedi chi li ha", onLong = { askLoanDays = true }, onSettings = { askLoanDays = true }) { onActivityFocus(ActivityFocus.LOANS, 0) }
        }
        if (unlocated > 0) item {
            TodayTask(unlocated, TextPrimary, if (unlocated == 1) "Articolo senza posto" else "Articoli senza posto", "Assegna sulla mappa") { onStockFocus(StockFocus.UNLOCATED) }
        }
        if (conflicts > 0) item {
            TodayTask(conflicts, Danger, if (conflicts == 1) "Conflitto dalla squadra" else "Conflitti dalla squadra", "Rivedi cosa non è stato applicato", onClick = goTeam)
        }
        if (cardEdits > 0) item {
            TodayTask(cardEdits, Amber, when {
                centralPhone && cardEdits == 1 -> "Scheda modificata da validare"
                centralPhone -> "Schede modificate da validare"
                cardEdits == 1 -> "Modifica rimandata indietro"
                else -> "Modifiche rimandate indietro"
            }, if (centralPhone) "Approva o rimanda indietro al manutentore" else "Leggi cosa correggere e rifalla", onClick = goTeam)
        }
        if (managerPending > 0) item {
            TodayTask(managerPending, Mint, if (managerPending == 1) "Attività di gestione aperta" else "Attività di gestione aperte",
                "Acquisti, conteggi, trasferimenti, manutenzioni", onClick = goManager)
        }
        if (critical == 0 && overdue == 0 && unlocated == 0 && conflicts == 0 && cardEdits == 0 && managerPending == 0) item {
            Text(if (count == 0) "Aggiungi il primo articolo dalla sezione Articoli." else "Niente da fare adesso: tutto sotto controllo.",
                color = TextSecondary, modifier = Modifier.fillMaxWidth().todayGlass(RoundedCornerShape(22.dp)).padding(16.dp))
        }
        // 4.15: the management indicators live in the Gestione section; here the screen is the same for everyone.
        if (u.businessMode) item {
            // 4.16.2: one card, like the tasks above, instead of two loose links.
            val shape = RoundedCornerShape(22.dp)
            Row(Modifier.fillMaxWidth().todayGlass(shape).clip(shape).clickable(onClickLabel = "Apri la gestione aziendale", onClick = goManager)
                .heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Dashboard, contentDescription = null, tint = Mint)
                Spacer(Modifier.width(14.dp))
                Text("Gestione aziendale", fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = { showIndicators = !showIndicators }) { Text(if (showIndicators) "Nascondi" else "Indicatori") }
            }
        }
        if (u.businessMode && showIndicators) item {
            ManagerAnalyticsPanel(u.items, u.manager, onStockFocus = onStockFocus, onActivityFocus = onActivityFocus, onItemFocus = onItemFocus)
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { TodayLabel("ULTIMI MOVIMENTI") }
                TextButton(onClick = goMoves) { Text("Tutti") }
            }
        }
        if (recent.isEmpty()) item { Text("Non ci sono ancora movimenti.", color = TextSecondary, fontSize = 14.sp) }
        // 4.16.2: the last movements in one panel with compact rows (they were spread over the whole screen).
        if (recent.isNotEmpty()) item {
            val shape = RoundedCornerShape(22.dp)
            Box(Modifier.fillMaxWidth().todayGlass(shape).clip(shape)) {
                Column {
                    recent.forEachIndexed { index, move ->
                        if (index > 0) HorizontalDivider(color = GlassEdge)
                        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Apri ${move.itemName}") { onItemFocus(move.itemId) }.heightIn(min = 52.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(TodayTasks.signed(move.delta), color = if (move.delta >= 0) Mint else Amber, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                                modifier = Modifier.widthIn(min = 48.dp))
                            Text(move.itemName, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(TodayTasks.who(move.actor, ago(move.createdAt)), color = TextSecondary, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
    }
}

/** Hero of Oggi: share of articles above their minimum, with one thin ring that grows from 0 the first time it shows. */
@Composable private fun HealthHero(health: Float?, critical: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    // The fill plays once: scrolling the card away and back starts from the value already shown.
    val played = rememberSaveable { mutableStateOf(false) }
    val shown = remember { Animatable(if (played.value) health ?: 0f else 0f) }
    LaunchedEffect(health) { shown.animateTo(health ?: 0f, tween(1200)); played.value = true }
    val track = Hairline.copy(alpha = .10f)
    val ring = Mint
    Row(Modifier.fillMaxWidth().todayGlass(shape).clip(shape).clickable(onClickLabel = "Apri le scorte", onClick = onClick).padding(start = 20.dp, top = 18.dp, end = 18.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Salute delle scorte", color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 6.dp)) {
                Text(if (health == null) "—" else (health * 100).toInt().toString()   /* floor: 100% only when nothing is low */, fontFamily = Display, fontSize = 46.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (health != null) Text("%", fontFamily = Display, fontSize = 22.sp, color = TextSecondary, modifier = Modifier.padding(start = 2.dp, bottom = 6.dp))
            }
            Text(when {
                health == null -> "Aggiungi il primo articolo"
                critical > 0 -> "$critical sotto la scorta minima"
                else -> "Tutto sopra la scorta minima"
            }, color = if (health != null && critical == 0) Mint else if (critical > 0) Amber else TextSecondary,
                fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        }
        Canvas(Modifier.size(96.dp)) {
            val stroke = 7.dp.toPx()
            val inset = stroke / 2
            val box = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(stroke))
            drawArc(ring, -90f, shown.value * 360f, false, Offset(inset, inset), box, style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}

/** One widget of the 2x2 grid: icon in a tinted circle, big number, label and a small subtitle. */
@Composable private fun TodayWidget(icon: androidx.compose.ui.graphics.vector.ImageVector, value: String, label: String, subtitle: String,
    color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Column(modifier.heightIn(min = 140.dp).todayGlass(shape).clip(shape).clickable(onClickLabel = "Apri $label", onClick = onClick).padding(16.dp)) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(color.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(8.dp))
        Spacer(Modifier.weight(1f))
        Text(value, fontFamily = Display, fontSize = if (value.length > 3) 22.sp else 30.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(subtitle, color = TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
    }
}

/** 4.24: an article that is finishing, as a card with its photo (the «Vetrina» of the Oggi screen). */
@Composable private fun FinishingTile(item: StockItem, withPhotos: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.width(150.dp).todayGlass(shape).clip(shape).clickable(onClickLabel = "Apri ${item.name}", onClick = onClick)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val photo = Modifier.fillMaxWidth().height(96.dp)
            if (item.photoFile != null) ArticleThumbnail(item.photoFile, photo, edge = 360)
            else if (withPhotos) Box(photo.clip(RoundedCornerShape(16.dp)).background(Surface2), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Inventory2, contentDescription = null, tint = Amber)
            }
            Text(item.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = if (withPhotos) 2 else 3, overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp, modifier = Modifier.heightIn(min = if (withPhotos) 34.dp else 51.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(amount(item.quantity), fontFamily = Display, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Amber)
                Text(" ${item.unit} · min ${amount(item.minimum)}", fontSize = 12.sp, color = TextSecondary, maxLines = 1,
                    modifier = Modifier.padding(bottom = 3.dp))
            }
        }
    }
}

@Composable private fun TodayLabel(text: String) {
    Text(text, color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun TodayTask(number: Int, color: Color, title: String, subtitle: String, onLong: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxWidth().todayGlass(shape).clip(shape).combinedClickable(onClickLabel = subtitle, onClick = onClick, onLongClick = onLong)) {
        Row(Modifier.heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
                Text(if (number > 99) "99+" else number.toString(), color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onSettings != null) IconButton(onClick = onSettings) { Icon(Icons.Outlined.Tune, contentDescription = "Cambia dopo quanti giorni avvisare", tint = TextSecondary) }
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = TextSecondary)
        }
    }
}

/** 4.15: after how many days a tool on loan is worth a reminder. */
@Composable private fun LoanDaysDialog(current: Int, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text("Utensili in prestito") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Avvisami quando un utensile è fuori da più di:", color = TextSecondary, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TodayTasks.LOAN_DAY_CHOICES.forEach { days ->
                        FilterChip(selected = days == current, onClick = { UiPrefs.updateLoanDays(days); onClose() }, label = { Text("$days gg") })
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text("Chiudi") } })
}

/** State of the team in one line (text, needs attention); it feeds the Squadra widget. */
private fun teamStatus(team: TeamSyncStatus): Pair<String, Boolean> {
    val central = team.role == TeamRole.CENTRAL
    // A central with no satellites yet has nothing to sync with: not a warning.
    val stale = !(central && team.peers.isEmpty()) && (team.lastSync == 0L || System.currentTimeMillis() - team.lastSync > 2 * 86_400_000L)
    val warn = team.conflicts.isNotEmpty() || (!central && team.pending > 0) || stale
    val text = when {
        team.conflicts.isNotEmpty() -> "${team.conflicts.size} ${if (team.conflicts.size == 1) "conflitto" else "conflitti"} da rivedere"
        central && team.peers.isEmpty() -> "Centrale · nessun satellite"
        central && stale -> if (team.lastSync == 0L) "Centrale · mai sincronizzato" else "Centrale · ultimo scambio ${ago(team.lastSync)}"
        central -> "Centrale · ${team.peers.size} ${if (team.peers.size == 1) "satellite" else "satelliti"}"
        team.pending > 0 -> "Satellite ${team.letter} · ${team.pending} ${if (team.pending == 1) "modifica" else "modifiche"} da inviare"
        stale -> if (team.lastSync == 0L) "Satellite ${team.letter} · mai sincronizzato" else "Satellite ${team.letter} · ultimo scambio ${ago(team.lastSync)}"
        else -> "Satellite ${team.letter} · tutto inviato"
    }
    return text to warn
}

/** 4.17: the sites of the company; the current one is marked, the others are one tap away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun SiteSheet(model: StockViewModel, onDismiss: () -> Unit) {
    val u = model.ui
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = PanelBg) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(u.profile?.name ?: "Azienda", fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Sedi", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            u.warehouses.forEach { site ->
                val current = site.id == u.warehouse?.id
                Surface(onClick = { onDismiss(); if (!current) model.selectWarehouse(site) }, enabled = !u.busy, shape = RoundedCornerShape(16.dp),
                    color = if (current) Mint.copy(alpha = .14f) else Surface2, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.Warehouse, contentDescription = null, tint = if (current) Mint else TextSecondary)
                        Column(Modifier.weight(1f)) {
                            Text(site.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (site.location.isNotBlank()) Text(site.location, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (current) Text("Sei qui", color = Mint, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onDismiss(); model.leaveWarehouse() }, enabled = !u.busy) { Text("Aggiungi o gestisci le sedi") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onDismiss(); model.signOut() }, enabled = !u.busy) { Text("Cambia azienda") }
            }
        }
    }
}

/** 4.15: the same gear, top right, in every section of the bottom bar. */
@Composable fun SettingsGear(onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Settings, "Impostazioni") }
}

/**
 * 4.15: Articoli holds two pages, the stock and its history ("Giacenze" / "Movimenti"): who looks
 * for what happened to a piece starts from the list of the pieces.
 */
@Composable fun StockSections(movements: Boolean, onSelect: (movements: Boolean) -> Unit, goSettings: () -> Unit, subtitle: String = "") {
    // 4.26: first where you are (title), then which page (Giacenze / Movimenti); the gear stays beside the title as in Oggi and Squadra.
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle("Articoli", subtitle, Modifier.weight(1f))
        SettingsGear(goSettings)
    }
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false to "Giacenze", true to "Movimenti").forEach { (target, label) ->
            val active = target == movements
            // 4.26: a tab for TalkBack and a mint edge on the active one (the tint alone was faint).
            Surface(modifier = Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(14.dp))
                .selectable(selected = active, role = Role.Tab, onClick = { onSelect(target) }), shape = RoundedCornerShape(14.dp),
                color = if (active) Mint.copy(alpha = .16f) else Surface2, border = if (active) BorderStroke(2.dp, Mint) else null) {
                Box(contentAlignment = Alignment.Center) {
                    Text(label, color = if (active) TextPrimary else TextSecondary, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

/** 4.15: the team has its own section of the bottom bar (it used to be inside Settings only). */
@Composable fun TeamScreen(model: StockViewModel, goSettings: () -> Unit) {
    val u = model.ui
    var askPromote by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { SectionTitle("Squadra", "Sincronizzazione tra i telefoni, senza internet") }
                SettingsGear(goSettings)
            }
        }
        if (u.team.role != TeamRole.NONE && u.team.covers(u.warehouse?.id)) item { SyncCard(model) }
        if (u.team.loans.isNotEmpty()) item {
            Panel(Modifier.fillMaxWidth()) {
                Text("In prestito dagli altri telefoni", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Aggiornato all'ultimo scambio. La restituzione si registra sul telefono che ha fatto il prestito.", color = TextSecondary, fontSize = 12.sp)
                u.team.loans.take(30).forEach { loan ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(loan.letter, color = Sky, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 18.dp))
                        Column(Modifier.weight(1f)) {
                            Text(loan.itemName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text("${loan.borrower} · ${amount(loan.quantity)} · ${ago(loan.createdAt)}", color = TextSecondary, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        // 4.18: the central chooses which sites of the company the team works on.
        if (u.team.role == TeamRole.CENTRAL && u.warehouses.size > 1) item {
            Panel(Modifier.fillMaxWidth()) {
                Text("Sedi della squadra", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("I satelliti ricevono le sedi condivise con il prossimo aggiornamento e possono lavorare su tutte.", color = TextSecondary, fontSize = 12.sp)
                u.warehouses.forEach { site ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.Warehouse, contentDescription = null, tint = if (u.team.covers(site.id)) Mint else TextSecondary)
                        Text(site.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (u.team.covers(site.id)) Text("Condivisa", color = Mint, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        else OutlinedButton(onClick = { model.shareSite(site.id) }, enabled = !u.busy) { Text("Condividi") }
                    }
                }
            }
        }
        item { TeamSyncPanel(model, inTeamScreen = true) }
        if (u.team.role == TeamRole.SATELLITE && u.team.covers(u.warehouse?.id)) item {
            OutlinedButton(onClick = { askPromote = true }, enabled = !u.busy, modifier = Modifier.fillMaxWidth()) { Text("Il centrale non c'è più: questo telefono lo sostituisce") }
        }
    }
    if (askPromote) AlertDialog(onDismissRequest = { askPromote = false }, title = { Text("Sostituire il telefono centrale?") },
        text = { Text("Usalo solo se il centrale è perso o rotto. Questo telefono diventa il nuovo centrale con le giacenze che ha ora; gli altri satelliti " +
            "si sincronizzeranno con lui. Quello che solo il vecchio centrale sapeva dopo il suo ultimo aggiornamento a questo telefono va perso. " +
            "Se il vecchio centrale torna in funzione, scollegalo dalla squadra prima di usarlo.") },
        confirmButton = { Button(onClick = { askPromote = false; model.promoteToCentral() }) { Text("Diventa centrale") } },
        dismissButton = { TextButton(onClick = { askPromote = false }) { Text("Annulla") } })
}
