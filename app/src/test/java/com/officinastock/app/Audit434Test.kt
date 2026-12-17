package com.officinastock.app

import android.content.Context
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** 4.34: the bugs found in the 4.33.0 review, each one failing on 4.33.0 and passing now. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class Audit434Test {
    private val pw = "squadra-2026"
    private lateinit var central: StockDb
    private lateinit var satellite: StockDb
    private var warehouse = 0L
    private var vite = 0L
    private var profile = 0L

    @Before fun setup() {
        val c = RuntimeEnvironment.getApplication()
        for (n in listOf("a434_central.db", "a434_sat.db")) c.deleteDatabase(n)
        c.getSharedPreferences("login_attempts", Context.MODE_PRIVATE).edit().clear().commit()
        central = StockDb(c, "a434_central.db"); satellite = StockDb(c, "a434_sat.db")
        profile = central.createProfile("Nicola", "1234")
        warehouse = central.createWarehouse(profile, "Officina", "Rovigo")
        vite = central.addItem(warehouse, "Vite M8", "Ricambi", 10.0, 2.0, "pz", "")
    }
    @After fun close() { central.close(); satellite.close() }

    private fun team() = TeamSync(central).becomeCentral(warehouse, pw)
    private fun state(): ByteArray = ByteArrayOutputStream().also { TeamSync(central).exportState(it) }.toByteArray()
    private fun changes(db: StockDb): ByteArray = ByteArrayOutputStream().also { TeamSync(db).exportChanges(it) }.toByteArray()
    private fun join(): Pair<Long, Long> {
        val p = satellite.createProfile("Mario", "5678")
        TeamSync(satellite).joinAsSatellite(p, ByteArrayInputStream(state()), pw, "B")
        return p to TeamSync(satellite).status().warehouseId!!
    }
    private fun satVite(wh: Long) = satellite.items(wh).single { it.name == "Vite M8" }.id
    private fun roundTrip() {
        TeamSync(central).importChanges(ByteArrayInputStream(changes(satellite)))
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
    }
    private fun qty(db: StockDb, id: Long) = db.item(id)!!.quantity

    // 1 (grave): a satellite withdrawal refused by the central disappears in silence.
    @Test fun p01_satelliteWithdrawalSurvivesCentralReservation() {
        team(); val (_, wh) = join(); val sv = satVite(wh)
        StockPlanningDb(central).reserve(warehouse, vite, 8.0, "Commessa 1", "Nicola")
        satellite.movement(sv, -5.0, "Prelievo")
        roundTrip()
        assertTrue(TeamSync(satellite).status().conflicts.none { it.detail.contains("non l'ha applicato") })
        assertEquals("centrale", 5.0, qty(central, vite), 0.0)
        assertEquals("satellite", 5.0, qty(satellite, sv), 0.0)
    }
    @Test fun p01_satelliteIsToldWhenTheCentralRefusesItsWithdrawal() {
        team(); val (_, wh) = join(); val sv = satVite(wh)
        central.deleteItem(warehouse, vite)   // gone on the central meanwhile: the withdrawal cannot be applied
        satellite.movement(sv, -5.0, "Prelievo")
        roundTrip()
        val told = TeamSync(satellite).status().conflicts
        assertEquals(1, told.size)
        assertTrue(told.single().detail, told.single().detail.startsWith("Il centrale non l'ha applicato") && told.single().detail.contains("articolo sconosciuto"))
        // The same update again does not repeat it.
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
        assertEquals(1, TeamSync(satellite).status().conflicts.size)
    }
    @Test fun p01_withdrawalBeyondTheCentralStockStopsAtZeroAndIsReported() {
        team(); val (_, wh) = join(); val sv = satVite(wh)
        central.movement(vite, -8.0, "Prelievo")   // offline: both take the last pieces
        satellite.movement(sv, -5.0, "Prelievo")
        TeamSync(central).importChanges(ByteArrayInputStream(changes(satellite)))
        assertEquals(0.0, qty(central, vite), 0.0)
        assertTrue(TeamSync(central).status().conflicts.single().detail.contains("Ricontrolla l'inventario"))
    }

    // 4: a code edited by hand must stay scannable, and codes must not differ only by case.
    @Test fun p04_editedCodeWithSpaceStaysScannable() {
        val i = central.item(vite)!!
        try { central.updateItemDetails(warehouse, vite, i.name, i.category, i.minimum, i.unit, i.note, null, "", null, sku = "VITE M8") }
        catch (refused: IllegalArgumentException) { return }   // refusing it is fine too
        val sku = central.item(vite)!!.sku
        assertNotNull("codice '$sku' salvato ma non leggibile dallo scanner", ArticleCodes.parseScan(ArticleCodes.payload(warehouse, sku)))
    }
    @Test fun p04_codesDifferingOnlyByCaseAreRefused() {
        val other = central.addItem(warehouse, "Dado M8", "Ricambi", 4.0, 1.0, "pz", "")
        val a = central.item(vite)!!; val b = central.item(other)!!
        central.updateItemDetails(warehouse, vite, a.name, a.category, a.minimum, a.unit, a.note, null, "", null, sku = "abc-1")
        try {
            central.updateItemDetails(warehouse, other, b.name, b.category, b.minimum, b.unit, b.note, null, "", null, sku = "ABC-1")
            fail("accettati 'abc-1' e 'ABC-1': lo scanner li legge uguali")
        } catch (expected: IllegalArgumentException) {}
    }

    // 5: a transfer from the team site to a site outside the team must be refused on a satellite.
    @Test fun p05_satelliteTransferOutsideTheTeamIsRefused() {
        team(); val (p, wh) = join(); val sv = satVite(wh)
        val van = satellite.createWarehouse(p, "Furgone", "")
        val ops = OperationsDb(satellite)
        try {
            val t = ops.requestTransfer(wh, van, sv, 2.0, "Mario")
            ops.progressTransfer(t, "Mario", "SHIP", createMissing = false)
            fail("spedito fuori dalla squadra: giacenza satellite ${qty(satellite, sv)}")
        } catch (expected: IllegalArgumentException) {
        } catch (expected: IllegalStateException) {}
    }

    // 6: a satellite with no scope assigned must not become maintainer of everything.
    @Test fun p06_newSatelliteIsNotAMaintainerOfEverything() {
        team(); val (_, wh) = join()
        val edit = try { TeamSync(satellite).detailsEdit(satVite(wh)) } catch (refused: IllegalArgumentException) { null }
        assertNull("satellite senza reparto può modificare ogni scheda: $edit", edit)
    }

    // 7: a withdrawal with a free note is still consumption.
    @Test fun p07_withdrawalWithFreeNoteCountsAsConsumption() {
        central.movement(vite, -3.0, "Trasferito a linea 3")
        val u = central.usageSummary(warehouse, System.currentTimeMillis()).firstOrNull { it.itemId == vite }
        assertEquals("consumo", 3.0, u?.consumed30 ?: 0.0, 0.0)
        assertEquals("Nota: Trasferito a linea 3", central.movements(warehouse).first().note)
        // The app's own notes (undo) are still written as they are.
        central.movement(vite, 3.0, "Annullato: Prelievo 3 pz · Vite M8", system = true)
        assertEquals(0.0, central.usageSummary(warehouse, System.currentTimeMillis()).firstOrNull { it.itemId == vite }?.consumed30 ?: 0.0, 0.0)
    }

    // 8: CSV numbers must be plain decimals (the web refuses 1.0E7).
    @Test fun p08_csvExportWritesPlainNumbers() {
        central.reconcileQuantity(vite, 10_000_000.0, "Inventario")
        val csv = central.csv(warehouse)
        assertFalse("CSV con esponente:\n$csv", Regex("[0-9]E-?[0-9]").containsMatchIn(csv))
    }

    // 9: a count is the truth even below the reserved quantity, and survives a team exchange.
    @Test fun p09_countBelowReservationIsApplied() {
        StockPlanningDb(central).reserve(warehouse, vite, 6.0, "Commessa 1", "Nicola")
        try { central.reconcileQuantity(vite, 4.0, "Inventario") } catch (e: Exception) { fail("conteggio rifiutato: ${e.message}") }
        assertEquals(4.0, qty(central, vite), 0.0)
    }
    @Test fun p09_pendingCountSurvivesATeamExchange() {
        team(); val (_, wh) = join(); val sv = satVite(wh)
        val ops = OperationsDb(central)
        val count = ops.requestCount(warehouse, vite, 9.0, "Inventario", "Nicola")
        satellite.movement(sv, -1.0, "Prelievo")
        TeamSync(central).importChanges(ByteArrayInputStream(changes(satellite)))
        try { ops.finishCount(warehouse, count, true, "Nicola") } catch (e: Exception) { fail("conteggio annullato dallo scambio: ${e.message}") }
        assertEquals("contati 9, poi 1 prelevato dal satellite", 8.0, qty(central, vite), 0.0)
    }

    // 10: consumption on the satellite must match the central (no realignment counted as use).
    @Test fun p10_satelliteConsumptionMatchesCentral() {
        team(); val (_, wh) = join(); val sv = satVite(wh)
        central.reconcileQuantity(vite, 6.0, "Inventario")
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
        val now = System.currentTimeMillis()
        val c = central.usageSummary(warehouse, now).firstOrNull { it.itemId == vite }?.consumed30 ?: 0.0
        val s = satellite.usageSummary(wh, now).firstOrNull { it.itemId == sv }?.consumed30 ?: 0.0
        assertEquals("consumo centrale $c, satellite $s", c, s, 0.0)
    }

    // 11: an article with an active reservation must not be deleted silently.
    @Test fun p11_deleteWithActiveReservationIsRefused() {
        StockPlanningDb(central).reserve(warehouse, vite, 2.0, "Commessa 1", "Nicola")
        val refused = try { central.deleteItem(warehouse, vite); false } catch (e: IllegalArgumentException) { true } catch (e: IllegalStateException) { true }
        assertTrue("eliminato con prenotazione attiva", refused || central.item(vite) != null)
    }

    // 4: a typed code is stored as the scanner reads it.
    @Test fun p04_typedCodeIsStoredInCapitals() {
        val i = central.item(vite)!!
        central.updateItemDetails(warehouse, vite, i.name, i.category, i.minimum, i.unit, i.note, null, "", null, sku = "vite-m8")
        assertEquals("VITE-M8", central.item(vite)!!.sku)
        assertEquals(vite, ArticleCodes.findBySku(central.items(warehouse), ArticleCodes.parseScan(ArticleCodes.payload(warehouse, "VITE-M8"))!!.sku)?.id)
    }
    @Test fun p04_ambiguousOldCodesOpenNothingInsteadOfTheWrongArticle() {
        val a = central.item(vite)!!
        val items = listOf(a.copy(id = 1, sku = "abc-1"), a.copy(id = 2, sku = "Abc-1"))
        assertNull(ArticleCodes.findBySku(items, "ABC-1"))
        assertEquals(2L, ArticleCodes.findBySku(items + a.copy(id = 3, sku = "x"), "Abc-1")?.id)
    }
    // 6: a role given by the central reaches the satellite; satellites known before 4.34 keep theirs.
    @Test fun p06_roleFromTheCentralReachesTheSatellite() {
        team(); val (_, wh) = join()
        TeamSync(central).importChanges(ByteArrayInputStream(changes(satellite)))
        TeamSync(central).setScope("B", emptyList(), maintainer = true)
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
        assertEquals(DetailsEdit.REVIEW, TeamSync(satellite).detailsEdit(satVite(wh)))
        assertEquals(listOf(TeamSync.MAINTAINER), TeamSync(satellite).status().scope)
        // A maintainer of every category may load any article.
        satellite.movement(satVite(wh), 2.0, "Carico")
    }
    @Test fun p06_satellitesKnownBefore434KeepTheirPermissions() {
        team(); join()
        TeamSync(central).importChanges(ByteArrayInputStream(changes(satellite)))
        // As a 4.33 central left it: B known, no line for it, migration not run yet.
        central.writableDatabase.delete("team_sync_settings", "key IN ('scopes_written','scope:B')", null)
        central.close(); central = StockDb(RuntimeEnvironment.getApplication(), "a434_central.db")
        assertEquals(listOf(TeamSync.MAINTAINER), TeamSync(central).status().scopes["B"])
        // Once only: a phone that joins later starts with «Solo prelievo».
        central.close(); central = StockDb(RuntimeEnvironment.getApplication(), "a434_central.db")
        assertNull(TeamSync(central).status().scopes["C"])
    }
    @Test fun p06_newSatelliteCanOnlyWithdraw() {
        team(); val (_, wh) = join()
        assertEquals(listOf(TeamSync.PICK_ONLY), TeamSync(satellite).status().scope)
        satellite.movement(satVite(wh), -1.0, "Prelievo")
        try { satellite.movement(satVite(wh), 1.0, "Carico"); fail("carico accettato senza un ruolo") } catch (expected: Exception) {}
    }
    // 12: what the shelf did not have stays in the guided pick list.
    @Test fun p12_partialPickKeepsWhatIsMissing() {
        val line = PickLine(vite, 5.0)
        val after = PickLists.taken(listOf(line, PickLine(99, 1.0)), line, 3.0)
        val rest = after.single { it.itemId == vite }
        assertEquals(2.0, rest.quantity, 0.0); assertTrue(rest.skipped); assertFalse(rest.done)
        assertTrue(PickLists.taken(listOf(line), line, 5.0).isEmpty())
    }
    // 13: tags are written with Ubicora's own type and old text tags are still read.
    @Test fun p13_tagsUseUbicoraOwnType() {
        val record = NfcLabels.message("OFFICINA-STOCK:1:W1:RIC-000001").records.single()
        assertEquals(NfcLabels.MIME, String(record.toMimeType().toByteArray()))
        assertEquals("OFFICINA-STOCK:1:W1:RIC-000001", NfcLabels.text(record))
        assertEquals("RIC-000001", NfcLabels.text(android.nfc.NdefRecord.createTextRecord("it", "RIC-000001")))
    }
}
