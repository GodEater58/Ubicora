package com.officinastock.app

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/*
 * 4.32: avvio animato con il simbolo D1 (tavola «Avvio con D1»).
 * Android 12+ mostra prima la sua schermata con il solo colore Notte (values-v31/styles.xml),
 * poi questa schermata disegna: pianta e scansione, la U in un tratto, spessore, riflesso,
 * doppio anello radar, la frase parola per parola, barra e versione. Un tocco la salta.
 */
private val Notte=Color(0xFF0B1B2B)
private val Acqua=Color(0xFF5CC8BE)
private val Spessore=Color(0xFF155E63)
private val Lime=Color(0xFFC8FF3E)
private const val TOTAL=2200f
private const val FADE_FROM=1950f

private val Std=CubicBezierEasing(.4f,0f,.2f,1f)
private val Draw=CubicBezierEasing(.65f,0f,.25f,1f)
private val Settle=CubicBezierEasing(.2f,.8f,.2f,1f)
private val Snap=CubicBezierEasing(.3f,1.4f,.4f,1f)

/** Avanzamento 0..1 della fase [from,to] al tempo t (ms). */
internal fun phase(t:Float,from:Float,to:Float,easing:Easing=LinearEasing):Float=
    easing.transform(((t-from)/(to-from)).coerceIn(0f,1f))

/** La U nelle coordinate della tavola (viewBox 0..100). */
private fun uPath(dx:Float=0f,dy:Float=0f)=Path().apply {
    moveTo(31f+dx,27f+dy); lineTo(31f+dx,55f+dy)
    arcTo(androidx.compose.ui.geometry.Rect(31f+dx,36f+dy,69f+dx,74f+dy),180f,-180f,false)
    lineTo(69f+dx,27f+dy)
}

@Composable fun LaunchSplash(version:String,onDone:()->Unit) {
    val context=LocalContext.current
    val reduced=remember {
        Settings.Global.getFloat(context.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f
    }
    val clock=remember { Animatable(if(reduced) 1900f else 0f) }
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(Unit) {
        if(reduced) delay(700) else clock.animateTo(TOTAL,tween(TOTAL.toInt(),easing=LinearEasing))
        done()
    }
    val t=clock.value
    val front=remember { uPath() }
    val back=remember { uPath(4f,4f) }
    val frontLength=remember { PathMeasure().apply { setPath(front,false) }.length }

    Box(Modifier.fillMaxSize()
        .graphicsLayer { alpha=1f-phase(t,FADE_FROM,TOTAL,Std) }
        .background(Brush.radialGradient(listOf(Color(0xFF10263A),Notte,Color(0xFF08131D))))
        .pointerInput(Unit) { detectTapGestures { done() } }
        .semantics { contentDescription="Avvio" }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density=LocalDensity.current
            val centerY=maxHeight*0.45f
            // Punti della pianta, che sfumano dal centro.
            Canvas(Modifier.fillMaxSize()) {
                val a=phase(t,0f,160f)
                if(a<=0f) return@Canvas
                val step=18.dp.toPx(); val r=.9.dp.toPx(); val radius=230.dp.toPx()
                val c=Offset(size.width/2,centerY.toPx())
                var y=step/2
                while(y<size.height) {
                    var x=step/2
                    while(x<size.width) {
                        val k=1f-(Offset(x,y)-c).getDistance()/radius
                        if(k>0f) drawCircle(Acqua.copy(alpha=.22f*k*a),r,Offset(x,y))
                        x+=step
                    }
                    y+=step
                }
            }
            // Riquadro di 240 dp con il simbolo, come nella tavola.
            Box(Modifier.size(240.dp).offset(x=(maxWidth-240.dp)/2,y=centerY-120.dp)) {
                val k=with(density) { (160.dp/72f).toPx() }   // px per unità del viewBox 18..90
                fun DrawScope.inSymbol(block:DrawScope.()->Unit) {
                    // viewBox: 54 + 0.78·(u − (52, 52.5)), poi 18..90 su 160 dp a 40 dp dal bordo.
                    translate(40.dp.toPx()+k*(13.44f-18f),40.dp.toPx()+k*(13.05f-18f)) { scale(.78f*k,.78f*k,Offset.Zero) { block() } }
                }
                // Scansione lime.
                Canvas(Modifier.fillMaxSize()) {
                    val a=phase(t,40f,100f)*(1f-phase(t,360f,420f))
                    if(a<=0f) return@Canvas
                    val y=(18f+200f*phase(t,40f,420f,CubicBezierEasing(.45f,0f,.25f,1f))).dp.toPx()
                    drawRect(Lime.copy(alpha=.35f*a),Offset(16.dp.toPx(),y-1.5.dp.toPx()),Size(208.dp.toPx(),4.dp.toPx()))
                    drawRect(Lime.copy(alpha=a),Offset(16.dp.toPx(),y),Size(208.dp.toPx(),1.dp.toPx()))
                }
                // Spessore che si posa.
                Canvas(Modifier.fillMaxSize()) {
                    val p=phase(t,700f,940f,Settle)
                    if(p<=0f) return@Canvas
                    inSymbol { translate(-4f*(1f-p),-4f*(1f-p)) { drawPath(back,Spessore.copy(alpha=p),style=Stroke(13f)) } }
                }
                // La U in un tratto, con il riflesso che la attraversa.
                Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy=CompositingStrategy.Offscreen }) {
                    val p=phase(t,380f,760f,Draw)
                    if(p<=0f) return@Canvas
                    inSymbol {
                        val segment=Path()
                        PathMeasure().apply { setPath(front,false); getSegment(0f,frontLength*p,segment,true) }
                        drawPath(segment,Acqua,style=Stroke(13f))
                        val s=phase(t,900f,1180f,Std)
                        if(s>0f && s<1f) {
                            val x=10f-50f+170f*s
                            rotate(20f,Offset(x+5f,55f)) {
                                drawRect(Color.White.copy(alpha=.45f),Offset(x,10f),Size(10f,90f),blendMode=BlendMode.SrcAtop)
                            }
                        }
                    }
                }
                // Doppio anello radar.
                Canvas(Modifier.fillMaxSize()) {
                    val c=Offset(size.width/2,size.height/2); val r=62.dp.toPx()
                    val p1=phase(t,1000f,1450f,Settle); val p2=phase(t,1100f,1600f,Settle)
                    if(p1>0f && p1<1f) drawCircle(Lime.copy(alpha=.85f*(1f-p1)),r*(.55f+1.05f*p1),c,style=Stroke(1.6.dp.toPx()))
                    if(p2>0f && p2<1f) drawCircle(Lime.copy(alpha=.5f*(1f-p2)),r*(.55f+1.35f*p2),c,style=Stroke(1.dp.toPx()))
                }
            }
            // La frase, parola per parola; «subito.» per ultima.
            Column(Modifier.fillMaxWidth().offset(y=centerY+136.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Row { listOf("Il","pezzo","giusto,").forEachIndexed { i,w -> Word(w,phase(t,1000f+90f*i,1260f+90f*i,Settle),Color(0xFFE6F1F2)) } }
                Word("subito.",phase(t,1270f,1550f,Snap),Acqua,grow=true)
            }
            // Barra di caricamento e versione.
            Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom=56.dp)
                .graphicsLayer { alpha=phase(t,250f,500f); translationY=(1f-phase(t,250f,500f))*6.dp.toPx() },
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(96.dp,2.dp).background(Color(0xFF1B3446),RoundedCornerShape(1.dp))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(phase(t,350f,1700f,Std)).background(Acqua))
                }
                Text(version,color=Color(0xFF7F95A8),fontSize=12.sp,fontWeight=FontWeight.Medium,letterSpacing=2.sp)
            }
        }
    }
}

/** Una parola che sale da sotto una linea invisibile. */
@Composable private fun Word(text:String,progress:Float,color:Color,grow:Boolean=false) {
    Box(Modifier.padding(horizontal=3.dp).clipToBounds()) {
        Text(text,color=color,fontFamily=Display,fontWeight=FontWeight.SemiBold,fontSize=24.sp,lineHeight=34.sp,letterSpacing=(-0.3).sp,
            modifier=Modifier.graphicsLayer {
                translationY=(1f-progress)*size.height*1.1f
                if(grow) { val s=.9f+.1f*progress; scaleX=s; scaleY=s }
            })
    }
}
