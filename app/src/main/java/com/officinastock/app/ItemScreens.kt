package com.officinastock.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

// 4.15: moved out of Screens.kt without changes — pages of one article: new, details, movements, location.

/**
 * 4.7.1: article screens open as full pages (top bar, scrollable body, main action pinned at the
 * bottom) instead of small dialogs, so long forms and the keyboard have room on a phone.
 */
@Composable fun FullScreenPage(title:String,onClose:()->Unit,subtitle:String="",
    action:(@Composable RowScope.()->Unit)?=null,content:@Composable ColumnScope.()->Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest=onClose,
        properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize(),color=Ink) {
            Column(Modifier.fillMaxSize().imePadding()) {
                // 4.29 «Nucleo»: no grey bar; a round glass close button and the title in the display font, on the page background.
                Row(Modifier.fillMaxWidth().padding(start=14.dp,end=16.dp,top=12.dp,bottom=4.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Surface(onClick=onClose,shape=androidx.compose.foundation.shape.CircleShape,color=GlassFill,border=BorderStroke(1.dp,GlassEdge),
                        modifier=Modifier.size(48.dp)) {
                        Box(contentAlignment=Alignment.Center) { Icon(Icons.Outlined.Close,contentDescription="Chiudi",tint=TextPrimary) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(title,fontFamily=Display,fontWeight=FontWeight.SemiBold,fontSize=18.sp,lineHeight=22.sp,maxLines=2,overflow=TextOverflow.Ellipsis,color=TextPrimary)
                        if(subtitle.isNotBlank()) Text(subtitle,fontSize=12.sp,color=TextSecondary,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=14.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
                if(action!=null) Surface(color=Ink) {
                    Row(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=8.dp,bottom=14.dp),
                        horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically,content=action)
                }
            }
        }
    }
}

/** 4.21: where a new article goes, chosen in the last step: a structure (with shelf/position) or the map. */
data class NewItemPlace(val placementId: Long? = null, val level: Int? = null, val slot: Int? = null, val onMap: Boolean = false)

/**
 * 4.21: a new article in three steps: photo, what it is (with similar articles to copy from), how many
 * and where. Cost, supplier and delivery are folded away in the last step (they can also be added later).
 * Every field lives in [draft], kept by the ViewModel: a screen lock in the middle loses nothing.
 */
@Composable fun NewItemDialog(draft:NewItemDraft,onChange:(NewItemDraft)->Unit,onClose:()->Unit,allowed:List<String> = emptyList(),
        items:List<StockItem> = emptyList(),placements:List<Placement> = emptyList(),busy:Boolean=false,room:Pair<Float,Float>?=null,
        save:(String,String,Double,Double,String,String,String?,Double?,String,Int?,NewItemPlace)->Unit) {
    // A satellite with a department only sees its own categories (4.9).
    val categories=ArticleCodes.categoryPrefixes.keys.filter { allowed.isEmpty() || it in allowed }.ifEmpty { ArticleCodes.categoryPrefixes.keys.toList() }
    val d=draft.let { if(it.category in categories) it else it.copy(category=if("Ricambi" in categories) "Ricambi" else categories.first()) }
    fun set(next:NewItemDraft) = onChange(next)
    var pickPlace by remember { mutableStateOf(false) }
    val qtyValue=d.qty.replace(',','.').toDoubleOrNull()
    val minValue=d.min.replace(',','.').toDoubleOrNull()
    val nameOk=d.name.trim().length in 1..180 && d.note.length<=3000
    val numbersOk=d.unit.trim().length in 1..24 && d.supplier.length<=160 &&
        qtyValue?.let(StockRules::validQuantity)==true && minValue?.let(StockRules::validQuantity)==true &&
        (d.cost.isBlank()||d.cost.replace(',','.').toDoubleOrNull()?.let{it.isFinite()&&it>=0.0&&it<=100000000.0}==true) &&
        (d.lead.isBlank()||d.lead.toIntOrNull()?.let{it in 0..3650}==true)
    // Similar articles already in the warehouse: same words of the name (at least 3 letters typed).
    val similar=remember(d.name,items) {
        val words=d.name.trim().lowercase(Locale.ITALY).split(' ').filter { it.length>=3 }
        if(words.isEmpty()) emptyList() else items.filter { i -> words.any { w -> i.name.lowercase(Locale.ITALY).contains(w) } }.take(4)
    }
    fun copy(from:StockItem) = set(d.copy(copiedFrom=from.id,
        category=if(from.category in categories) from.category else d.category,
        unit=from.unit,min=amount(from.minimum),note=d.note.ifBlank { from.note },
        cost=from.unitCost?.let(::amount).orEmpty(),supplier=from.supplier,lead=from.leadDays?.toString().orEmpty(),
        place=from.placementId?.let { NewItemPlace(it,from.shelfLevel,from.shelfSlot) }))
    fun bump(delta:Double,value:String):String = amount(((value.replace(',','.').toDoubleOrNull() ?: 0.0)+delta).coerceAtLeast(0.0))
    FullScreenPage("Nuovo articolo",onClose=onClose,subtitle="Passo ${d.step} di 3 · "+when(d.step){1->"foto";2->"cos'è";else->"quanti e dove"},action={
        OutlinedButton(onClick={ if(d.step==1) onClose() else set(d.copy(step=d.step-1)) },modifier=Modifier.weight(1f)){Text(if(d.step==1)"Annulla" else "Indietro")}
        when(d.step) {
            1 -> Button(onClick={set(d.copy(step=2))},modifier=Modifier.weight(1f)){Text(if(d.photoUri==null)"Salta la foto" else "Avanti")}
            2 -> Button(onClick={set(d.copy(step=3))},enabled=nameOk,modifier=Modifier.weight(1f)){Text("Avanti")}
            else -> Button(onClick={save(d.name,d.category,qtyValue!!,minValue!!,d.unit,d.note,d.photoUri,
                d.cost.takeIf{it.isNotBlank()}?.replace(',','.')?.toDouble(),d.supplier,d.lead.takeIf{it.isNotBlank()}?.toInt(),d.place ?: NewItemPlace())},
                enabled=nameOk&&numbersOk&&!busy,modifier=Modifier.weight(1f)){Text("Salva")}
        }
    }) {
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                (1..3).forEach { n -> Surface(color=if(n<=d.step) Mint else Surface2,shape=RoundedCornerShape(2.dp),
                    modifier=Modifier.weight(1f).height(4.dp)) {} }
            }
            when(d.step) {
                1 -> {
                    Text("Fotografa l'articolo",fontWeight=FontWeight.SemiBold,fontSize=17.sp)
                    Text("Quello che sta nel riquadro è la foto della scheda. Puoi anche saltarla e aggiungerla dopo.",
                        fontSize=12.sp,color=TextSecondary)
                    ArticlePhotoField(savedPhoto=null,selectedUri=d.photoUri,onSelected={set(d.copy(photoUri=it))},onApply=null,onRemoveSaved=null)
                }
                2 -> {
                    Text("Cos'è?",fontWeight=FontWeight.SemiBold,fontSize=17.sp)
                    Input(d.name,{set(d.copy(name=it))},"Nome articolo")
                    Text("Codice ${ArticleCodes.prefix(d.category)}-······ · automatico",fontSize=12.sp,color=TextSecondary)
                    if(similar.isNotEmpty()) {
                        Text("Simili già in magazzino: tocca per copiare i dati",fontSize=12.sp,color=TextSecondary)
                        Surface(color=PanelBg,shape=RoundedCornerShape(12.dp)) { Column {
                            similar.forEach { s ->
                                Row(Modifier.fillMaxWidth().clickable{copy(s)}.padding(horizontal=12.dp,vertical=10.dp),
                                    verticalAlignment=Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(s.name,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        Text("${s.sku} · ${s.category}",fontSize=11.sp,color=TextSecondary)
                                    }
                                    if(d.copiedFrom==s.id) Text("copiato",fontSize=11.sp,color=Mint)
                                    else Icon(Icons.Outlined.ContentCopy,"Copia i dati",tint=TextSecondary,modifier=Modifier.size(18.dp))
                                }
                            }
                        } }
                    }
                    Text(if(allowed.isEmpty()) "Categoria" else "Categoria del tuo reparto",color=TextSecondary,fontSize=12.sp)
                    Column { categories.chunked(3).forEach { group->
                        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            group.forEach { cat ->
                                FilterChip(selected=d.category==cat,onClick={set(d.copy(category=cat,unit=MeasureUnits.afterCategoryChange(cat,d.unit)))},label={Text(cat,fontSize=10.sp)})
                            }
                        }
                    } }
                    Input(d.note,{set(d.copy(note=it))},"Descrizione (facoltativa)")
                }
                else -> {
                    Text("Quanti e dove?",fontWeight=FontWeight.SemiBold,fontSize=17.sp)
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) { Text("Quantità · ${d.unit}",fontSize=12.sp,color=TextSecondary)
                            Stepper(d.qty,{set(d.copy(qty=it))},onMinus={set(d.copy(qty=bump(-1.0,d.qty)))},onPlus={set(d.copy(qty=bump(1.0,d.qty)))}) }
                        Column(Modifier.weight(1f)) { Text("Scorta minima",fontSize=12.sp,color=TextSecondary)
                            Stepper(d.min,{set(d.copy(min=it))},onMinus={set(d.copy(min=bump(-1.0,d.min)))},onPlus={set(d.copy(min=bump(1.0,d.min)))}) }
                    }
                    UnitPicker(d.unit,d.category,{set(d.copy(unit=it))})
                    Text("Dove lo metti",fontSize=12.sp,color=TextSecondary)
                    val chosen=d.place
                    // 4.25 «Vetrina»: the plan of the site beside the choice, with the chosen structure lit; it opens the choice too.
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(room!=null && placements.isNotEmpty()) MiniPlan(room.first,room.second,placements,chosen?.placementId,
                        Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel="Scegli l'ubicazione") { pickPlace=true })
                    OutlinedButton(onClick={pickPlace=true},modifier=Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Place,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(8.dp))
                        Text(when {
                            chosen==null || (chosen.placementId==null && !chosen.onMap) -> "Scegli l'ubicazione (facoltativa)"
                            chosen.onMap -> "Sulla mappa, dopo il salvataggio"
                            else -> placements.firstOrNull { it.id==chosen.placementId }?.let { p ->
                                p.label+listOfNotNull(chosen.level?.let{"R$it"},chosen.slot?.let{"P$it"}).joinToString(" ").let { if(it.isEmpty()) "" else " · $it" }
                            } ?: "Scegli l'ubicazione (facoltativa)"
                        },maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                    }
                    TextButton(onClick={set(d.copy(moreDetails=!d.moreDetails))},modifier=Modifier.fillMaxWidth()) {
                        Text("Costo, fornitore e consegna (facoltativi)",modifier=Modifier.weight(1f),color=TextSecondary)
                        Icon(if(d.moreDetails) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null,tint=TextSecondary)
                    }
                    if(d.moreDetails) {
                        Input(d.cost,{set(d.copy(cost=it))},"Costo unitario (€)",number=true)
                        Input(d.supplier,{set(d.copy(supplier=it))},"Fornitore")
                        Input(d.lead,{set(d.copy(lead=it))},"Giorni di consegna",number=true)
                    }
                }
            }
    }
    if(pickPlace) {
        // The picker works on an article: a placeholder with the place chosen so far.
        val draftItem=StockItem(0,0,"",d.name,d.category,0.0,0.0,d.unit,d.place?.placementId,"",shelfLevel=d.place?.level,shelfSlot=d.place?.slot)
        LocationPickerDialog(draftItem,placements,onMap={set(d.copy(place=NewItemPlace(onMap=true)));pickPlace=false},onClose={pickPlace=false}) { placementId,level,slot ->
            set(d.copy(place=NewItemPlace(placementId,level,slot)));pickPlace=false
        }
    }
}

/** 4.21: a number with − and + beside it, still typed by hand when needed. */
@Composable private fun Stepper(value:String,onChange:(String)->Unit,onMinus:()->Unit,onPlus:()->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        FilledTonalIconButton(onClick=onMinus) { Icon(Icons.Outlined.Remove,"Meno") }
        OutlinedTextField(value,onChange,singleLine=true,modifier=Modifier.weight(1f),
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
            textStyle=LocalTextStyle.current.copy(textAlign=androidx.compose.ui.text.style.TextAlign.Center))
        FilledTonalIconButton(onClick=onPlus) { Icon(Icons.Outlined.Add,"Più") }
    }
}

/** Gestione anagrafica: la quantità si modifica solo tramite Carico/Prelievo tracciato. */
@Composable
private fun EditItemDetailsDialog(
    item: StockItem,
    onClose: () -> Unit,
    review: Boolean = false,
    allowed: List<String> = emptyList(),
    sentBack: String? = null,
    onSave: (String,String,String,Double,String,String,Double?,String,Int?) -> Unit
) {
    // 4.21: the code can change too; review = a maintainer's change, applied after the central validates it.
    var sku by remember(item.id) { mutableStateOf(item.sku) }
    var name by remember(item.id) { mutableStateOf(item.name) }
    var category by remember(item.id) { mutableStateOf(item.category) }
    var minimum by remember(item.id) { mutableStateOf(item.minimum.toString()) }
    var unit by remember(item.id) { mutableStateOf(item.unit) }
    var note by remember(item.id) { mutableStateOf(item.note) }
    var cost by remember(item.id) { mutableStateOf(item.unitCost?.toString().orEmpty()) }
    var supplier by remember(item.id) { mutableStateOf(item.supplier) }
    var lead by remember(item.id) { mutableStateOf(item.leadDays?.toString().orEmpty()) }
    val parsedMinimum=minimum.replace(',','.').toDoubleOrNull()
    val parsedCost=cost.takeIf { it.isNotBlank() }?.replace(',','.')?.toDoubleOrNull()
    val parsedDays=lead.takeIf { it.isNotBlank() }?.toIntOrNull()
    val valid=sku.trim().length in 1..40 && name.trim().length in 1..180 && unit.trim().length in 1..24 &&
        note.length<=3000 && supplier.length<=160 &&
        parsedMinimum?.let(StockRules::validQuantity)==true &&
        (cost.isBlank() || parsedCost?.let { it.isFinite() && it>=0.0 && it<=100000000.0 }==true) &&
        (lead.isBlank() || parsedDays?.let { it in 0..3650 }==true)
    FullScreenPage("Modifica articolo",onClose=onClose,subtitle=item.name,action={
        OutlinedButton(onClick=onClose,modifier=Modifier.weight(1f)){Text("Annulla")}
        Button(onClick={onSave(sku.trim(),name,category,parsedMinimum!!,unit,note,parsedCost,supplier,parsedDays)},
            enabled=valid,modifier=Modifier.weight(1f)){Text(if(review)"Invia al centrale" else "Salva modifiche")}
    }) {
            if(sentBack!=null) Surface(color=Danger.copy(alpha=.10f),shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth()) {
                Text("Il centrale ha rimandato indietro la modifica: $sentBack",Modifier.padding(10.dp),fontSize=13.sp)
            }
            if(review) Text("Sei un manutentore: la modifica va al telefono centrale e la scheda cambia quando la valida.",
                color=Sky,fontSize=12.sp)
            Text("Giacenza e movimenti restano invariati.",color=TextSecondary,fontSize=12.sp)
            Input(sku,{sku=it},"Codice articolo")
            if(sku.trim()!=item.sku) Text("Cambiando il codice va ristampata l'etichetta QR: quella vecchia non sarà più riconosciuta.",
                fontSize=11.sp,color=Amber)
            Input(name,{name=it},"Nome articolo")
            Text("Categoria",color=TextSecondary,fontSize=12.sp)
            ArticleCodes.categoryPrefixes.keys.filter { allowed.isEmpty() || it in allowed || it==item.category }.chunked(3).forEach { group ->
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    group.forEach { cat -> FilterChip(selected=category==cat,onClick={category=cat},
                        label={Text(cat,fontSize=10.sp)}) }
                }
            }
            Input(minimum,{minimum=it},"Scorta minima",number=true)
            UnitPicker(unit,category,{unit=it})
            if(unit!=item.unit) Text("L'unità si può cambiare solo con giacenza zero e senza operazioni aperte.",fontSize=11.sp,color=Amber)
            Input(note,{note=it},"Descrizione")
            Input(cost,{cost=it},"Costo unitario EUR",number=true)
            Input(supplier,{supplier=it},"Fornitore")
            Input(lead,{lead=it},"Giorni di consegna",number=true)
    }
}

@Composable fun ItemDialog(item:StockItem,placements:List<Placement>,model:StockViewModel,onDismiss:()->Unit) {
    // 4.19.3: picking is what people do most, so it is the default.
    var action by remember(item.id) {mutableStateOf("prelievo")}
    var quantity by remember(item.id){mutableStateOf("1")}
    var note by remember(item.id){mutableStateOf("")}
    var showNote by remember(item.id){mutableStateOf(false)}
    var borrower by remember(item.id){mutableStateOf("")}
    var pickingLocation by remember { mutableStateOf(false) }
    var showQrLabel by remember(item.id) { mutableStateOf(false) }
    var editPurchase by remember(item.id) { mutableStateOf(false) }
    var editDetails by remember(item.id) { mutableStateOf(false) }
    var askDeleteItem by remember(item.id) { mutableStateOf(false) }
    val itemEdits=model.ui.team.edits.filter { it.itemId==item.id }
    val canConfirm=quantity.replace(',','.').toDoubleOrNull()?.let{it.isFinite() && (if(action=="rettifica") it>=0.0 && it!=item.quantity else it>0.0)}==true&&(action!="prestito"||borrower.isNotBlank())&&(action!="rettifica"||note.trim().length in 3..250)
    FullScreenPage(item.name,onClose=onDismiss,action={
        Button(onClick={
            if(model.ui.busy) return@Button   // 4.31: a refused action must not close the dialog and lose the quantity
            val q=quantity.replace(',','.').toDouble()
            if(action=="prestito") model.lend(item.id,borrower,q)
            else if(action=="rettifica") model.reconcileQuantity(item.id,q,note)
            else model.movement(item.id,if(action=="carico")q else -q,note)
            onDismiss()
        },enabled=canConfirm && !model.ui.busy,shape=RoundedCornerShape(29.dp),
            colors=ButtonDefaults.buttonColors(containerColor=Mint,contentColor=OnMint,
                disabledContainerColor=Hairline.copy(alpha=.12f),disabledContentColor=TextSecondary),
            modifier=Modifier.fillMaxWidth().height(58.dp)){
            // 4.24 «Vetrina»: the button says what it does, with the quantity.
            val q="${quantity.ifBlank{"0"}} ${item.unit}"
            Text(if(model.ui.busy) "Attendi…" else when(action){ "carico"->"Carica $q"; "prestito"->"Presta $q"; "rettifica"->"Conferma la giacenza"; else->"Preleva $q" },
                fontFamily=Body,fontSize=17.sp,fontWeight=FontWeight.Bold)
        }
    }) {
            // Nucleo card: photo hero, chips, stock, place, movement, then the article tools in one grouped list.
            if(item.photoFile!=null) Box(Modifier.fillMaxWidth().aspectRatio(PhotoFiles.CARD_ASPECT).clip(RoundedCornerShape(28.dp))) {   // the frame card photos are shot in: no crop
                ArticleThumbnail(item.photoFile!!,Modifier.fillMaxSize(),edge=900)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ItemChip(item.sku,TextSecondary,Hairline.copy(alpha=.08f),Modifier.weight(1f,fill=false))
                ItemChip(item.category,Sky,Sky.copy(alpha=.14f),Modifier.weight(1f,fill=false))
            }
            if(item.note.isNotBlank()) Text(item.note,fontSize=14.sp,lineHeight=20.sp,color=TextSecondary)
            ItemStockCard(item)
            val location=placements.firstOrNull{it.id==item.placementId}
            // 4.26: the place in one card: tap it to change it, «Mappa» to see it on the plan.
            val placeShape=RoundedCornerShape(26.dp)
            // Only the tile and the name are the «change place» button, so TalkBack still reads «Mappa» on its own.
            Row(Modifier.fillMaxWidth().heightIn(min=72.dp).clip(placeShape).todayGlass(placeShape)
                .padding(end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min=72.dp).clickable(onClickLabel="Cambia ubicazione",role=Role.Button){pickingLocation=true}
                    .padding(start=12.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically) {
                ItemPlaceTile()
                Spacer(Modifier.width(14.dp))
                Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Place,contentDescription=null,tint=if(location==null) Amber else Sky,modifier=Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(Locations.describe(location,item),color=if(location==null) Amber else TextPrimary,fontWeight=FontWeight.Bold,
                        fontSize=15.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                }
                if(location!=null) TextButton(onClick={model.showItemOnMap(item.id);onDismiss()},modifier=Modifier.heightIn(min=48.dp),
                    colors=ButtonDefaults.textButtonColors(contentColor=Sky)) {
                    Text("Mappa",fontWeight=FontWeight.Bold)
                }
            }
            // 4.21: changes of this card asked by a maintainer: to validate here (central) or sent from here (satellite).
            val central=model.ui.team.role==TeamRole.CENTRAL
            itemEdits.forEach { e ->
                TeamEditCard(e,central,model.ui.busy,showItem=false,
                    onApprove={model.approveTeamEdit(e.uid)},onReject={model.rejectTeamEdit(e.uid,it)},
                    onRedo={editDetails=true},onDismiss={model.dismissTeamEdit(e.uid)})
            }
            // 4.24 «Vetrina»: the three everyday actions as an iOS-style segmented control.
            val segShape=RoundedCornerShape(18.dp)
            Row(Modifier.fillMaxWidth().todayGlass(segShape).padding(4.dp).selectableGroup()) {
                listOf("prelievo" to "Preleva","carico" to "Carica","prestito" to "Presta").filter{ !model.pickOnly || it.first!="carico" }.forEach { (key,label) ->
                    val on=action==key
                    // selectable + selectableGroup: TalkBack reads «Preleva, selezionato, 1 di 3».
                    Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(14.dp))
                        .background(if(on) Hairline.copy(alpha=.14f) else Color.Transparent)
                        .selectable(selected=on,role=Role.RadioButton,onClick={action=key}),contentAlignment=Alignment.Center) {
                        Text(label,fontSize=15.sp,fontWeight=if(on) FontWeight.Bold else FontWeight.SemiBold,
                            color=if(on) TextPrimary else TextSecondary)
                    }
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                // Exact decimals: 0,125 + 1 = 1,125 (no rounding); text that is not a number is left alone.
                val step={ d:Int -> quantity.replace(',','.').toBigDecimalOrNull()?.let { now ->
                    quantity=(now+d.toBigDecimal()).max(java.math.BigDecimal.ZERO).stripTrailingZeros().toPlainString().replace('.',',') } }
                ItemRoundButton(Icons.Outlined.Remove,"Uno in meno"){step(-1)}
                Box(Modifier.weight(1f)) { Input(quantity,{quantity=it},if(action=="rettifica")"Quantità contata" else "Quantità",number=true) }
                ItemRoundButton(Icons.Outlined.Add,"Uno in più"){step(1)}
            }
            if(action=="prestito") Input(borrower,{borrower=it},"Assegnato a")
            // 4.26: the reason is optional for a pick or a load, so it stays folded; a correction needs it.
            else if(action=="rettifica" || showNote || note.isNotBlank()) Input(note,{note=it},if(action=="rettifica") "Motivo della rettifica" else "Motivo / riferimento")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                if(action!="prestito" && action!="rettifica" && !showNote && note.isBlank())
                    TextButton(onClick={showNote=true},modifier=Modifier.heightIn(min=48.dp)) {
                        Text("+ Aggiungi un motivo",color=TextSecondary,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                    }
                if(!model.pickOnly) TextButton(onClick={action="rettifica"},modifier=Modifier.heightIn(min=48.dp)) {
                    Text(if(action=="rettifica") "Rettifica: scrivi quanti ne hai contati" else "Rettifica la giacenza",
                        color=if(action=="rettifica") Amber else TextSecondary,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                }
            }
            ArticlePhotoField(savedPhoto=item.photoFile,selectedUri=null,
                onSelected={ },onApply={uri->model.replaceItemPhoto(item.id,uri)},
                onRemoveSaved={model.removeItemPhoto(item.id)},busy=model.ui.busy,heroShown=item.photoFile!=null)
            Text("ARTICOLO",fontSize=12.sp,fontWeight=FontWeight.Bold,letterSpacing=.6.sp,color=TextSecondary,
                modifier=Modifier.padding(start=4.dp,top=6.dp))
            val listShape=RoundedCornerShape(22.dp)
            Column(Modifier.fillMaxWidth().clip(listShape).todayGlass(listShape)) {
                ItemListRow(Icons.Outlined.Edit,Mint,"Modifica scheda","nome, categoria, scorta minima"){editDetails=true}
                HorizontalDivider(color=GlassEdge)
                ItemListRow(Icons.Outlined.QrCode2,Sky,"Etichetta QR","visualizza o stampa"){showQrLabel=true}
                // 4.29.2: the NFC tag from the card too, not only from the long press on the list.
                val context=androidx.compose.ui.platform.LocalContext.current
                val hasNfc=remember{runCatching{android.nfc.NfcAdapter.getDefaultAdapter(context)!=null}.getOrDefault(false)}
                if(hasNfc) {
                    HorizontalDivider(color=GlassEdge)
                    ItemListRow(Icons.Outlined.Nfc,Sky,"Tag NFC","scrivi l'articolo su un tag"){model.requestNfcWrite(item.id)}
                }
                HorizontalDivider(color=GlassEdge)
                ItemListRow(Icons.Outlined.Analytics,Amber,"Costo e fornitore","tempi di riordino"){editPurchase=true}
                if(model.canDeleteItems) {
                    HorizontalDivider(color=GlassEdge)
                    ItemListRow(Icons.Outlined.DeleteOutline,Danger,"Elimina articolo",null,enabled=!model.ui.busy,danger=true){askDeleteItem=true}
                }
            }
    }
    if(askDeleteItem) AlertDialog(onDismissRequest={askDeleteItem=false},title={Text("Eliminare ${item.name}?")},
        text={Text("Cancella definitivamente l'articolo ${item.sku} con foto, movimenti e storico. " +
            (if(model.ui.team.role==TeamRole.CENTRAL) "Sparirà anche dai telefoni satellite alla prossima sincronizzazione. " else "") +
            "Non si può annullare.")},
        confirmButton={TextButton(onClick={askDeleteItem=false;model.deleteItem(item.id);onDismiss()}){Text("Elimina",color=Danger)}},
        dismissButton={TextButton(onClick={askDeleteItem=false}){Text("Annulla")}})
    if(showQrLabel) QrLabelDialog(item,onDismiss={showQrLabel=false})
    if(editDetails) {
        val review=model.editNeedsReview(item)
        EditItemDetailsDialog(item,onClose={editDetails=false},review=review,
            allowed=if(review) model.departmentCategories() else emptyList(),
            sentBack=itemEdits.lastOrNull { it.status=="rejected" }?.reason) { sku,name,category,min,unit,note,cost,supplier,days ->
            model.updateItemDetails(item.id,name,category,min,unit,note,cost,supplier,days,sku=sku)
            editDetails=false
        }
    }
    if(editPurchase) PurchasePlanningDialog(item,onClose={editPurchase=false}) { cost,supplier,lead ->
        model.updatePurchase(item.id,cost,supplier,lead)
        editPurchase=false
    }
    if(pickingLocation) LocationPickerDialog(item,placements,
        onMap={model.startLocationPick(listOf(item.id));pickingLocation=false;onDismiss()},
        onClose={pickingLocation=false}) { placementId,level,slot ->
        model.assignItem(item.id,placementId,level,slot);pickingLocation=false
    }
}

/** Tinted rounded label (SKU, category) of the article card. */
@Composable private fun ItemChip(text:String,color:Color,fill:Color,modifier:Modifier=Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(fill).padding(horizontal=10.dp,vertical=6.dp)) {
        Text(text,color=color,fontSize=12.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

/** Glass card with the quantity, its status against the minimum and the fill bar (scale = max of stock and 2x minimum). */
@Composable private fun ItemStockCard(item:StockItem) {
    val out=item.quantity<=0.0
    val statusColor=if(out) Danger else if(item.lowStock) Amber else Mint
    val status=when { out -> "Esaurito"; item.minimum<=0.0 -> "In giacenza"; item.quantity==item.minimum -> "Alla scorta minima"
        item.lowStock -> "Sotto la scorta minima"; else -> "Sopra la scorta minima" }
    val scaleMax=maxOf(item.quantity,item.minimum*2,1.0)
    val target=(item.quantity/scaleMax).coerceIn(0.0,1.0).toFloat()
    val tick=(item.minimum/scaleMax).coerceIn(0.0,1.0).toFloat()
    var shown by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) { shown=true }
    val fraction by androidx.compose.animation.core.animateFloatAsState(if(shown) target else 0f,
        androidx.compose.animation.core.tween(900),label="stockFill")
    val track=Hairline.copy(alpha=.10f)
    val shape=RoundedCornerShape(26.dp)
    Column(Modifier.fillMaxWidth().todayGlass(shape).padding(18.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("Disponibili",fontSize=13.sp,fontWeight=FontWeight.Bold,color=TextSecondary)
                Row(verticalAlignment=Alignment.Bottom) {
                    Text(amount(item.quantity),fontFamily=Display,fontWeight=FontWeight.Bold,fontSize=44.sp,lineHeight=48.sp,color=TextPrimary)
                    Text(" ${item.unit}",fontSize=16.sp,color=TextSecondary,modifier=Modifier.padding(bottom=7.dp))
                }
            }
            Text(status,fontSize=13.sp,fontWeight=FontWeight.Bold,color=statusColor,textAlign=androidx.compose.ui.text.style.TextAlign.End,
                modifier=Modifier.widthIn(max=140.dp).padding(start=8.dp))
        }
        Spacer(Modifier.height(10.dp))
        // Decorative: the status text above already says it.
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val h=10.dp.toPx(); val top=(size.height-h)/2
            val r=androidx.compose.ui.geometry.CornerRadius(h/2)
            drawRoundRect(track,androidx.compose.ui.geometry.Offset(0f,top),androidx.compose.ui.geometry.Size(size.width,h),r)
            val w=size.width*fraction
            if(w>0f) drawRoundRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(statusColor,statusColor.copy(alpha=.7f))),
                androidx.compose.ui.geometry.Offset(0f,top),androidx.compose.ui.geometry.Size(w,h),r)
            if(item.minimum>0.0) drawRect(Amber,androidx.compose.ui.geometry.Offset(size.width*tick-1.dp.toPx(),0f),
                androidx.compose.ui.geometry.Size(2.dp.toPx(),size.height))
        }
        Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.SpaceBetween) {
            Text("0",fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=TextSecondary)
            if(item.minimum>0.0) Text("min ${amount(item.minimum)}",fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=Amber)
            Text(amount(scaleMax),fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=TextSecondary)
        }
    }
}

/** Decorative mini plan: grey blocks and one glowing lime block (the real map is behind «Mappa»). */
@Composable private fun ItemPlaceTile() {
    Canvas(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF16181B))) {
        val u=size.width/64f
        val grey=Color(0xFF2E3238); val lime=Color(0xFFC8FF3E)
        fun block(x:Float,y:Float,w:Float,h:Float,c:Color) = drawRoundRect(c,androidx.compose.ui.geometry.Offset(x*u,y*u),
            androidx.compose.ui.geometry.Size(w*u,h*u),androidx.compose.ui.geometry.CornerRadius(3*u))
        block(8f,8f,14f,22f,grey); block(48f,8f,8f,40f,grey); block(8f,40f,34f,14f,grey)
        block(24f,4f,22f,30f,lime.copy(alpha=.22f)) // glow
        block(28f,8f,14f,22f,lime)
    }
}

/** 60dp round glass button of the quantity stepper. */
@Composable private fun ItemRoundButton(icon:androidx.compose.ui.graphics.vector.ImageVector,description:String,onClick:()->Unit) {
    Box(Modifier.size(60.dp).clip(CircleShape).todayGlass(CircleShape).clickable(role=Role.Button,onClick=onClick),
        contentAlignment=Alignment.Center) {
        Icon(icon,contentDescription=description,tint=TextPrimary,modifier=Modifier.size(24.dp))
    }
}

/** Row of the grouped article list: tinted icon square, title, optional subtitle, chevron (none for the destructive row). */
@Composable private fun ItemListRow(icon:androidx.compose.ui.graphics.vector.ImageVector,tint:Color,title:String,subtitle:String?,
        enabled:Boolean=true,danger:Boolean=false,onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clickable(enabled=enabled,role=Role.Button,onClick=onClick).padding(horizontal=16.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha=.15f)),contentAlignment=Alignment.Center) {
            Icon(icon,contentDescription=null,tint=tint,modifier=Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title,fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=if(danger) Danger else TextPrimary)
            if(subtitle!=null) Text(subtitle,fontSize=12.sp,color=TextSecondary)
        }
        if(!danger) Icon(Icons.Outlined.ChevronRight,contentDescription=null,tint=TextSecondary,modifier=Modifier.size(18.dp))
    }
}

/** Searchable list of storage structures, with optional shelf/position and a map shortcut. */
@Composable fun LocationPickerDialog(item:StockItem,placements:List<Placement>,onMap:()->Unit,onClose:()->Unit,
                                     onChoose:(Long?,Int?,Int?)->Unit) {
    var query by remember { mutableStateOf("") }
    var positionFor by remember { mutableStateOf<Placement?>(null) }
    val storage=placements.filter{it.holdsStock && (query.isBlank() || it.label.contains(query,true) || it.kind.contains(query,true))}
        .sortedBy{it.label.lowercase(Locale.ITALY)}
    AlertDialog(onDismissRequest=onClose,title={Text("Assegna ubicazione")},text={
        Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick=onMap,modifier=Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Map,null);Spacer(Modifier.width(8.dp));Text("Scegli sulla mappa")
            }
            if(placements.count{it.holdsStock}>6) Input(query,{query=it},"Cerca struttura")
            TextButton(onClick={onChoose(null,null,null)}){Text("Nessuna ubicazione")}
            storage.forEach { p ->
                TextButton(onClick={if(p.hasPositions) positionFor=p else onChoose(p.id,null,null)},modifier=Modifier.fillMaxWidth()) {
                    Text("${p.label} · ${p.kind}"+(if(p.hasPositions)" · ${p.levels}×${p.slots}" else ""),
                        fontWeight=if(p.id==item.placementId)FontWeight.Bold else FontWeight.Normal,modifier=Modifier.weight(1f))
                }
            }
            if(storage.isEmpty()) Text("Nessuna struttura trovata. Creala nella Mappa → Strutture.",fontSize=12.sp,color=TextSecondary)
        }
    },confirmButton={TextButton(onClick=onClose){Text("Chiudi")}})
    positionFor?.let { p -> PositionDialog(p,"Ripiano e posizione",onClose={positionFor=null},
        initialLevel=item.shelfLevel.takeIf{p.id==item.placementId},initialSlot=item.shelfSlot.takeIf{p.id==item.placementId}) { level,slot ->
        positionFor=null;onChoose(p.id,level,slot)
    } }
}
