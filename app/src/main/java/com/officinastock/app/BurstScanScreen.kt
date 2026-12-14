package com.officinastock.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.google.zxing.BinaryBitmap
import com.google.zxing.Result
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.Decoder
import com.journeyapps.barcodescanner.DecoderFactory
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.delay

/**
 * 4.15 burst picking on one screen: camera on top, always on; article, quantity and confirmation
 * below, within reach of the thumb. Every reading answers with a sound and a vibration, so the
 * operator can keep looking at the shelf.
 */
@Composable fun BurstScanScreen(model: StockViewModel) {
    val u = model.ui
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val item = u.burstItemId?.let { id -> u.items.firstOrNull { it.id == id } }
    val place = item?.placementId?.let { id -> u.placements.firstOrNull { it.id == id } }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) askCamera.launch(Manifest.permission.CAMERA) }
    var torch by remember { mutableStateOf(false) }
    val gate = remember { ScanGate() }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { runCatching { tone?.release() } } }
    // null = waiting, true = read, false = refused: colours the frame for a moment.
    var flash by remember { mutableStateOf<Boolean?>(null) }
    val signal = u.scanSignal
    LaunchedEffect(signal?.token) {
        if (signal != null) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (UiPrefs.scanSound) runCatching {
                tone?.startTone(if (signal.ok) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK, 150)
            }
            flash = signal.ok
            delay(700)
            flash = null
            model.consumeScanSignal(signal.token)
        }
    }
    // null = closed; otherwise the name being typed for "Segna come prestito".
    var lendTo by remember(u.burstItemId) { mutableStateOf<String?>(null) }
    val lendName = lendTo
    if (lendName != null && item != null) AlertDialog(onDismissRequest = { lendTo = null },
        title = { Text("Prestito · ${item.name}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = { Input(lendName, { lendTo = it }, "Chi lo prende") },
        confirmButton = { Button(enabled = lendName.isNotBlank() && !u.busy, onClick = { model.burstLend(item.id, u.burstQty, lendName); lendTo = null }) {
            Text("Presta ${amount(u.burstQty)} ${item.unit}") } },
        dismissButton = { TextButton(onClick = { lendTo = null }) { Text("Annulla") } })
    BackHandler { model.endBurst() }
    val motion = rememberScanMotion()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) BurstCamera(torch) { raw ->
            if (gate.accept(raw, SystemClock.elapsedRealtime())) model.handleScannedCode(raw)
        } else ScanPermissionPrompt(Modifier.align(Alignment.Center)) { askCamera.launch(Manifest.permission.CAMERA) }
        // Over the camera the frame keeps the bright lime in both themes (the light-theme green is too dark on video).
        val frame = when (flash) { true -> ScanLime; false -> ScanRed; null -> ScanLime }
        ScanFrame(Modifier.align(Alignment.Center).offset(y = (-90).dp), frame, if (flash == null) 4.dp else 6.dp)
        if (flash != null) Surface(color = frame, shape = RoundedCornerShape(18.dp),
            modifier = Modifier.align(Alignment.Center).offset(y = (-226).dp)) {
            Text(if (flash == true) "${item?.sku ?: "Etichetta"} letto" else "Non valido",
                color = Color(0xFF0A0B0D), fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        }
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScanCircleButton(Icons.Outlined.Close, "Termina il prelievo a raffica", onClick = model::endBurst)
            ScanPill("Prelievo a raffica" + if (u.burstCount > 0) " · ${u.burstCount}" else "", Modifier.weight(1f))
            ScanCircleButton(if (UiPrefs.scanSound) Icons.Outlined.VolumeUp else Icons.Outlined.VolumeOff,
                if (UiPrefs.scanSound) "Spegni il suono di lettura" else "Accendi il suono di lettura") { UiPrefs.updateScanSound(!UiPrefs.scanSound) }
            ScanCircleButton(if (torch) Icons.Outlined.FlashlightOff else Icons.Outlined.FlashlightOn,
                if (torch) "Spegni la torcia" else "Accendi la torcia", enabled = granted) { torch = !torch }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (item == null) ScanGlass {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Inquadra l'etichetta di un articolo", fontFamily = Display, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(u.message ?: "Riscansiona la stessa etichetta per aggiungere un pezzo.",
                        color = if (u.message != null) Danger else TextSecondary, fontSize = 14.sp)
                }
            }
            AnimatedVisibility(visible = item != null,
                enter = if (motion) slideInVertically(initialOffsetY = { it }) + fadeIn() else EnterTransition.None,
                exit = ExitTransition.None) {
                if (item != null) ScanGlass {
                    val max = item.quantity
                    val qty = u.burstQty
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Box(Modifier.size(60.dp).background(Mint.copy(alpha = .12f), RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Inventory2, null, tint = Mint, modifier = Modifier.size(28.dp))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.name, fontFamily = Display, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(Locations.describe(place, item), color = if (place == null) Amber else Sky, fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            FilledTonalIconButton(onClick = { model.burstAdjust(false) }, enabled = qty > 1.0, modifier = Modifier.size(56.dp)) {
                                Icon(Icons.Outlined.Remove, "Uno in meno", modifier = Modifier.size(28.dp))
                            }
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(amount(qty), fontFamily = Display, fontSize = if (amount(qty).length > 4) 26.sp else 36.sp, fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("di ${amount(max)} ${item.unit} disponibili · ${item.sku}", fontSize = 12.sp, textAlign = TextAlign.Center,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (item.lowStock) Amber else TextSecondary)
                            }
                            FilledTonalIconButton(onClick = { model.burstAdjust(true) }, enabled = qty + 1 <= max, modifier = Modifier.size(56.dp)) {
                                Icon(Icons.Outlined.Add, "Uno in più", modifier = Modifier.size(28.dp))
                            }
                        }
                        if (max <= 0.0) Text("Esaurito: salta questo articolo.", color = Danger, fontSize = 13.sp)
                        Button(onClick = { model.burstPick(item.id, qty) }, enabled = !u.busy && qty > 0.0 && qty <= max,
                            colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnMint),
                            modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(29.dp)) {
                            Text("Preleva ${amount(qty)} ${item.unit}", fontFamily = Display, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = model::burstSkip, enabled = !u.busy, modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(16.dp)) { Text("Salta") }
                            OutlinedButton(onClick = { lendTo = "" }, enabled = !u.busy && qty > 0.0 && qty <= max, modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(16.dp)) { Text("Segna come prestito", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
            u.movementUndo?.let { undo ->
                ScanGlass {
                    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Ultimo: ${undo.label}", color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = model::undoMovement, enabled = !u.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Annulla", color = Mint, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}

/** True unless the system "animations off" setting is active: then the frame and the sheet stay still. */
@Composable private fun rememberScanMotion(): Boolean {
    val context = LocalContext.current
    return remember { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
}

/** Dark translucent disc behind the controls that float over the camera. */
private val ScanScrim = Color(0xFF0A0B0D).copy(alpha = .6f)

@Composable internal fun ScanCircleButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.size(48.dp).background(ScanScrim, CircleShape), contentAlignment = Alignment.Center) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
            Icon(icon, description, tint = Color.White.copy(alpha = if (enabled) 1f else .4f))
        }
    }
}

@Composable internal fun ScanPill(text: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.background(ScanScrim, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

/** Frosted card over the camera (the glass sheet of the mockup). */
@Composable internal fun ScanGlass(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(30.dp), color = PanelBg.copy(alpha = .94f), contentColor = TextPrimary,
        border = BorderStroke(1.dp, Mint.copy(alpha = .35f)), content = content)
}

@Composable internal fun ScanPermissionPrompt(modifier: Modifier = Modifier, onAsk: () -> Unit) {
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Per leggere le etichette serve il permesso della fotocamera.", color = Color.White, textAlign = TextAlign.Center)
        Button(onClick = onAsk) { Text("Consenti la fotocamera") }
    }
}

/** Four lime corners that gently breathe and a Sky laser sweeping up and down; both still when animations are off. */
// Over live video the scanner keeps bright fixed colours: the light-theme accents are too dark on camera images.
internal val ScanLime = Color(0xFFC8FF3E)
internal val ScanRed = Color(0xFFFF6961)
internal val ScanSky = Color(0xFF64D2FF)
@Composable internal fun ScanFrame(modifier: Modifier = Modifier, color: Color = ScanLime, stroke: Dp = 4.dp) {
    val motion = rememberScanMotion()
    val laser = ScanSky
    val t: State<Float> = if (motion) rememberInfiniteTransition(label = "scan").animateFloat(0f, 1f,
        infiniteRepeatable(tween(2000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "scanT") else remember { mutableFloatStateOf(.5f) }
    // t is read only while drawing, so the animation never recomposes the screen.
    Canvas(modifier.size(width = 250.dp, height = 230.dp)) {
        val s = if (motion) 1f - .03f * t.value else 1f
        val w = size.width * s; val h = size.height * s
        val x0 = (size.width - w) / 2; val y0 = (size.height - h) / 2
        val len = 46.dp.toPx(); val r = 18.dp.toPx(); val sw = stroke.toPx()
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            val p = Path().apply {
                moveTo(x, y + dy * len); lineTo(x, y + dy * r); quadraticBezierTo(x, y, x + dx * r, y); lineTo(x + dx * len, y)
            }
            drawPath(p, color, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val e = sw / 2
        corner(x0 + e, y0 + e, 1f, 1f); corner(x0 + w - e, y0 + e, -1f, 1f)
        corner(x0 + e, y0 + h - e, 1f, -1f); corner(x0 + w - e, y0 + h - e, -1f, -1f)
        val ly = y0 + 14.dp.toPx() + (h - 28.dp.toPx()) * t.value
        drawLine(laser.copy(alpha = .25f), Offset(x0 + 10.dp.toPx(), ly), Offset(x0 + w - 10.dp.toPx(), ly), strokeWidth = 8.dp.toPx(), cap = StrokeCap.Round)
        drawLine(laser, Offset(x0 + 10.dp.toPx(), ly), Offset(x0 + w - 10.dp.toPx(), ly), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

/**
 * 4.15 shelf check: read the label of a structure, then sweep the camera over its articles. Each
 * label read once is ticked; at the end the list says what was not seen and what is there but
 * belongs to another structure. Quantities and locations change only if the operator asks.
 */
@Composable fun ShelfCheckScreen(model: StockViewModel) {
    val u = model.ui
    val check = u.shelfCheck ?: return
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) askCamera.launch(Manifest.permission.CAMERA) }
    var torch by remember { mutableStateOf(false) }
    val gate = remember { ScanGate() }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { runCatching { tone?.release() } } }
    var flash by remember { mutableStateOf<Boolean?>(null) }
    val signal = u.scanSignal
    LaunchedEffect(signal?.token) {
        if (signal != null) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (UiPrefs.scanSound) runCatching { tone?.startTone(if (signal.ok) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK, 150) }
            flash = signal.ok
            delay(500)
            flash = null
            model.consumeScanSignal(signal.token)
        }
    }
    BackHandler { model.endShelfCheck() }
    val place = check.placementId?.let { id -> u.placements.firstOrNull { it.id == id } }
    val summary = remember(check, u.items) { ShelfChecks.summary(check, u.items) }
    Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black)) {
                if (granted) BurstCamera(torch, multi = true) { raw -> if (gate.accept(raw, SystemClock.elapsedRealtime())) model.handleScannedCode(raw) }
                else Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Per leggere le etichette serve il permesso della fotocamera.", color = Color.White, textAlign = TextAlign.Center)
                    Button(onClick = { askCamera.launch(Manifest.permission.CAMERA) }) { Text("Consenti la fotocamera") }
                }
                val frame = when (flash) { true -> ScanLime; false -> Color(0xFFFFB547); null -> Color.White.copy(alpha = .85f) }
                Box(Modifier.align(Alignment.Center).size(220.dp).border(if (flash == null) 2.dp else 5.dp, frame, RoundedCornerShape(22.dp)))
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = model::endShelfCheck, modifier = Modifier.height(48.dp)) { Text("Fine", fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.weight(1f))
                    FilledTonalIconButton(onClick = { torch = !torch }, enabled = granted, modifier = Modifier.size(48.dp)) {
                        Icon(if (torch) Icons.Outlined.FlashlightOff else Icons.Outlined.FlashlightOn, if (torch) "Spegni la torcia" else "Accendi la torcia")
                    }
                }
            }
            Surface(color = PanelBg, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("VERIFICA SCAFFALE", color = Mint, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    if (place == null) {
                        Text("Inquadra l'etichetta della struttura", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(if (summary.found.isEmpty()) "Poi passa la fotocamera sulle etichette degli articoli, una alla volta."
                            else "${summary.found.size} articoli letti. Leggi l'etichetta della struttura per sapere cosa manca.", color = TextSecondary, fontSize = 14.sp)
                    } else {
                        Text(place.label.ifBlank { place.kind }, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val expected = summary.found.size + summary.missing.size
                        Text("Trovati ${summary.found.size} di $expected" + (if (summary.strangers.isNotEmpty()) " · ${summary.strangers.size} non di qui" else ""),
                            color = if (summary.missing.isEmpty() && summary.strangers.isEmpty()) Mint else TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(summary.strangers, key = { "s${it.id}" }) { item ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = Amber)
                                    Column(Modifier.weight(1f)) {
                                        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("È qui, ma risulta altrove", color = Amber, fontSize = 12.sp)
                                    }
                                    TextButton(onClick = { model.assignItem(item.id, place.id) }, enabled = !u.busy) { Text("Sposta qui") }
                                }
                            }
                            items(summary.missing, key = { "m${it.id}" }) { item ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = "Da trovare", tint = TextSecondary)
                                    Text(item.name, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                }
                            }
                            items(summary.found, key = { "f${it.id}" }) { item ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(Icons.Outlined.CheckCircle, contentDescription = "Trovato", tint = Mint)
                                    Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Camera preview that keeps reading QR codes; it follows the activity so the camera is released in the background. */
@Composable internal fun BurstCamera(torch: Boolean, multi: Boolean = false, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val current by rememberUpdatedState(onCode)
    val view = remember {
        // Codes of the same frame beyond the first one (shelf check only).
        val others = ConcurrentLinkedQueue<String>()
        BarcodeView(context).apply {
            decoderFactory = if (multi) DecoderFactory { _ -> MultiQrDecoder(others) } else DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            decodeContinuous(object : BarcodeCallback {
                override fun barcodeResult(result: BarcodeResult) {
                    result.text?.let { current(it) }
                    while (true) { current(others.poll() ?: break) }
                }
                override fun possibleResultPoints(resultPoints: MutableList<ResultPoint>) {}
            })
        }
    }
    val lifecycle = (context as? LifecycleOwner)?.lifecycle
    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view.resume()
                Lifecycle.Event.ON_PAUSE -> view.pause()
                else -> Unit
            }
        }
        if (lifecycle != null) lifecycle.addObserver(observer) else view.resume()
        onDispose { lifecycle?.removeObserver(observer); view.pause() }
    }
    LaunchedEffect(torch) { runCatching { view.setTorch(torch) } }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
}

/**
 * 4.15 shelf check: reads every QR code of a frame, not only the first. The first goes the usual
 * way; the others wait in [others] and are handed over with it.
 */
private class MultiQrDecoder(private val others: ConcurrentLinkedQueue<String>) : Decoder(QRCodeReader()) {
    override fun decode(bitmap: BinaryBitmap): Result? = try {
        val all = QRCodeMultiReader().decodeMultiple(bitmap)
        all.drop(1).forEach { code -> code.text?.let { others.add(it) } }
        all.firstOrNull()
    } catch (e: Exception) { null }
}
