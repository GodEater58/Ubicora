package com.officinastock.app

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

/** Dati persistiti in SQLite, stato effimero in Compose, operazioni fuori dal thread grafico. */
class StockViewModel(app: Application): AndroidViewModel(app) {
    private val db = StockDb.shared(app)
    private val operations = OperationsDb(db)
    private val enterprise = EnterpriseDb(db)
    private val planning = StockPlanningDb(db)
    private val trace = StockTraceDb(db)
    private val team = TeamSync(db)
    /** 4.9: automatic exchange with nearby phones (the central's own network). */
    val link = TeamLink(app.applicationContext, viewModelScope, team) { joined -> refreshAfterLink(joined) }
    var ui by mutableStateOf(StockUiState())
        private set
    private var operationalRowLimit=250
    private var backgroundGeneration=0L
    private var archiveAuthorization:Set<Long>?=null
    private var pendingCsvImport: Pair<Long,List<CsvImportRow>>? = null
    var pendingBackupPassword=""
    var pendingRestorePassword=""
    fun lockForBackground() { link.stop();nfcWritePayload=null;ui=ui.copy(burstMode=false,burstItemId=null,burstQty=1.0,scanSignal=null,teamQr=null,scanRequest=0,pickScanItemId=null,pickScanMissedId=null,nfcWrite=null,shelfCheck=null,shelfOpenId=null,mapFindItemId=null,pendingCode=null);clearMapHistory();pendingWalls.clear();ui=ui.copy(locationPickItemIds=null,mapFocusPlacementId=null);backgroundGeneration++;archiveAuthorization=null;pendingCsvImport=null;pendingBackupPassword="";pendingRestorePassword="";ui=ui.copy(sessionLocked=true,createdItemId=null,scannedItemId=null,csvPreviewCount=null) }

    private var pendingNewItem: Long? = null
    fun acknowledgeNewItem() { ui = ui.copy(createdItemId = null) }
    fun acknowledgeScannedItem() { ui = ui.copy(scannedItemId = null) }
    /** Navigation from dashboards: same detail handoff used by the QR scanner. */
    fun openItemDetails(itemId: Long) {
        if(ui.items.any { it.id==itemId }) ui=ui.copy(scannedItemId=itemId,shelfOpenId=null,message=null)
    }
    /** Lookup locale. Nessuna movimentazione viene mai eseguita automaticamente da una scansione. */
    fun handleScannedCode(raw: String, fromCamera: Boolean = true) {
        TeamQr.parse(raw)?.let { invite ->
            // 4.31: an exported NFC/intent entry point would let any tag open the join flow; invites need the camera.
            if(!fromCamera) { ui=ui.copy(message="Gli inviti alla squadra si leggono solo con la fotocamera"); return }
            ui=if(ui.team.role!=TeamRole.NONE) ui.copy(message="Questo telefono è già collegato a una sincronizzazione",burstMode=false)
            else ui.copy(teamQr=invite,message=null,burstMode=false,burstItemId=null)
            return
        }
        val warehouse=ui.warehouse ?: return
        ui.pickScanItemId?.let { expected ->
            // 4.15 guided picking: only the label of the expected article confirms the withdrawal.
            ui=ui.copy(pickScanItemId=null,pickScanMissedId=expected)
            val read=readArticleLabel(raw)?.takeIf { it.warehouseId==null || it.warehouseId==warehouse.id }
                ?.let { t -> ArticleCodes.findBySku(ui.items,t.sku) }
            if(read?.id==expected) confirmPick(expected)
            else ui=ui.copy(message="Etichetta diversa: serve ${ui.items.firstOrNull { it.id==expected }?.name ?: "l'articolo della lista"}.")
            return
        }
        ui.shelfCheck?.let { check -> handleShelfScan(raw,warehouse,check); return }
        if(ui.burstMode) { handleBurstScan(raw,warehouse); return }
        readLocationLabel(raw)?.let { location ->
            // 4.20: a version 2 label names the structure by its team-wide id, valid on every phone and site.
            val here=placementOfLabel(location,warehouse)
            if(here==null) {
                siteOfLabel(location.warehouseId)?.let { site -> followLabelToSite(site,raw); return }
                ui=ui.copy(scannedItemId=null,message=if(location.warehouseId!=warehouse.id && location.uid==null)
                    "Questa etichetta appartiene a un altro magazzino. Cambia magazzino e riprova."
                    else "Struttura non trovata: potrebbe essere stata eliminata.")
                return
            }
            // 4.20: while choosing where to put an article, the label (or tag) of the shelf is the answer.
            if(ui.locationPickItemIds!=null) {
                if(!here.holdsStock) { ui=ui.copy(message="${here.kind}: scegli uno scaffale, armadio o area"); return }
                if(here.hasPositions) ui=ui.copy(shelfOpenId=here.id,scannedItemId=null,message=null)
                else completeLocationPick(here.id,null,null)
                return
            }
            // A door or a column holds nothing: it is shown on the map instead.
            ui=if(here.holdsStock) ui.copy(scannedItemId=null,shelfOpenId=here.id,message=null)
                else ui.copy(scannedItemId=null,mapFocusPlacementId=here.id,message=null)
            return
        }
        val target=readArticleLabel(raw)
        if(target == null) {
            ui=ui.copy(scannedItemId=null,message="Codice QR non riconosciuto. Usa un'etichetta Ubicora o Officina Stock.")
            return
        }
        siteOfLabel(target.warehouseId)?.let { site -> followLabelToSite(site,raw); return }
        if(target.warehouseId != null && target.warehouseId != warehouse.id) {
            ui=ui.copy(scannedItemId=null,message="Questa etichetta appartiene a un altro magazzino. Cambia magazzino e riprova.")
            return
        }
        val item=ArticleCodes.findBySku(ui.items,target.sku)
        ui=if(item!=null) ui.copy(scannedItemId=item.id,shelfOpenId=null,message=null)
        else ui.copy(scannedItemId=null,message="Articolo ${target.sku} non trovato in ${warehouse.name}.")
    }
    // ---- 4.10 scanner requests, burst picking, team QR ----
    fun requestScan() { ui=ui.copy(scanRequest=System.nanoTime()) }
    fun consumeScanRequest() { ui=ui.copy(scanRequest=0) }
    fun consumeTeamQr() { ui=ui.copy(teamQr=null) }
    /** Scanner closed without reading: a burst session ends there. */
    fun scanCancelled() { if(ui.burstMode) endBurst(); ui.pickScanItemId?.let { waiting -> ui=ui.copy(pickScanItemId=null,pickScanMissedId=waiting) } }
    fun startBurst() { if(!ui.busy) { ui=ui.copy(burstMode=true,burstItemId=null,burstQty=1.0,burstCount=0,scanSignal=null,shelfCheck=null,message=null); requestScan() } }
    fun endBurst() { ui=ui.copy(burstMode=false,burstItemId=null,burstQty=1.0,scanSignal=null) }
    fun burstSkip() { ui=ui.copy(burstItemId=null,burstQty=1.0); requestScan() }
    /** 4.15: the big +/- of the scanner screen, within what is on the shelf. */
    fun burstAdjust(up:Boolean) {
        val item=ui.items.firstOrNull { it.id==ui.burstItemId } ?: return
        ui=ui.copy(burstQty=if(up) BurstQty.more(ui.burstQty,item.quantity) else BurstQty.less(ui.burstQty))
    }
    fun consumeScanSignal(token:Long) { if(ui.scanSignal?.token==token) ui=ui.copy(scanSignal=null) }
    /** 4.15: the scanned tool leaves as a loan instead of a withdrawal; the session goes on. */
    fun burstLend(itemId:Long,quantity:Double,borrower:String) {
        if(!(quantity>0.0) || borrower.isBlank()) return
        execute(onSuccess={
            ui=ui.copy(burstItemId=null,burstQty=1.0,burstCount=ui.burstCount+1)
            if(ui.burstMode) requestScan()
        },light=true) { db.lend(itemId,borrower.trim(),quantity) }
    }
    fun burstPick(itemId:Long,quantity:Double) {
        if(!(quantity>0.0)) return
        // 4.15: a burst withdrawal can be undone like any other movement.
        val label=MovementUndo.label(-quantity,ui.items.firstOrNull { it.id==itemId })
        execute(onSuccess={
            ui=ui.copy(burstItemId=null,burstQty=1.0,burstCount=ui.burstCount+1,movementUndo=MovementUndo(itemId,-quantity,label,System.nanoTime()))
            if(ui.burstMode) requestScan()
        },light=true) {
            db.movement(itemId,-quantity,"Prelievo a raffica")
        }
    }
    // ---- 4.15 NFC tags ----
    /** Read by the NFC thread of the activity: the label to write on the next tag, or null. */
    @Volatile var nfcWritePayload:String?=null
        private set
    fun requestNfcWrite(itemId:Long) {
        val item=ui.items.firstOrNull { it.id==itemId } ?: return
        nfcWritePayload=ArticleCodes.payload(item.warehouseId,item.sku)
        ui=ui.copy(nfcWrite=item.name,message=null)
    }
    /** 4.20: the tag of a shelf: touching it opens the shelf seen from the front. */
    fun requestNfcWritePlacement(placementId:Long) {
        val p=ui.placements.firstOrNull { it.id==placementId } ?: return
        nfcWritePayload=ArticleCodes.locationPayload(p.warehouseId,p.id,p.uid)
        ui=ui.copy(nfcWrite=p.label.ifBlank { p.kind },message=null)
    }
    fun cancelNfcWrite() { nfcWritePayload=null; ui=ui.copy(nfcWrite=null) }
    /** 4.20: a tag touched with Ubicora closed opened the app: it is read after the PIN. */
    fun queueTagCode(text:String?) { ui=ui.copy(pendingCode=text?.takeIf { it.isNotBlank() }?.take(512) ?: "") }
    fun consumePendingCode() {
        val code=ui.pendingCode ?: return
        if(ui.profile==null || ui.sessionLocked || ui.warehouse==null || ui.busy) return
        ui=ui.copy(pendingCode=null)
        handleNfcText(code.ifBlank { null })
    }
    // ---- 4.20 shelf seen from the front, "dov'è" on the map ----
    fun openShelf(placementId:Long) { if(ui.placements.any { it.id==placementId && it.holdsStock }) ui=ui.copy(shelfOpenId=placementId,message=null) }
    fun closeShelf() { ui=ui.copy(shelfOpenId=null) }
    /** Shows on the map where an article is (or that it has no place yet). */
    fun showItemOnMap(itemId:Long) { if(ui.items.any { it.id==itemId }) ui=ui.copy(mapFindItemId=itemId,shelfOpenId=null,scannedItemId=null) }
    fun consumeMapFind() { ui=ui.copy(mapFindItemId=null) }
    fun nfcWritten(payload:String,failure:String?) {
        if(nfcWritePayload!=payload) return
        if(failure==null) { nfcWritePayload=null; ui=ui.copy(nfcWrite=null,scanSignal=ScanSignal(true,System.nanoTime()),message=null) }
        else ui=ui.copy(message=failure)   // the dialog stays: the tag can be touched again
    }
    /** A tag touched with the phone does what a scan of the same label does. */
    fun handleNfcText(text:String?) {
        if(ui.profile==null || ui.sessionLocked || ui.warehouse==null || ui.busy) return
        if(text==null) ui=ui.copy(message="Tag NFC vuoto o non di Ubicora. Per prepararlo: apri un articolo › «Tag NFC».")
        else handleScannedCode(text,fromCamera=false)
    }
    // ---- 4.15 shelf check ----
    fun startShelfCheck(placementId:Long?=null) { if(!ui.busy) ui=ui.copy(shelfCheck=ShelfCheck(placementId?.takeIf{id->ui.placements.any{it.id==id}}),burstMode=false,burstItemId=null,message=null) }
    fun endShelfCheck() { ui=ui.copy(shelfCheck=null,scanSignal=null) }
    private fun handleShelfScan(raw:String,warehouse:Warehouse,check:ShelfCheck) {
        readLocationLabel(raw)?.let { location ->
            val known=placementOfLabel(location,warehouse)
            ui=if(known!=null) ui.copy(shelfCheck=check.copy(placementId=known.id),message=null,scanSignal=ScanSignal(true,System.nanoTime()))
                else ui.copy(scanSignal=ScanSignal(false,System.nanoTime()))
            return
        }
        val item=readArticleLabel(raw)?.takeIf { it.warehouseId==null || it.warehouseId==warehouse.id }
            ?.let { t -> ArticleCodes.findBySku(ui.items,t.sku) }
        when {
            item==null -> ui=ui.copy(scanSignal=ScanSignal(false,System.nanoTime()))
            item.id in check.seen -> Unit   // already ticked: silence
            // The second tone tells that the piece is here but belongs somewhere else.
            else -> ui=ui.copy(shelfCheck=check.copy(seen=check.seen+item.id),
                scanSignal=ScanSignal(check.placementId==null || item.placementId==check.placementId,System.nanoTime()))
        }
    }
    // ---- 4.15 guided picking ----
    /** Adds one piece of the article to the list (again = one more). */
    fun addToPickList(itemId:Long) {
        if(ui.items.none { it.id==itemId }) return
        val lines=ui.pickList
        val known=lines.any { it.itemId==itemId }
        ui=ui.copy(message=null,pickList=if(known) lines.map { if(it.itemId!=itemId) it else if(it.done) PickLine(itemId,1.0) else it.copy(quantity=it.quantity+1,skipped=false) }
            else lines+PickLine(itemId,1.0))
    }
    fun removeFromPickList(itemId:Long) { ui=ui.copy(pickList=PickLists.finished(ui.pickList.filter { it.itemId!=itemId })) }
    fun clearPickList() { ui=ui.copy(pickList=emptyList(),pickScanItemId=null,pickScanMissedId=null) }
    fun openGuidedMap() { ui=ui.copy(guidedMapRequest=System.nanoTime()) }
    fun consumeGuidedMap() { if(ui.guidedMapRequest!=0L) ui=ui.copy(guidedMapRequest=0) }
    /** Opens the scanner: the withdrawal is confirmed only by the label of that article. */
    fun scanToConfirmPick(itemId:Long) { if(!ui.busy && ui.pickList.any { it.itemId==itemId && !it.done }) { ui=ui.copy(pickScanItemId=itemId,message=null); requestScan() } }
    /** "Later": the article goes to the end of the walk. */
    fun skipPick(itemId:Long) { ui=ui.copy(pickList=ui.pickList.map { if(it.itemId==itemId && !it.done) it.copy(skipped=true) else it }) }
    /** Withdraws what the list asks, or what is left on the shelf when there is less. */
    fun confirmPick(itemId:Long) {
        val line=ui.pickList.firstOrNull { it.itemId==itemId && !it.done } ?: return
        val item=ui.items.firstOrNull { it.id==itemId } ?: return
        val quantity=minOf(line.quantity,item.quantity)
        if(!(quantity>0.0)) { ui=ui.copy(message="${item.name}: a scaffale non ce n'è. Salta o togli dalla lista."); return }
        val label=MovementUndo.label(-quantity,item)
        val missing=StockRules.difference(line.quantity,quantity)
        execute(onSuccess={
            // The line stays as done (last in the list) until every article has been taken: the map shows where the walk has been.
            ui=ui.copy(pickList=PickLists.taken(ui.pickList,line,quantity),pickScanMissedId=null,
                message=if(missing>StockRules.QUANTITY_EPSILON) "${item.name}: presi ${amount(quantity)}, ne mancano ${amount(missing)}: restano in fondo alla lista" else ui.message,
                movementUndo=MovementUndo(itemId,-quantity,label,System.nanoTime()))
        },light=true) { db.movement(itemId,-quantity,"Prelievo guidato") }
    }
    private fun handleBurstScan(raw:String,warehouse:Warehouse) {
        val target=readArticleLabel(raw)
        val item=target?.takeIf { it.warehouseId==null || it.warehouseId==warehouse.id }
            ?.let { t -> ArticleCodes.findBySku(ui.items,t.sku) }
        val pending=ui.burstItemId
        when {
            item==null -> {
                // Not an article of this warehouse: say so and keep scanning.
                ui=ui.copy(message="Prelievo a raffica: inquadra l'etichetta di un articolo di ${warehouse.name}",scanSignal=ScanSignal(false,System.nanoTime()))
                requestScan()
            }
            pending==null -> ui=ui.copy(burstItemId=item.id,burstQty=BurstQty.initial(item.quantity),message=null,scanSignal=ScanSignal(item.quantity>0.0,System.nanoTime()))
            // 4.15: the same label again adds one; at the shelf limit the reading is refused.
            pending==item.id -> {
                val next=BurstQty.more(ui.burstQty,item.quantity)
                ui=ui.copy(burstQty=next,message=null,scanSignal=ScanSignal(next>ui.burstQty,System.nanoTime()))
            }
            // Another label while one waits for confirmation is ignored: nearby labels must not replace it.
            else -> Unit
        }
    }
    /** Text of the articles to reorder, for WhatsApp or email. */
    fun reorderText():String=ReorderList.text(ui.warehouse?.name ?: "Magazzino",ui.items)
    /** Central: QR that lets a new phone join without typing the password. */
    fun teamInvite():String? {
        val t=ui.team
        if(t.role!=TeamRole.CENTRAL) return null
        // 4.11: a one-time code valid 10 minutes, never the team password itself.
        val code=runCatching { team.createInvite() }.getOrNull() ?: return null
        return TeamQr.encode(code,t.peers.map { it.letter },ui.warehouse?.name ?: "")
    }

    /**
     * 4.10.2: after a carico/prelievo/prestito only what a movement can change is read again
     * (articles, movements, loans, statistics, sync counter), not the whole archive: faster on
     * large warehouses. Anything unexpected falls back to the full reload.
     */
    private suspend fun reloadStock(error:String?,generation:Long) {
        val profile=ui.profile; val warehouse=ui.warehouse
        if(profile==null || warehouse==null || generation!=backgroundGeneration) { reloadAfterSelection(error,generation);return }
        val business=ui.businessMode
        val fresh=withContext(Dispatchers.IO) {
            val now=System.currentTimeMillis(); val day=86_400_000L
            StockRefresh(db.items(warehouse.id),db.movements(warehouse.id),db.activeLoans(warehouse.id),
                ManagerSnapshot(db.dailyActivity(warehouse.id,now-90*day),db.usageSummary(warehouse.id,now)),
                planning.reservedByItem(warehouse.id),db.placementActivity(warehouse.id,now-30*day),team.status(),
                if(business) listOf(7,30,90).associateWith{OperationalAnalytics(db).report(warehouse.id,it,now)} else emptyMap())
        }
        if(ui.warehouse?.id!=warehouse.id || generation!=backgroundGeneration) { reloadAfterSelection(error,generation);return }
        ui=ui.copy(items=fresh.items,movements=fresh.movements,loans=fresh.loans,manager=fresh.manager,
            reservedByItem=fresh.reserved,placementActivity=fresh.activity,team=fresh.team,
            operationalReports=if(business) fresh.reports else ui.operationalReports,
            burstItemId=ui.burstItemId?.takeIf{id->fresh.items.any{it.id==id}},message=error)
    }
    private class StockRefresh(val items:List<StockItem>,val movements:List<Movement>,val loans:List<Loan>,val manager:ManagerSnapshot,
        val reserved:Map<Long,Double>,val activity:Map<Long,Int>,val team:TeamSyncStatus,val reports:Map<Int,OperationalReport>)

    /**
     * 4.24.1: a tap while another operation runs (a sync, a reload) is not carried out; until now it was dropped
     * without a word, and someone could believe a withdrawal was recorded. Now the phone says so.
     */
    private fun refusedWhileBusy(): Boolean {
        if(!ui.busy) return false
        android.widget.Toast.makeText(getApplication(),"Operazione in corso: non registrato, riprova tra un momento",android.widget.Toast.LENGTH_SHORT).show()
        return true
    }
    private fun execute(onSuccess: (() -> Unit)? = null, light: Boolean = false, action: () -> Unit) {
        if(refusedWhileBusy()) return
        val generation=backgroundGeneration
        ui=ui.copy(busy=true, message=null)
        viewModelScope.launch {
            try {
                val failure=withContext(Dispatchers.IO) {
                    try { action(); null } catch(e:CancellationException) { throw e }
                    catch(e:Exception) { (e.message ?: "Operazione non riuscita").substringBefore(" (code ") }
                }
                if(light) reloadStock(failure,generation) else reloadAfterSelection(failure,generation)
                if(failure==null && generation==backgroundGeneration) onSuccess?.invoke()
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { ui=ui.copy(message="Archivio non disponibile: ${e.message}") }
            finally { ui=ui.copy(busy=false); drainWalls() }
        }
    }
    private suspend fun reload(error: String? = null) {
        val id=ui.profile?.id;val warehouseId=ui.warehouse?.id
        val snapshot=withContext(Dispatchers.IO) {
            val profiles=db.profiles()
            val profile=profiles.firstOrNull{it.id==id}
            val warehouses=profile?.let{db.warehouses(it.id)} ?: emptyList()
            val warehouse=warehouses.firstOrNull{it.id==warehouseId}
            StockUiState(profiles,profile,warehouses,warehouse,
                warehouse?.let { db.items(it.id) } ?: emptyList(),
                warehouse?.let { db.placements(it.id) } ?: emptyList(),
                warehouse?.let { db.walls(it.id) } ?: emptyList(),
                warehouse?.let { db.movements(it.id) } ?: emptyList(),
                warehouse?.let { db.activeLoans(it.id) } ?: emptyList(),
                warehouse?.let {
                    val now=System.currentTimeMillis()
                    val day=86_400_000L
                    ManagerSnapshot(db.dailyActivity(it.id,now-90*day),db.usageSummary(it.id,now))
                } ?: ManagerSnapshot(),
                demoCount=warehouse?.let {db.demoAssetCount(it.id)} ?: 0,
                oldMovements=warehouse?.let {db.oldMovements(it.id,oldMovementsBefore())} ?: 0,
                createdItemId=if (error==null) pendingNewItem else null,
                busy=true,message=error).copy(
                    orders=warehouse?.let {operations.orders(it.id,operationalRowLimit)} ?: emptyList(),
                    stockCounts=warehouse?.let {operations.counts(it.id,operationalRowLimit)} ?: emptyList(),
                    stockTransfers=warehouse?.let {operations.transfers(it.id,operationalRowLimit)} ?: emptyList(),
                    maintenanceWork=warehouse?.let {operations.maintenance(it.id,operationalRowLimit)} ?: emptyList(),
                    operationsEvents=warehouse?.let {operations.events(it.id,operationalRowLimit)} ?: emptyList(),
                    businessMode=profile?.let {operations.businessMode(it.id)} ?: false,
                    monthlyBudget=profile?.let {operations.monthlyBudget(it.id)},
                    costCenters=profile?.let {enterprise.centers(it.id)} ?: emptyList(),
                    businessSuppliers=profile?.let {enterprise.suppliers(it.id)} ?: emptyList(),
                    businessAssets=warehouse?.let {enterprise.assets(it.id)} ?: emptyList(),
                    staffDirectory=profile?.let {enterprise.staffDirectory(it.id)} ?: emptyList(),
                    unsentCatalogEvents=profile?.let {enterprise.pendingEventCount(it.id)} ?: 0,
                    reservations=warehouse?.let {planning.reservations(it.id,operationalRowLimit)} ?: emptyList(),
                    stockLots=warehouse?.let {trace.lots(it.id,operationalRowLimit)} ?: emptyList(),
                    stockSerials=warehouse?.let {trace.serials(it.id,operationalRowLimit)} ?: emptyList(),
                    operationsLimit=operationalRowLimit,
                    reservedByItem=warehouse?.let {planning.reservedByItem(it.id)} ?: emptyMap(),
                    placementActivity=warehouse?.let {db.placementActivity(it.id,System.currentTimeMillis()-30*86_400_000L)} ?: emptyMap(),
                    team=team.status(),
                    operationalReports=warehouse?.takeIf{profile!=null && operations.businessMode(profile.id)}?.let {w->
                        val now=System.currentTimeMillis()
                        listOf(7,30,90).associateWith{OperationalAnalytics(db).report(w.id,it,now)}
                    } ?: emptyMap()
                )
        }
        ui=snapshot.copy(initialized=true,sessionLocked=ui.sessionLocked,mapFocusPlacementId=ui.mapFocusPlacementId,
            // 4.10.2: a reload must not end burst picking or drop a pending scanner/QR request.
            burstMode=ui.burstMode && snapshot.warehouse?.id==ui.warehouse?.id,burstCount=ui.burstCount,burstQty=ui.burstQty,scanSignal=ui.scanSignal,
            // 4.31: a list left with only done rows (its open ones deleted) closes instead of showing ghost rows.
            pickList=if(snapshot.warehouse?.id==ui.warehouse?.id) PickLists.finished(ui.pickList.filter{l->snapshot.items.any{it.id==l.itemId}}) else emptyList(),
            pickScanItemId=ui.pickScanItemId,pickScanMissedId=ui.pickScanMissedId,nfcWrite=ui.nfcWrite,siteHits=ui.siteHits,
            shelfCheck=ui.shelfCheck?.takeIf{snapshot.warehouse?.id==ui.warehouse?.id},
            burstItemId=ui.burstItemId?.takeIf{id->snapshot.items.any{it.id==id}},
            scanRequest=ui.scanRequest,teamQr=ui.teamQr,pendingCode=ui.pendingCode,mapFindItemId=ui.mapFindItemId,
            shelfOpenId=ui.shelfOpenId?.takeIf{id->snapshot.placements.any{it.id==id}},
            locationPickItemIds=ui.locationPickItemIds?.takeIf{ids->snapshot.warehouse?.id==ui.warehouse?.id && ids.all{id->snapshot.items.any{it.id==id}}},
            mapUndoLabel=mapUndo.lastOrNull()?.label,mapRedoLabel=mapRedo.lastOrNull()?.label,
            // 4.24.1: a sync arriving meanwhile must not close the new article being filled in.
            newItem=ui.newItem?.takeIf{it.warehouseId==snapshot.warehouse?.id},scannedItemId=ui.scannedItemId)
        pendingNewItem = null
    }

    // ---- Map: targeted reload, undo/redo, focus, camera ----
    private val mapUndo=ArrayDeque<MapEdit>()
    private val mapRedo=ArrayDeque<MapEdit>()
    private val pendingWalls=ArrayDeque<Pair<Long,FloatArray>>()
    private fun clearMapHistory() { mapUndo.clear();mapRedo.clear();ui=ui.copy(mapUndoLabel=null,mapRedoLabel=null) }
    private val mapCameras=mutableMapOf<Long,Triple<Float,Float,Float>>()
    /** Zoom/pan survive tab switches; reset when the room is resized. */
    fun mapCamera(warehouseId:Long):Triple<Float,Float,Float> = mapCameras[warehouseId] ?: Triple(1f,0f,0f)
    fun saveMapCamera(warehouseId:Long,zoom:Float,panX:Float,panY:Float) { mapCameras[warehouseId]=Triple(zoom,panX,panY) }
    fun showOnMap(placementId:Long) { if(ui.placements.any{it.id==placementId}) ui=ui.copy(mapFocusPlacementId=placementId,scannedItemId=null,shelfOpenId=null) }
    fun acknowledgeMapFocus() { ui=ui.copy(mapFocusPlacementId=null) }
    fun startLocationPick(itemIds:List<Long>) {
        val ids=itemIds.filter{id->ui.items.any{it.id==id}}.distinct()
        // 4.20: the map is needed to choose, so a shelf open from the front gives way to it.
        if(ids.isNotEmpty()) ui=ui.copy(locationPickItemIds=ids,scannedItemId=null,shelfOpenId=null,message=null)
    }
    fun cancelLocationPick() { ui=ui.copy(locationPickItemIds=null) }
    fun completeLocationPick(placementId:Long,level:Int?,slot:Int?) {
        val ids=ui.locationPickItemIds ?: return
        if(refusedWhileBusy()) return
        ui=ui.copy(locationPickItemIds=null)
        assignItems(ids,placementId,level,slot)
    }

    /**
     * Map edits reload only rooms, structures, walls and items instead of the whole archive
     * (orders, analytics, lots…), so dragging and assigning stay fast with large inventories.
     */
    /** On a satellite the map belongs to the central phone: it arrives with each update. */
    private fun requireMapEditable() {
        val t=ui.team
        require(!(t.role==TeamRole.SATELLITE && t.covers(ui.warehouse?.id))) {
            "Su questo telefono (satellite ${t.letter}) la mappa si modifica solo dal telefono centrale"
        }
    }
    /** Satellite with a department: true when [category] is outside it (the central decides). */
    private fun outsideDepartment(category:String?):Boolean {
        val t=ui.team
        return t.role==TeamRole.SATELLITE && t.covers(ui.warehouse?.id) && category!=null && !TeamSync.allows(t.scope,category)
    }
    private fun department()=if(pickOnly) "solo prelievo" else ui.team.department.joinToString(", ")
    /** 4.20: false on a satellite, where the map comes from the central (same rule as [requireMapEditable]). */
    val mapEditable:Boolean get() { val t=ui.team; return !(t.role==TeamRole.SATELLITE && t.covers(ui.warehouse?.id)) }
    /** 4.19.2: a satellite that can only withdraw and lend here. */
    val pickOnly:Boolean get() { val t=ui.team; return t.role==TeamRole.SATELLITE && t.covers(ui.warehouse?.id) && (t.scope.isEmpty() || TeamSync.PICK_ONLY in t.scope) }
    /** Categories offered for a new article: the department on a satellite, otherwise all (empty). */
    fun departmentCategories():List<String> { val t=ui.team
        return if(t.role==TeamRole.SATELLITE && t.covers(ui.warehouse?.id)) t.department else emptyList() }
    private fun requireDepartment(itemIds:List<Long>,what:String) {
        val outside=ui.items.filter { it.id in itemIds && outsideDepartment(it.category) }
        require(outside.isEmpty()) { "${outside.first().name} non è del tuo reparto (${department()}): $what" }
    }
    private fun executeMap(record:Boolean=true,action:()->MapEdit?) = runMap(action) { edit ->
        if(record) { mapUndo.addLast(edit);while(mapUndo.size>50)mapUndo.removeFirst();mapRedo.clear() }
    }
    private fun runMap(action:()->MapEdit?,onSuccess:(MapEdit)->Unit) {
        if(refusedWhileBusy()) return
        val generation=backgroundGeneration
        val warehouseId=ui.warehouse?.id ?: return
        ui=ui.copy(busy=true,message=null)
        viewModelScope.launch {
            try {
                var failure:String?=null
                val edit=withContext(Dispatchers.IO) {
                    try { action() } catch(e:CancellationException) { throw e }
                    catch(e:Exception) { failure=(e.message ?: "Operazione non riuscita").substringBefore(" (code "); null }
                }
                if(edit!=null && generation==backgroundGeneration && ui.warehouse?.id==warehouseId) onSuccess(edit)
                reloadMap(failure)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { ui=ui.copy(message="Archivio non disponibile: ${e.message}") }
            finally {
                ui=ui.copy(busy=false,mapUndoLabel=mapUndo.lastOrNull()?.label,mapRedoLabel=mapRedo.lastOrNull()?.label)
                drainWalls()
            }
        }
    }
    private suspend fun reloadMap(error:String?) {
        val profileId=ui.profile?.id
        val warehouseId=ui.warehouse?.id
        if(profileId==null || warehouseId==null) { reload(error);return }
        val fresh=withContext(Dispatchers.IO) {
            val warehouses=db.warehouses(profileId)
            val warehouse=warehouses.firstOrNull{it.id==warehouseId}
            if(warehouse==null) null else listOf(warehouses,warehouse,db.items(warehouseId),db.placements(warehouseId),
                db.walls(warehouseId),db.placementActivity(warehouseId,System.currentTimeMillis()-30*86_400_000L),team.status())
        }
        if(fresh==null) { reload(error);return }
        @Suppress("UNCHECKED_CAST")
        ui=ui.copy(warehouses=fresh[0] as List<Warehouse>,warehouse=fresh[1] as Warehouse,items=fresh[2] as List<StockItem>,
            placements=fresh[3] as List<Placement>,walls=fresh[4] as List<Wall>,placementActivity=fresh[5] as Map<Long,Int>,
            team=fresh[6] as TeamSyncStatus,message=error)
    }
    // An edit leaves its stack only when the revert really runs; a double tap while saving does not
    // lose it. If the revert fails (e.g. the structure was deleted meanwhile) it is dropped on purpose.
    fun undoMap() {
        if(refusedWhileBusy()) return
        if(ui.warehouse==null) return   // 4.31: runMap would drop it without a site: keep the edit on its stack
        val edit=mapUndo.removeLastOrNull() ?: return
        runMap({edit.revert(db)}) { inverse -> mapRedo.addLast(inverse) }
    }
    fun redoMap() {
        if(refusedWhileBusy()) return
        if(ui.warehouse==null) return   // 4.31: same as undoMap
        val edit=mapRedo.removeLastOrNull() ?: return
        runMap({edit.revert(db)}) { inverse -> mapUndo.addLast(inverse) }
    }
    fun dismissMessage(){ui=ui.copy(message=null)}
    fun createProfile(name: String,pin: String) = execute {
        val id=db.createProfile(name,pin)
        // Il nuovo profilo è selezionato solo dopo la creazione completata.
        val selected=db.profiles().firstOrNull{it.id==id}
        if(selected!=null) pendingProfileId=id
    }
    private var pendingProfileId: Long? = null
    private var pendingWarehouseId: Long? = null
    // All operation/session fields must exist before the first coroutine starts.
    init {
        viewModelScope.launch(Dispatchers.IO) { runCatching { BackupArchive(app.applicationContext,db).removeLeftovers() } }
        refresh()
    }
    fun unlock(profile: Profile,pin: String) = execute {
        // 4.31: backups no longer carry the PIN: the first PIN typed on a restored profile becomes its new PIN.
        val archive=BackupArchive(getApplication(),db)
        if(archive.pinPending(profile.id)) require(archive.setRestoredPin(profile.id,pin)) { "PIN non impostato" }
        else require(db.authenticate(profile.id,pin)) { "PIN errato" }
        BiometricLogin.pinUsed(getApplication(),profile.id)   // 4.21.1: the fingerprint is good for 7 more days
        pendingProfileId=profile.id
    }
    /** 4.21.1: the fingerprint was verified by Android with the profile's Keystore key (see [BiometricLogin]). */
    fun unlockWithFingerprint(profile: Profile) = execute {
        require(db.profiles().any { it.id==profile.id }) { "Profilo inesistente" }
        require(BiometricLogin.pinStillFresh(getApplication(),profile.id)) { "Sono passati 7 giorni: accedi con il PIN" }
        pendingProfileId=profile.id
    }
    fun signOut() { if(!ui.busy) {clearMapHistory();archiveAuthorization=null;pendingCsvImport=null;ui=StockUiState(profiles=ui.profiles,initialized=true)} }
    fun leaveWarehouse() { if(!ui.busy) {clearMapHistory();pendingCsvImport=null;ui=ui.copy(warehouse=null,items=emptyList(),placements=emptyList(),walls=emptyList(),movements=emptyList(),loans=emptyList(),orders=emptyList(),stockCounts=emptyList(),stockTransfers=emptyList(),maintenanceWork=emptyList(),operationsEvents=emptyList(),csvPreviewCount=null)} }
    fun selectWarehouse(w: Warehouse) {
        if(ui.busy||ui.profile?.id!=w.profileId)return
        operationalRowLimit=250
        clearMapHistory()
        UiPrefs.rememberSite(w.profileId,w.id)
        ui=ui.copy(warehouse=w,siteHits=emptyList())
        execute {} // ricarica tutte le liste per il magazzino scelto
    }
    // ---- 4.17 company with several sites ----
    // 4.18: on a satellite the number of the site printed on the central's labels is translated to this phone's.
    private fun localSite(id:Long?):Long? = if(id==null) null else ui.team.labelIds[id] ?: id
    private fun readArticleLabel(raw:String) = ArticleCodes.parseScan(raw)?.let { it.copy(warehouseId=localSite(it.warehouseId)) }
    private fun readLocationLabel(raw:String) = ArticleCodes.parseLocationScan(raw)?.let { it.copy(warehouseId=localSite(it.warehouseId) ?: it.warehouseId) }
    /**
     * 4.20: the structure of the open site a label points to. A version 1 label is accepted only for its own
     * site (its number is local to the phone that printed it); a version 2 one wherever its id is found.
     */
    private fun placementOfLabel(location:ArticleCodes.LocationTarget,warehouse:Warehouse):Placement? =
        if(location.uid==null && location.warehouseId!=warehouse.id) null else ArticleCodes.resolve(location,ui.placements)
    /** 4.19: moves pieces of an article to another site of the company. */
    fun transferToSite(itemId:Long,site:Warehouse,quantity:Double) {
        val t=ui.team
        // A satellite never creates the article in the other site: two phones doing it offline would collide on the central.
        val satellite=t.role==TeamRole.SATELLITE && (t.covers(ui.warehouse?.id) || t.covers(site.id))
        execute {
            // 4.19.2: on a satellite both sites must be in the team, or the central would see only half of the transfer.
            require(!satellite || (t.covers(ui.warehouse?.id) && t.covers(site.id))) { "Da questo telefono si sposta solo tra le sedi della squadra" }
            // 4.31: a transfer loads the other site: same rule as a load (also refuses pick-only phones).
            requireDepartment(listOf(itemId),"lo sposta il telefono centrale")
            db.transferToSite(itemId,site.id,quantity,createMissing=!satellite)
        }
    }
    fun setTeamPickOnly(letter:String) = execute { team.setPickOnly(letter) }
    /** Central: another site of the company is shared with the team. */
    fun shareSite(warehouseId:Long) = execute { team.addSite(warehouseId) }
    private var siteSearch=0L
    /** Looks for the same words in the other sites of the company (the current one is already on screen). */
    fun searchOtherSites(query:String) {
        val token=++siteSearch
        val here=ui.warehouse?.id
        val others=ui.warehouses.filter { it.id!=here }
        val text=query.trim()
        if(text.length<2 || others.isEmpty()) { if(ui.siteHits.isNotEmpty()) ui=ui.copy(siteHits=emptyList()); return }
        viewModelScope.launch {
            val hits=runCatching { withContext(Dispatchers.IO) { others.flatMap { w -> db.items(w.id,text).take(15).map { SiteHit(w,it) } } } }.getOrDefault(emptyList())
            if(token==siteSearch) ui=ui.copy(siteHits=hits)
        }
    }
    /** Opens an article of another site: the app moves there and shows its page. */
    fun openInSite(hit:SiteHit) {
        if(ui.busy || ui.profile?.id!=hit.site.profileId) return
        operationalRowLimit=250
        clearMapHistory()
        UiPrefs.rememberSite(hit.site.profileId,hit.site.id)
        ui=ui.copy(warehouse=hit.site,siteHits=emptyList())
        execute(onSuccess={ if(ui.items.any { it.id==hit.item.id }) ui=ui.copy(scannedItemId=hit.item.id) }) {}
    }
    /** A label of another site of the same company: move there, then read it again. Null = not one of our sites. */
    private fun siteOfLabel(warehouseId:Long?):Warehouse? = warehouseId?.let { id -> ui.warehouses.firstOrNull { it.id==id && it.id!=ui.warehouse?.id } }
    private fun followLabelToSite(site:Warehouse,raw:String) {
        if(ui.busy) { ui=ui.copy(message="Riprova tra un momento"); return }
        operationalRowLimit=250
        clearMapHistory()
        UiPrefs.rememberSite(site.profileId,site.id)
        ui=ui.copy(warehouse=site,siteHits=emptyList())
        execute(onSuccess={ if(ui.warehouse?.id==site.id) { handleScannedCode(raw); if(ui.message==null) ui=ui.copy(message="Sei passato alla sede ${site.name}") } }) {}
    }
    fun createWarehouse(name: String,location: String) {
        if(!ui.busy) clearMapHistory()
        createWarehouseNow(name,location)
    }
    private fun createWarehouseNow(name: String,location: String) = execute {
        val pid=requireNotNull(ui.profile?.id){"Seleziona un profilo"}
        pendingWarehouseId=db.createWarehouse(pid,name,location)
    }
    /** 4.14: rename a warehouse. On a satellite the name comes from the central with every update. */
    fun renameWarehouse(w:Warehouse,name:String,location:String) {
        if(ui.busy || ui.sessionLocked || ui.profile?.id!=w.profileId) return
        execute {
            val t=team.status()
            require(!(t.role==TeamRole.SATELLITE && t.covers(w.id))) {
                "Su questo telefono (satellite ${t.letter}) il nome del magazzino si cambia dal telefono centrale"
            }
            db.renameWarehouse(w.profileId,w.id,name,location)
        }
    }
    /** 4.14: change the PIN of the profile in use; [onDone] runs only when it worked. */
    fun changePin(currentPin:String,newPin:String,onDone:()->Unit) {
        val p=ui.profile ?: return
        if(ui.sessionLocked) return
        execute(onSuccess=onDone) {
            db.changePin(p.id,currentPin,newPin)
            // 4.21.2: a PIN changed because someone knew it also turns the fingerprint off: on a shared
            // phone other people's fingers may be enrolled. It is turned on again from the menu.
            BiometricLogin.disable(getApplication(),p.id)
            BiometricLogin.pinUsed(getApplication(),p.id)
        }
    }
    /** 4.13: on a satellite the central owns the article list, so deleting is done there. */
    val canDeleteItems:Boolean get() { val t=ui.team; return !(t.role==TeamRole.SATELLITE && t.covers(ui.warehouse?.id)) }
    fun deleteItem(itemId:Long) = execute {
        require(canDeleteItems) { "Su questo telefono (satellite ${ui.team.letter}) gli articoli si eliminano dal telefono centrale" }
        val photo=db.deleteItem(requireWarehouse(),itemId)
        photo?.let { PhotoFiles.delete(getApplication<Application>(),it) }
    }
    /** 4.12.1: deletes the open warehouse with everything in it; [typedName] must match its name. */
    fun deleteWarehouse(typedName:String) { deleteWarehouse(ui.warehouse ?: return,typedName) }
    /** 4.13: also from the warehouse list (long press), without opening it. */
    fun deleteWarehouse(w:Warehouse,typedName:String) {
        if(ui.busy || ui.sessionLocked || ui.profile?.id!=w.profileId) return
        clearMapHistory();pendingCsvImport=null
        execute {
            require(typedName.trim().equals(w.name.trim(),ignoreCase=true)) { "Il nome scritto non corrisponde: magazzino non eliminato" }
            val t=team.status()
            require(t.role==TeamRole.NONE || !t.covers(w.id)) {
                "Questo magazzino è sincronizzato con il team: prima usa «Scollega questo telefono» nella sezione Sincronizzazione"
            }
            val photos=db.deleteWarehouse(w.profileId,w.id)
            photos.forEach { PhotoFiles.delete(getApplication<Application>(),it) }
        }
    }
    // ---- 4.21: the article being created survives the screen lock and a closed app ----
    private var draftSave: kotlinx.coroutines.Job? = null
    fun openNewItem() {
        val w=ui.warehouse ?: return
        ui=ui.copy(newItem=ui.newItem?.takeIf { it.warehouseId==w.id } ?: NewItemDraft(w.id))
    }
    fun updateNewItem(draft:NewItemDraft) {
        ui=ui.copy(newItem=draft)
        val context=getApplication<Application>()
        draftSave?.cancel()
        draftSave=viewModelScope.launch(Dispatchers.IO) { kotlinx.coroutines.delay(300); NewItemDrafts.save(context,draft) }
    }
    /** Ends the saved draft after any save still running, so a late save cannot bring it back. */
    private fun forgetDraft(warehouseId:Long) {
        val pending=draftSave; val context=getApplication<Application>()
        draftSave=viewModelScope.launch(Dispatchers.IO) { pending?.cancelAndJoin(); NewItemDrafts.clear(context,warehouseId) }
    }
    /** "Annulla": the draft and its photo not yet saved are thrown away. */
    fun closeNewItem() {
        val d=ui.newItem ?: return
        ui=ui.copy(newItem=null)
        val context=getApplication<Application>()
        d.photoUri?.let { PhotoFiles.removeCapturedTemp(context,Uri.parse(it)) }
        forgetDraft(d.warehouseId)
    }
    /** After the app was closed by Android: the unfinished article of this site comes back where it was. */
    fun restoreNewItem() {
        val w=ui.warehouse ?: return
        if(ui.newItem!=null || ui.sessionLocked) return
        val context=getApplication<Application>()
        viewModelScope.launch {
            val saved=withContext(Dispatchers.IO) {
                NewItemDrafts.load(context,w.id)?.let { d ->
                    // A photo the phone has meanwhile deleted is dropped, the rest stays.
                    val readable=d.photoUri?.let { u -> runCatching { context.contentResolver.openInputStream(Uri.parse(u))?.close() != null }.getOrDefault(false) } ?: true
                    if(readable) d else d.copy(photoUri=null)
                }
            } ?: return@launch
            if(ui.newItem==null && ui.warehouse?.id==saved.warehouseId && !ui.sessionLocked) ui=ui.copy(newItem=saved)
        }
    }
    fun addItem(name:String,cat:String,qty:Double,min:Double,unit:String,note:String,photoUri:String?=null,
                cost:Double?=null,supplier:String="",leadDays:Int?=null,place:NewItemPlace=NewItemPlace()) {
        var created:Long?=null
        var notPlaced:String?=null
        val draft=ui.newItem
        // 4.21: "on the map" opens the location pick once the article exists; the draft ends only when saved.
        execute(onSuccess={
            if(ui.newItem==draft) ui=ui.copy(newItem=null)
            draft?.let { forgetDraft(it.warehouseId) }
            if(place.onMap) created?.let { startLocationPick(listOf(it)) }
            notPlaced?.let { ui=ui.copy(message="Articolo salvato, ma senza posto ($it): assegnalo dalla mappa") }
        }) {
        require(!outsideDepartment(cat)) { "Puoi creare solo articoli del tuo reparto (${department()})" }
        val picture=photoUri?.let { PhotoFiles.save(getApplication<Application>(),Uri.parse(it)) }
        val id=try { db.addItem(requireWarehouse(),name,cat,qty,min,unit,note,picture,cost,supplier,leadDays) }
            catch(t:Throwable) { PhotoFiles.delete(getApplication<Application>(),picture); throw t }
        pendingNewItem = if(place.onMap) null else id
        created=id
        // 4.24.1: the article exists now: if its place is gone (a sync removed the structure) it stays saved,
        // with its photo, and the draft ends; saving again would make a second article.
        place.placementId?.let { p -> runCatching { db.assignItems(listOf(id),p,place.level,place.slot) }
            .onFailure { e -> if(e is CancellationException) throw e; notPlaced=e.message ?: "posto non più disponibile" } }
        // The camera file goes only once the article is saved: after an error the draft keeps it.
        photoUri?.let{PhotoFiles.removeCapturedTemp(getApplication<Application>(),Uri.parse(it))}
        }
    }
    fun replaceItemPhoto(itemId:Long,photoUri:String) = execute {
        val current=requireNotNull(db.item(itemId)){"Articolo inesistente"}
        val saved=PhotoFiles.save(getApplication<Application>(),Uri.parse(photoUri))
        try {
            db.updatePhoto(itemId,saved)
            PhotoFiles.delete(getApplication<Application>(),current.photoFile)
        } catch(t:Throwable) {
            PhotoFiles.delete(getApplication<Application>(),saved)
            throw t
        } finally {
            PhotoFiles.removeCapturedTemp(getApplication<Application>(),Uri.parse(photoUri))
        }
    }
    fun removeItemPhoto(itemId:Long) = execute {
        val current=requireNotNull(db.item(itemId)){"Articolo inesistente"}
        db.updatePhoto(itemId,null)
        PhotoFiles.delete(getApplication<Application>(),current.photoFile)
    }
    /** 4.21: true when a change to this card goes to the central for validation (maintainer on a satellite). */
    fun editNeedsReview(item:StockItem):Boolean { val t=ui.team; return t.maintainer && t.covers(item.warehouseId) }
    private fun sentForReview() { ui=ui.copy(message="Modifica inviata al telefono centrale: sarà applicata quando la valida") }
    fun updateItemDetails(itemId: Long, name: String, category: String, minimum: Double,
                          unit: String, note: String, cost: Double?, supplier: String, leadDays: Int?, sku: String? = null) {
        var review=false
        execute(onSuccess={ if(review) sentForReview() }) {
            if(team.detailsEdit(itemId)==DetailsEdit.REVIEW) {
                val current=requireNotNull(db.item(itemId)){"Articolo inesistente"}
                team.requestEdit(itemId,TeamSync.card(sku ?: current.sku,name,category,minimum,unit,note,cost,supplier,leadDays))
                review=true
            } else {
                require(!outsideDepartment(category)) { "Categoria fuori dal tuo reparto (${department()})" }
                db.updateItemDetails(requireWarehouse(),itemId,name,category,minimum,unit,note,cost,supplier,leadDays,sku=sku)
            }
        }
    }
    fun updatePurchase(itemId:Long,cost:Double?,supplier:String,leadDays:Int?) {
        var review=false
        execute(onSuccess={ if(review) sentForReview() }) {
            if(team.detailsEdit(itemId)==DetailsEdit.REVIEW) {
                val i=requireNotNull(db.item(itemId)){"Articolo inesistente"}
                team.requestEdit(itemId,TeamSync.card(i.sku,i.name,i.category,i.minimum,i.unit,i.note,cost,supplier,leadDays))
                review=true
            } else db.updatePurchase(itemId,cost,supplier,leadDays)
        }
    }
    /** 4.21, central: validates a maintainer's change of a card, or sends it back with what to do again. */
    fun approveTeamEdit(uid:String) = execute(onSuccess={ ui=ui.copy(message="Modifica approvata: arriva a tutti al prossimo scambio") }) { team.approveEdit(uid) }
    fun rejectTeamEdit(uid:String,reason:String) = execute(onSuccess={ ui=ui.copy(message="Modifica rimandata indietro: il manutentore la vedrà al prossimo scambio") }) { team.rejectEdit(uid,reason) }
    /** 4.21, satellite: forgets an answered change. */
    fun dismissTeamEdit(uid:String) = execute { team.dismissEdit(uid) }
    fun movement(itemId:Long,delta:Double,note:String) {
        val item=ui.items.firstOrNull { it.id==itemId }
        val label=MovementUndo.label(delta,item)
        execute(onSuccess={ ui=ui.copy(movementUndo=MovementUndo(itemId,delta,label,System.nanoTime())) },light=true) {
            if(delta>0) requireDepartment(listOf(itemId),"qui puoi solo prelevare")
            db.movement(itemId,delta,note)
        }
    }
    /** Quick +1 / -1 from the list: same traced movement as the item page. */
    fun quickMovement(itemId:Long,delta:Double) = movement(itemId,delta,if(delta>0) "Carico rapido" else "Prelievo rapido")
    /** Undo never deletes history: it records the opposite movement, so the audit trail stays complete. */
    fun undoMovement() {
        val undo=ui.movementUndo ?: return
        if(refusedWhileBusy()) return
        ui=ui.copy(movementUndo=null)
        execute(light=true) { team.returning { db.movement(undo.itemId,-undo.delta,"Annullato: ${undo.label}".take(250),system=true) } }
    }
    fun dismissMovementUndo(token:Long) { if(ui.movementUndo?.token==token) ui=ui.copy(movementUndo=null) }
    fun reconcileQuantity(itemId:Long,counted:Double,reason:String) = execute {
        requireDepartment(listOf(itemId),"la rettifica la fa il telefono centrale")
        db.reconcileQuantity(itemId,counted,reason)
    }
    fun lend(itemId:Long,borrower:String,amount:Double) = execute(light=true) { db.lend(itemId,borrower,amount) }
    fun returnLoan(id:Long) = execute(light=true) { team.returning { db.returnLoan(id) } }
    /** Local managerial actions operate only on the currently authenticated warehouse. */
    private fun managerActor():String = requireNotNull(ui.profile){"Profilo non selezionato"}.name
    fun changeManagerMode(business:Boolean) = execute {
        val profile=requireNotNull(ui.profile){"Profilo non selezionato"}
        operations.setBusinessMode(profile.id,business)
    }
    fun changeMonthlyBudget(value:Double?) = execute {
        val profile=requireNotNull(ui.profile){"Profilo non selezionato"}
        operations.setMonthlyBudget(profile.id,value)
    }
    fun addCostCenter(code:String,name:String,budget:Double?) = execute {
        val pid=requireNotNull(ui.profile?.id){"Seleziona un profilo"}
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        enterprise.createCenter(pid,code,name,budget)
    }
    fun addBusinessSupplier(name:String,taxId:String,email:String,leadDays:Int?) = execute {
        val pid=requireNotNull(ui.profile?.id){"Seleziona un profilo"}
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        enterprise.createSupplier(pid,name,taxId,email,leadDays)
    }
    fun addBusinessAsset(code:String,name:String,centerId:Long?) = execute {
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        enterprise.createAsset(requireWarehouse(),code,name,centerId)
    }
    fun addStaffDirectoryEntry(name:String,role:String) = execute {
        val pid=requireNotNull(ui.profile?.id){"Seleziona un profilo"}
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        enterprise.addStaffDirectoryEntry(pid,name,role)
    }
    fun createStockLot(itemId:Long,code:String,quantity:Double,expiresAt:Long?) = execute {
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        trace.registerLot(requireWarehouse(),itemId,code,quantity,expiresAt)
    }
    fun consumeStockLot(lotId:Long,quantity:Double,discard:Boolean=false) = execute {
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        // 4.31: a discard is an adjustment, not a pick: same rule as reconcileQuantity.
        if(discard) requireDepartment(listOf(requireNotNull(ui.stockLots.firstOrNull{it.id==lotId}){"Lotto non disponibile"}.itemId),"lo scarto lo fa il telefono centrale")
        trace.consumeLot(requireWarehouse(),lotId,quantity,managerActor(),discard)
    }
    fun createStockSerial(itemId:Long,serial:String) = execute {
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        trace.registerSerial(requireWarehouse(),itemId,serial)
    }
    fun issueStockSerial(serialId:Long) = execute {
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        trace.issueSerial(requireWarehouse(),serialId,managerActor())
    }
    fun reserveStock(itemId:Long,quantity:Double,reference:String) = execute {
        val actor=managerActor()
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        planning.reserve(requireWarehouse(),itemId,quantity,reference,actor)
    }
    fun closeReservation(id:Long,consume:Boolean) = execute {
        val actor=managerActor()
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        planning.close(requireWarehouse(),id,consume,actor)
    }
    fun availableStock(itemId:Long):StockAvailability {
        val item=ui.items.firstOrNull{it.id==itemId} ?: return StockAvailability(0.0,0.0)
        val held=ui.reservedByItem[item.id] ?: 0.0
        return StockAvailability(item.quantity,held)
    }
    fun requestPurchase(itemId:Long,quantity:Double,supplier:String,owner:String,
                        costCenterId:Long?=null,supplierId:Long?=null) = execute {
        operations.createOrder(requireWarehouse(),itemId,quantity,supplier,owner.ifBlank{managerActor()},
            costCenterId,supplierId)
    }
    fun advancePurchase(id:Long,action:String) = execute {
        operations.advanceOrder(requireWarehouse(),id,action,managerActor())
    }
    fun receivePurchase(id:Long,quantity:Double) = execute {
        // 4.31: a receipt is a load: same department/pick-only rule as movement().
        requireDepartment(listOf(requireNotNull(ui.orders.firstOrNull{it.id==id}){"Ordine non disponibile"}.itemId),"il carico lo fa il telefono centrale")
        operations.receiveOrderQuantity(requireWarehouse(),id,quantity,managerActor())
    }
    fun requestCycleCount(itemId:Long,counted:Double,reason:String) = execute {
        requireDepartment(listOf(itemId),"la rettifica la fa il telefono centrale")   // 4.31: as reconcileQuantity
        operations.requestCount(requireWarehouse(),itemId,counted,reason,managerActor())
    }
    fun decideCycleCount(id:Long,approve:Boolean) = execute {
        // 4.31: approving rewrites the stock, so only where reconcileQuantity is allowed.
        if(approve) requireDepartment(listOf(requireNotNull(ui.stockCounts.firstOrNull{it.id==id}){"Conteggio non disponibile"}.itemId),"la rettifica la fa il telefono centrale")
        operations.finishCount(requireWarehouse(),id,approve,managerActor())
    }
    fun requestTransfer(itemId:Long,targetWarehouseId:Long,quantity:Double) = execute {
        operations.requestTransfer(requireWarehouse(),targetWarehouseId,itemId,quantity,managerActor())
    }
    fun processTransfer(id:Long,action:String) = execute {
        val transfer=ui.stockTransfers.firstOrNull{it.id==id}
        requireNotNull(transfer){"Trasferimento non disponibile"}
        require(ui.warehouse?.id==transfer.fromId || ui.warehouse?.id==transfer.toId){"Magazzino non autorizzato"}
        if(action=="SHIP")require(ui.warehouse?.id==transfer.fromId){"Seleziona il magazzino di origine"}
        if(action=="RECEIVE")require(ui.warehouse?.id==transfer.toId){"Seleziona il magazzino di destinazione"}
        require(!pickOnly){"Su questo telefono (solo prelievo) i trasferimenti li gestisce il telefono centrale"}   // 4.31: as transferToSite
        val t=ui.team
        // 4.31: as transferToSite, a satellite never creates the article at the destination (offline collisions on the central).
        val satellite=t.role==TeamRole.SATELLITE && (t.covers(transfer.fromId) || t.covers(transfer.toId))
        operations.progressTransfer(id,managerActor(),action,createMissing=!satellite)
    }
    fun createWorkOrder(machine:String,description:String,itemId:Long?,quantity:Double,
                        assetId:Long?=null,laborHours:Double=0.0,hourlyRate:Double?=null) = execute {
        operations.createMaintenance(requireWarehouse(),machine,description,itemId,quantity,managerActor(),
            assetId,laborHours,hourlyRate)
    }
    fun finishWorkOrder(id:Long,complete:Boolean) = execute {
        operations.finishMaintenance(requireWarehouse(),id,complete,managerActor())
    }
    fun addPlacement(kind:String,label:String,x:Float?=null,y:Float?=null) = executeMap {
        requireMapEditable()
        val wh=requireNotNull(ui.warehouse){"Seleziona un magazzino"}
        MapEdit.Created(listOf(db.addPlacement(wh.id,kind,label,x ?: wh.mapWidth/2f,y ?: wh.mapHeight/2f)))
    }
    fun duplicatePlacement(id:Long) = executeMap {
        requireMapEditable()
        val src=requireNotNull(ui.placements.firstOrNull{it.id==id}){"Struttura non trovata"}
        val wh=requireNotNull(ui.warehouse){"Seleziona un magazzino"}
        val spot=requireNotNull(DuplicateSpot.find(src,ui.placements,wh.mapWidth,wh.mapHeight)) {
            "Nessuno spazio libero accanto a ${src.label.ifBlank{src.kind}}: sposta qualcosa o allarga la pianta"
        }
        MapEdit.Created(listOf(db.duplicatePlacement(id,spot.x,spot.y)))
    }
    fun createPlacementRow(id:Long,count:Int,gap:Float,vertical:Boolean) = executeMap {
        requireMapEditable()
        MapEdit.Created(db.createPlacementRow(id,count,gap,vertical))
    }
    fun resizeMap(width:Float,height:Float) {
        val warehouseId=ui.warehouse?.id ?: return
        if(refusedWhileBusy()) return
        mapCameras.remove(warehouseId)
        // Older edits refer to the previous room size: undoing them could put things outside it.
        clearMapHistory()
        executeMap(record=false) { requireMapEditable();db.updateMapSize(warehouseId,width,height);null }
    }
    fun resizePlacement(id:Long,width:Float,depth:Float,rotation:Float)=executeMap {
        requireMapEditable()
        val before=requireNotNull(db.placement(id)){"Struttura non trovata"}
        db.updatePlacementGeometry(id,width,depth,rotation)
        MapEdit.Reshaped(before)
    }
    // Durante il drag aggiorniamo l'UI immediatamente; il commit avviene solo al rilascio.
    fun previewMove(id:Long,x:Float,y:Float) {
        val wh=ui.warehouse ?: return
        ui=ui.copy(placements=ui.placements.map{p ->
            if(p.id!=id || p.locked) p else {
                val pos=PlanGeometry.boundedPlacementCenter(x,y,p.width,p.depth,p.rotation,
                    wh.mapWidth,wh.mapHeight)
                p.copy(x=pos.x,y=pos.y)
            }
        })
    }
    fun commitMove(id:Long,fromX:Float,fromY:Float,x:Float,y:Float) {
        // runMap drops the save while busy: put the preview back where the database still has it.
        if(ui.busy) { previewMove(id,fromX,fromY); return }
        saveMove(id,fromX,fromY,x,y)
    }
    private fun saveMove(id:Long,fromX:Float,fromY:Float,x:Float,y:Float) = executeMap {
        requireMapEditable()
        require(db.movePlacement(id,x,y)){"Struttura bloccata o non trovata"}
        val after=requireNotNull(db.placement(id))
        MapEdit.Moved(id,fromX,fromY,after.x,after.y)
    }
    fun lockPlacement(id:Long,locked:Boolean)=executeMap(record=false){requireMapEditable();db.lockPlacement(id,locked);null}
    fun renamePlacement(id:Long,label:String)=executeMap(record=false){requireMapEditable();db.renamePlacement(id,label);null}
    fun setPassageKind(id:Long,kind:String)=executeMap(record=false){requireMapEditable();db.setPassageKind(id,kind);null}
    fun updatePlacementLayout(id:Long,levels:Int,slots:Int)=executeMap(record=false){requireMapEditable();db.updatePlacementLayout(id,levels,slots);null}
    fun deletePlacement(id:Long)=executeMap {
        requireMapEditable()
        val snapshot=requireNotNull(db.placement(id)){"Struttura non trovata"}
        val spots=db.itemSpots(id)
        db.deletePlacement(id)
        MapEdit.Deleted(listOf(snapshot to spots))
    }
    fun assignItem(itemId:Long,placementId:Long?,level:Int?=null,slot:Int?=null)=
        executeMap(record=false){requireDepartment(listOf(itemId),"lo sposta il telefono centrale");db.assignItems(listOf(itemId),placementId,level,slot);null}
    fun assignItems(itemIds:List<Long>,placementId:Long?,level:Int?=null,slot:Int?=null)=
        executeMap(record=false){requireDepartment(itemIds,"lo sposta il telefono centrale");db.assignItems(itemIds,placementId,level,slot);null}
    /** Walls drawn faster than they are saved are queued, never dropped: the chain stays closed. */
    fun addWall(coords:FloatArray) {
        val warehouseId=ui.warehouse?.id ?: return
        pendingWalls.addLast(warehouseId to coords.copyOf())
        drainWalls()
    }
    private fun drainWalls() {
        if(ui.busy) return
        val (warehouseId,coords)=pendingWalls.removeFirstOrNull() ?: return
        if(ui.warehouse?.id!=warehouseId) { pendingWalls.clear(); return }
        executeMap { requireMapEditable();MapEdit.WallsAdded(listOf(db.addWall(warehouseId,coords))) }
    }
    fun deleteWall(id:Long)=executeMap{
        requireMapEditable()
        val wall=requireNotNull(db.wall(id)){"Parete non trovata"}
        db.deleteWall(id)
        MapEdit.WallsDeleted(listOf(wall))
    }
    fun setWallLength(id:Long,length:Float)=executeMap{
        requireMapEditable()
        val wall=requireNotNull(db.wall(id)){"Parete non trovata"}
        db.updateWall(id,PlanGeometry.withLength(wall,length))
        MapEdit.WallChanged(id,floatArrayOf(wall.x1,wall.y1,wall.x2,wall.y2))
    }
    fun importAr(json:String) { if(!ui.busy) clearMapHistory(); execute{requireMapEditable();db.importArScan(requireWarehouse(),json)} }
    // Map history is touched on the main thread only, before the work starts.
    private fun requireNoSync() = require(ui.team.role==TeamRole.NONE) { "Con il telefono collegato alla squadra i dati dimostrativi non sono disponibili" }
    fun seedDemo() { if(!ui.busy) clearMapHistory(); execute { requireNoSync();db.seedDemo(requireWarehouse()) } }
    /** 4.22: the history older than two years leaves the archive and the backups; quantities do not change. */
    private fun oldMovementsBefore()=System.currentTimeMillis()-730*86_400_000L
    fun deleteOldMovements() = execute { db.deleteOldMovements(requireWarehouse(),oldMovementsBefore()) }
    fun refreshDemo() { if(!ui.busy) clearMapHistory(); refreshDemoNow() }
    private fun refreshDemoNow() = execute {
        requireNoSync()
        val names=db.removeDemo(requireWarehouse())
        names.forEach {PhotoFiles.delete(getApplication<Application>(),it)}
        db.seedDemo(requireWarehouse())
    }
    fun removeDemo() { if(!ui.busy) clearMapHistory(); removeDemoNow() }
    private fun removeDemoNow() = execute {
        require(canDeleteItems) { "Su un telefono satellite i dati dimostrativi si gestiscono dal telefono centrale" }
        val names=db.removeDemo(requireWarehouse())
        names.forEach {PhotoFiles.delete(getApplication<Application>(),it)}
    }
    /** Il backup completo include anche gli altri profili e magazzini del telefono. */
    suspend fun authorizeArchive(pins:Map<Long,String>) {
        require(!ui.busy && ui.profile!=null && !ui.sessionLocked) { "Accedi prima a un profilo" }
        archiveAuthorization=null
        val generation=backgroundGeneration
        val ids=ui.profiles.map{it.id}.toSet()
        ui=ui.copy(busy=true)
        try {
            withContext(Dispatchers.IO) {
                for(id in ids) require(db.authenticate(id,pins[id].orEmpty())) { "PIN errato per uno dei profili" }
            }
            require(generation==backgroundGeneration && !ui.sessionLocked) { "Sessione bloccata" }
            archiveAuthorization=ids
        } finally {ui=ui.copy(busy=false)}
    }
    private fun requireArchiveAuthorization() {
        require(ui.profile!=null && !ui.sessionLocked && archiveAuthorization==ui.profiles.map{it.id}.toSet()) {
            "Per l'archivio completo verifica il PIN di tutti i profili"
        }
        archiveAuthorization=null
    }
    suspend fun exportBackup(uri:Uri,password:String) {
        require(!ui.busy) {"Attendi il completamento dell'operazione in corso"}
        requireArchiveAuthorization()
        ui=ui.copy(busy=true)
        try {withContext(Dispatchers.IO){BackupArchive(getApplication(),db).export(uri,password)}}
        finally {ui=ui.copy(busy=false)}
    }
    /** Ripristina l'intero archivio e ritorna alla scelta del profilo. */
    suspend fun restoreBackup(uri:Uri,password:String) {
        require(!ui.busy) {"Attendi il completamento dell'operazione in corso"}
        requireArchiveAuthorization()
        ui=ui.copy(busy=true)
        try {
            withContext(Dispatchers.IO){
                BackupArchive(getApplication(),db).restore(uri,password)
                // 4.21.2: fingerprints and drafts were made for the profiles and sites that were just replaced.
                BiometricLogin.forgetAll(getApplication())
                NewItemDrafts.clearAll(getApplication())
            }
            clearMapHistory();pendingWalls.clear()
            val profiles=withContext(Dispatchers.IO){db.profiles()}
            pendingNewItem=null;pendingProfileId=null;pendingWarehouseId=null
            ui=StockUiState(profiles=profiles,initialized=true,message="Backup ripristinato. Seleziona il profilo e inserisci il relativo PIN.")
        } finally {if(ui.busy)ui=ui.copy(busy=false)}
    }
    /** Legge 100 movimenti alla volta (più un record per sapere se esiste la pagina successiva). */
    suspend fun historyPage(warehouseId: Long, focus: ActivityFocus, days: Int, page: Int): List<Movement> {
        require(ui.profile!=null && !ui.sessionLocked && ui.warehouse?.id==warehouseId) { "Seleziona un magazzino e accedi" }
        require(days in listOf(0,7,30,90) && page in 0..(Int.MAX_VALUE/100) && focus!=ActivityFocus.LOANS) {
            "Filtri cronologia non validi"
        }
        val since=if(days==0) 0L else System.currentTimeMillis()-days*86_400_000L
        val direction=when(focus) {
            ActivityFocus.INBOUND -> 1
            ActivityFocus.OUTBOUND -> -1
            else -> 0
        }
        return withContext(Dispatchers.IO) { db.movementsPage(warehouseId,since,direction,page*100,101) }
    }
    fun prepareCsvImport(uri: Uri) {
        if(ui.busy || ui.sessionLocked || ui.profile==null || ui.warehouse==null) return
        pendingCsvImport=null
        val warehouseId=ui.warehouse!!.id
        val generation=backgroundGeneration
        ui=ui.copy(busy=true,csvPreviewCount=null,message=null)
        viewModelScope.launch {
            try {
                val rows=withContext(Dispatchers.IO) {
                    val resolver=getApplication<Application>().contentResolver
                    val input=resolver.openInputStream(uri) ?: error("Impossibile leggere il CSV")
                    val bytes=java.io.ByteArrayOutputStream()
                    input.use { stream ->
                        val chunk=ByteArray(16384)
                        while(true) {
                            val count=stream.read(chunk)
                            if(count<0) break
                            require(bytes.size()+count<=CsvImport.MAX_BYTES) { "CSV troppo grande" }
                            bytes.write(chunk,0,count)
                        }
                    }
                    val parsed=CsvImport.parse(CsvImport.decode(bytes.toByteArray()))
                    db.validateCsvImport(warehouseId,parsed)
                    parsed
                }
                if(generation==backgroundGeneration && !ui.sessionLocked && ui.warehouse?.id==warehouseId) {
                    pendingCsvImport=warehouseId to rows
                    ui=ui.copy(csvPreviewCount=rows.size)
                }
            } catch(e:Exception) {
                pendingCsvImport=null
                ui=ui.copy(message=e.message ?: "CSV non valido",csvPreviewCount=null)
            } finally {ui=ui.copy(busy=false)}
        }
    }
    fun cancelCsvImport() {
        if(!ui.busy) { pendingCsvImport=null;ui=ui.copy(csvPreviewCount=null) }
    }
    fun confirmCsvImport() = execute {
        val (warehouseId,rows)=requireNotNull(pendingCsvImport) { "Seleziona un CSV" }
        // On a satellite an explicit central-style code could clash with the central's own codes.
        val t=ui.team
        if(t.role==TeamRole.SATELLITE && t.covers(warehouseId)) rows.firstOrNull { it.sku.isNotEmpty() && ArticleCodes.parseCode(it.sku)?.letter!=t.letter }?.let {
            throw IllegalArgumentException("${it.sku}: su questo telefono lascia vuota la colonna Codice, l'app assegna codici con la lettera ${t.letter}")
        }
        rows.firstOrNull { outsideDepartment(it.category) }?.let { throw IllegalArgumentException("${it.name}: categoria ${it.category} fuori dal tuo reparto (${department()})") }
        require(warehouseId==requireWarehouse() && !ui.sessionLocked) { "Magazzino cambiato" }
        db.importCsv(warehouseId,rows)
        pendingCsvImport=null
    }
    // ---- 4.8 phone-to-phone sync ----
    fun becomeTeamCentral(password:String) = execute { team.becomeCentral(requireWarehouse(),password) }
    fun leaveTeam(force:Boolean=false) { link.stop();execute { team.leave(force) } }
    /** 4.15: this satellite replaces a central phone that is lost. */
    fun promoteToCentral() { link.stop();execute { team.promoteToCentral() } }
    /** Central: opens the short-range network for the synced warehouse. */
    fun startCentralLink() {
        val t=ui.team; val w=ui.warehouse
        if(t.role!=TeamRole.CENTRAL || w==null || !t.covers(w.id) || ui.sessionLocked) return
        link.startCentral(team.warehouseUid() ?: return,w.name)
    }
    /** Satellite: looks for its central and exchanges on its own. */
    fun startSatelliteLink() {
        val t=ui.team
        if(t.role!=TeamRole.SATELLITE || ui.sessionLocked) return
        link.startSatellite(team.warehouseUid() ?: return,t.letter ?: return)
    }
    /** First connection without a file: the nearby central sends its archive. */
    fun joinNearby(password:String,letter:String,viaCode:Boolean=false) {
        val profileId=ui.profile?.id ?: return
        if(ui.team.role!=TeamRole.NONE || ui.sessionLocked) return
        link.startJoin(profileId,password,letter.uppercase(),viaCode)
    }
    fun stopLink() { link.stop(); if(ui.team.role==TeamRole.CENTRAL) autoLink() }
    /**
     * 4.13: automatic exchange while the app is open, without any screen in the way: the central keeps
     * its network open in the background, a satellite looks for it (on opening and every few minutes).
     * Never asks for permissions by itself: without them the buttons still work as before.
     */
    fun autoLink() {
        if(!UiPrefs.autoSync || ui.sessionLocked || link.ui.phase!=LinkPhase.IDLE) return
        val t=ui.team; val w=ui.warehouse ?: return
        if(!t.covers(w.id) || TeamLink.missingPermissions(getApplication()).isNotEmpty()) return
        val uid=team.warehouseUid() ?: return
        when(t.role) {
            TeamRole.CENTRAL -> link.startCentral(uid,w.name,silent=true)
            TeamRole.SATELLITE -> link.startSatellite(uid,t.letter ?: return,silent=true)
            TeamRole.NONE -> {}
        }
    }
    fun setAutoSync(on:Boolean) { UiPrefs.updateAutoSync(on); if(on) autoLink() else if(link.ui.silent) link.stop() }
    /** 4.12: whether the archive on this phone is encrypted, and why not if a migration was postponed. */
    val archiveEncrypted:Boolean get()=runCatching { db.encrypted }.getOrDefault(false)
    val archiveProblem:String? get()=DbCipher.lastProblem
    private suspend fun refreshAfterLink(joinedWarehouse:Long?) {
        if(ui.sessionLocked) return
        if(joinedWarehouse!=null) pendingWarehouseId=joinedWarehouse
        // 4.13: wait for an operation in progress instead of clearing its busy flag under it.
        // Wait for the operation in progress however long it takes (restore, CSV import), then show what arrived.
        while(ui.busy) { if(ui.sessionLocked) return; delay(50) }
        if(ui.sessionLocked) return
        ui=ui.copy(busy=true)
        clearMapHistory()
        // 4.12.1: reload() always leaves busy=true and only execute()/teamFile() cleared it, so after a
        // Nearby exchange the «Operazione in corso…» dialog stayed on forever and every button was blocked.
        try { reloadAfterSelection(null,backgroundGeneration) }
        catch(e:CancellationException) { throw e }
        catch(e:Exception) { ui=ui.copy(message="Archivio non disponibile: ${e.message}") }
        finally { ui=ui.copy(busy=false); drainWalls() }
    }
    // Each new ViewModel opens its own StockDb: close this one or connections pile up on the same file.
    override fun onCleared() { link.stop();super.onCleared() }   // 4.25: the shared archive stays open
    /** 4.31: only the conflicts the user has seen; the hold on deletions after a central restore goes only with its own conflict. */
    fun dismissTeamConflicts(ids: Collection<Long>? = null) = execute { team.dismissConflicts(ids) }
    /** 4.31: a profile restored from a backup waits for a new PIN (see [BackupArchive.pinPending]). */
    fun profileNeedsNewPin(profileId:Long):Boolean = runCatching { BackupArchive(getApplication(),db).pinPending(profileId) }.getOrDefault(false)
    fun resetTeamPeerKey(letter:String) = execute { team.resetPeerKey(letter) }
    /** 4.11: the team password is device-sealed; after restoring a backup on a new phone it is typed again. */
    fun restoreTeamPassword(password:String) = execute { team.restorePassword(password) }
    /** Central: departments of a satellite letter (empty = all categories). */
    fun setTeamScope(letter:String,categories:List<String>,maintainer:Boolean=false) = execute { team.setScope(letter,categories,maintainer) }
    /** Runs a sync file operation on the IO thread, then reloads; returns the text to show. */
    private suspend fun teamFile(block:()->String):String {
        require(!ui.busy && ui.profile!=null && !ui.sessionLocked) { "Attendi il completamento dell'operazione in corso" }
        val generation=backgroundGeneration
        ui=ui.copy(busy=true,message=null)
        try {
            val text=withContext(Dispatchers.IO) { block() }
            clearMapHistory()
            reloadAfterSelection(null,generation)
            return text
        } finally { ui=ui.copy(busy=false) }
    }
    suspend fun teamExport(uri:Uri):String = teamFile {
        val resolver=getApplication<Application>().contentResolver
        (resolver.openOutputStream(uri) ?: error("Impossibile creare il file")).use { out ->
            if(team.status().role==TeamRole.CENTRAL) { team.exportState(out); "Aggiornamento pronto: invialo agli altri telefoni" }
            else { val n=team.exportChanges(out); if(n==0) "Nessuna modifica nuova: il file serve solo a confermare" else "$n modifiche pronte: invia il file al telefono centrale" }
        }
    }
    suspend fun teamImport(uri:Uri):String = teamFile {
        val resolver=getApplication<Application>().contentResolver
        (resolver.openInputStream(uri) ?: error("Impossibile leggere il file")).use { input ->
            if(team.status().role==TeamRole.CENTRAL) {
                val r=team.importChanges(input)
                "Importati: ${r.articles} articoli nuovi, ${r.movements} movimenti, ${r.locations} spostamenti" +
                    (if(r.skipped>0) " · ${r.skipped} già importati" else "") + (if(r.conflicts>0) " · ${r.conflicts} conflitti da controllare" else "") +
                    (if(r.edits>0) " · ${r.edits} modifiche alle schede da validare" else "")
            } else {
                val r=team.importState(input)
                "Aggiornato dal centrale: ${r.articles} articoli" + (if(r.removed>0) " · ${r.removed} eliminati" else "") + (if(r.skipped>0) " · ${r.skipped} tue modifiche ancora da inviare" else "")
            }
        }
    }
    suspend fun teamJoin(uri:Uri,password:String,letter:String):String {
        val profileId=requireNotNull(ui.profile?.id) { "Accedi prima a un profilo" }
        return teamFile {
            val resolver=getApplication<Application>().contentResolver
            (resolver.openInputStream(uri) ?: error("Impossibile leggere il file")).use { input ->
                val r=team.joinAsSatellite(profileId,input,password,letter.uppercase())
                pendingWarehouseId=team.status().warehouseId
                "Collegato come satellite $letter: ${r.articles} articoli ricevuti"
            }
        }
    }
    fun exportCsv(): String=ui.warehouse?.let{db.csv(it.id)}?:""
    fun loadMoreOperations() = execute {
        require(ui.businessMode && !ui.sessionLocked){"Attiva la modalità aziendale"}
        operationalRowLimit=(operationalRowLimit+250).coerceAtMost(1000000)
    }
    fun refresh()=execute{}
    private fun requireWarehouse():Long=requireNotNull(ui.warehouse?.id){"Seleziona un magazzino"}

    // Consente di aggiornare simultaneamente profilo e magazzino, evitando ricariche stale.
    private suspend fun reloadAfterSelection(error:String?,generation:Long) {
        val selectedProfile=pendingProfileId
        val selectedWarehouse=pendingWarehouseId
        if(selectedProfile!=null) {
            val p=withContext(Dispatchers.IO){db.profiles().firstOrNull{it.id==selectedProfile}}
            ui=ui.copy(profile=p,warehouse=null,sessionLocked=generation!=backgroundGeneration)
            // 4.17: straight back to the site used last; the list of the sites is one tap away, on the name at the top.
            if(p!=null && selectedWarehouse==null) {
                val last=UiPrefs.lastSite(p.id)
                val site=if(last==null) null else withContext(Dispatchers.IO){db.warehouses(p.id).firstOrNull{it.id==last}}
                if(site!=null) { operationalRowLimit=250; ui=ui.copy(warehouse=site) }
            }
        }
        if(selectedWarehouse!=null) {
            val w=withContext(Dispatchers.IO){ui.profile?.let{db.warehouses(it.id)}?.firstOrNull{it.id==selectedWarehouse}}
            operationalRowLimit=250
            ui=ui.copy(warehouse=w)
            if(w!=null) UiPrefs.rememberSite(w.profileId,w.id)
        }
        pendingProfileId=null;pendingWarehouseId=null
        reload(error)
    }
}

/**
 * 4.31: where a copy of [src] goes: right, left, below, above, each clamped into the room. The clamp could put
 * the copy back on the original (shelf against the wall), so the first spot free of other structures wins; null = none.
 */
internal object DuplicateSpot {
    fun find(src:Placement,others:List<Placement>,roomWidth:Float,roomHeight:Float):PointMetres? {
        val e=PlanGeometry.extents(src)
        val dx=e.x*2+.3f; val dy=e.y*2+.3f
        return listOf(src.x+dx to src.y,src.x-dx to src.y,src.x to src.y+dy,src.x to src.y-dy).map { (x,y) ->
            PlanGeometry.boundedPlacementCenter(x,y,src.width,src.depth,src.rotation,roomWidth,roomHeight)
        }.firstOrNull { c ->
            val copy=src.copy(id=-1L,x=c.x,y=c.y)
            // Doors and corridors are never "collisions", but a copy must still not sit on its original.
            !PlanGeometry.overlaps(copy,src) && PlanGeometry.collisions(copy,others).isEmpty()
        }
    }
}
