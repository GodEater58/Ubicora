package com.officinastock.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** 4.31 audit: peer identity, absurd numbering, retained outbox, state counter, malformed events, stale snapshots, conflict dismissal. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class Audit431SyncTeamTest {
    private val pw = "squadra-2026"
    private lateinit var central: StockDb
    private lateinit var satellite: StockDb
    private lateinit var other: StockDb
    private var warehouse = 0L

    @Before fun setup() {
        val c = RuntimeEnvironment.getApplication()
        for (n in listOf("a431_central.db", "a431_b.db", "a431_c.db")) c.deleteDatabase(n)
        c.getSharedPreferences("login_attempts", Context.MODE_PRIVATE).edit().clear().commit()
        central = StockDb(c, "a431_central.db"); satellite = StockDb(c, "a431_b.db"); other = StockDb(c, "a431_c.db")
        val profile = central.createProfile("Nicola", "1234")
        warehouse = central.createWarehouse(profile, "Officina", "Rovigo")
        central.addItem(warehouse, "Vite M8", "Ricambi", 10.0, 2.0, "pz", "")
        TeamSync(central).becomeCentral(warehouse, pw)
    }
    @After fun close() { central.close(); satellite.close(); other.close() }

    private fun state(): ByteArray = ByteArrayOutputStream().also { TeamSync(central).exportState(it) }.toByteArray()
    private fun changes(db: StockDb): ByteArray = ByteArrayOutputStream().also { TeamSync(db).exportChanges(it) }.toByteArray()
    private fun join(db: StockDb, letter: String): Long {
        TeamSync(db).joinAsSatellite(db.createProfile("Mario", "5678"), ByteArrayInputStream(state()), pw, letter)
        return TeamSync(db).status().warehouseId!!
    }
    private fun qty(db: StockDb, wh: Long) = db.items(wh).single { it.name == "Vite M8" }.quantity
    private fun importCh(bytes: ByteArray) = TeamSync(central).importChanges(ByteArrayInputStream(bytes))
    private fun rejects(block: () -> Unit) { try { block(); fail("accettato") } catch (expected: IllegalArgumentException) {} }

    /** Opens a team file, lets [edit] change its JSON, seals it again (what an old or hostile phone could send). */
    private fun rewrite(bytes: ByteArray, edit: (JSONObject) -> Unit): ByteArray {
        val json = JSONObject(GZIPInputStream(BackupCipher.decrypt(ByteArrayInputStream(bytes), pw)).use { String(it.readBytes(), Charsets.UTF_8) })
        edit(json)
        val out = ByteArrayOutputStream()
        BackupCipher.encrypt(out, pw).use { enc -> GZIPOutputStream(enc).use { it.write(json.toString().toByteArray(Charsets.UTF_8)) } }
        return out.toByteArray()
    }
    private fun move(item: String, delta: Double, seq: Long, kind: String = "MOVE") =
        JSONObject().put("seq", seq).put("kind", kind).put("item", item).put("delta", delta).put("note", "Prelievo").put("at", System.currentTimeMillis())
    private fun viteUid() = central.readableDatabase.rawQuery("SELECT uid FROM items", null).use { it.moveToFirst(); it.getString(0) }
    private fun deviceOf(letter: String) = central.readableDatabase.rawQuery("SELECT device_uid FROM team_sync_peers WHERE letter=?", arrayOf(letter))
        .use { it.moveToFirst(); it.getString(0) }

    @Test fun aPhoneCannotSpeakForAnotherOne() {
        val whB = join(satellite, "B"); join(other, "C")
        satellite.movement(satellite.items(whB).single().id, -1.0, "Prelievo")
        importCh(changes(satellite))
        // C copies B's public uid and letter, with a secret of its own.
        val forged = rewrite(changes(other)) { it.put("device_uid", deviceOf("B")).put("letter", "B") }
        rejects { importCh(forged) }
        // Without any secret (what an impersonator, not an old phone, would do) it is refused as well.
        rejects { importCh(rewrite(changes(satellite)) { it.remove("secret") }) }
        // The real phone still works.
        satellite.movement(satellite.items(whB).single().id, -1.0, "Prelievo")
        assertEquals(1, importCh(changes(satellite)).movements)
    }

    @Test fun anOldSatelliteWithoutSecretIsPinnedByTheFirstSecretItSends() {
        val whB = join(satellite, "B")
        satellite.movement(satellite.items(whB).single().id, -1.0, "Prelievo")
        assertEquals(1, importCh(rewrite(changes(satellite)) { it.remove("secret") }).movements)   // 4.30 file
        satellite.movement(satellite.items(whB).single().id, -1.0, "Prelievo")
        assertEquals(1, importCh(changes(satellite)).movements)                                       // 4.31 file: pinned now
        rejects { importCh(rewrite(changes(satellite)) { it.remove("secret") }) }
        // The owner can release a phone that lost its key.
        TeamSync(central).resetPeerKey("B")
        satellite.movement(satellite.items(whB).single().id, -1.0, "Prelievo")
        assertEquals(1, importCh(rewrite(changes(satellite)) { it.remove("secret") }).movements)
    }

    @Test fun anAbsurdSequenceNumberDoesNotSilenceTheRealChanges() {
        val whB = join(satellite, "B")
        val vite = satellite.items(whB).single().id
        satellite.movement(vite, -1.0, "Prelievo")
        val poisoned = rewrite(changes(satellite)) { j -> j.getJSONArray("events").put(move(viteUid(), -1.0, Long.MAX_VALUE / 2)) }
        val r = importCh(poisoned)
        assertEquals(1, r.movements); assertEquals(1, r.conflicts)
        satellite.movement(vite, -1.0, "Prelievo")
        assertEquals(1, importCh(changes(satellite)).movements)
        assertEquals(8.0, qty(central, warehouse), 0.0)
    }

    @Test fun aMalformedOrUnknownEventIsNotedAndTheRestOfTheFileStillCounts() {
        val whB = join(satellite, "B")
        satellite.movement(satellite.items(whB).single().id, -2.0, "Prelievo")
        val file = rewrite(changes(satellite)) { j ->
            val big = System.currentTimeMillis() - 1000
            j.getJSONArray("events").put(JSONObject().put("seq", big).put("kind", "FUTURE"))
            j.getJSONArray("events").put(JSONObject().put("seq", big + 1).put("kind", "MOVE").put("item", viteUid()))   // no delta
            j.put("edits", JSONArray().put(JSONObject().put("uid", "x")))
        }
        val r = importCh(file)
        assertEquals(1, r.movements); assertTrue(r.conflicts >= 3)
        assertEquals(8.0, qty(central, warehouse), 0.0)
        assertEquals(0, importCh(file).movements)   // numbering moved past the bad ones
        rejects { importCh(ByteArray(40) { 7 }) }   // a corrupt file is still a whole-file error
    }

    @Test fun movementsConfirmedByARestoredCentralAreSentAgain() {
        val whB = join(satellite, "B")
        satellite.movement(satellite.items(whB).single().id, -3.0, "Prelievo")
        importCh(changes(satellite))
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
        assertEquals(0, TeamSync(satellite).status().pending)
        assertEquals(7.0, qty(central, warehouse), 0.0)
        // The central goes back to an archive from before the movement arrived.
        central.writableDatabase.execSQL("UPDATE items SET quantity=10")
        central.writableDatabase.execSQL("UPDATE team_sync_peers SET processed_seq=0")
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
        assertEquals(1, TeamSync(satellite).status().pending)
        assertEquals(7.0, qty(satellite, whB), 0.0)                       // still counted on top of the central's state
        assertEquals(1, importCh(changes(satellite)).movements)
        assertEquals(7.0, qty(central, warehouse), 0.0)
    }

    @Test fun aCentralWithItsClockBehindDoesNotBlockTheSatellites() {
        join(satellite, "B")
        val first = state(); val second = state()
        val behind = rewrite(second) { it.put("created_at", it.getLong("created_at") - 3 * 86_400_000L) }
        TeamSync(satellite).importState(ByteArrayInputStream(first))
        TeamSync(satellite).importState(ByteArrayInputStream(behind))     // counter is higher: accepted
        rejects { TeamSync(satellite).importState(ByteArrayInputStream(first)) }   // really older
    }

    @Test fun anOlderChangesFileDoesNotRewriteTheLoansOfTheNewerOne() {
        val whB = join(satellite, "B")
        satellite.movement(satellite.items(whB).single().id, -1.0, "Prelievo")
        val base = changes(satellite)
        fun loan(n: Int) = JSONArray().apply { repeat(n) { put(JSONObject().put("letter", "B").put("item", viteUid()).put("borrower", "Luca").put("quantity", 1.0).put("at", 1L)) } }
        val newer = rewrite(base) { it.put("created_at", it.getLong("created_at") + 10_000).put("loans", loan(2)) }
        val older = rewrite(base) { it.put("loans", loan(1)) }
        importCh(newer); importCh(older)
        assertEquals(2, TeamSync(central).status().loans.size)
    }

    @Test fun dismissingAMovementConflictDoesNotReleaseTheHeldDeletions() {
        val dado = central.addItem(warehouse, "Dado M8", "Ricambi", 5.0, 1.0, "pz", "")
        val wh = join(satellite, "B")
        central.writableDatabase.execSQL("DELETE FROM items WHERE id=?", arrayOf(dado))
        central.writableDatabase.execSQL("UPDATE team_sync_settings SET value='restored' WHERE key='epoch'")
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
        satellite.writableDatabase.execSQL("INSERT INTO team_sync_conflicts(letter,item,detail,created_at) VALUES('B','Vite','prelievo non applicato',1)")
        val conflicts = TeamSync(satellite).status().conflicts
        val ordinary = conflicts.single { it.letter == "B" }.id
        TeamSync(satellite).dismissConflicts(listOf(ordinary))
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
        assertEquals(2, satellite.items(wh).size)                          // still on hold
        TeamSync(satellite).dismissConflicts(conflicts.filter { it.letter == "A" }.map { it.id })
        TeamSync(satellite).importState(ByteArrayInputStream(state()))
        assertEquals(1, satellite.items(wh).size)
    }
}
