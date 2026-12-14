package com.officinastock.app

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The whole app on a real Android (emulator, encrypted archive): first start, demo warehouse,
 * every main screen, team central with the invite QR, then the app closed and opened again
 * (the archive is closed with the screen and must reopen intact). Clean install only.
 */
@RunWith(AndroidJUnit4::class)
class AppTourDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun cleanInstall() { StockDb.closeShared(); context.deleteDatabase("officina_stock_native4.db") }
    @After fun leaveClean() { scenario?.close(); StockDb.closeShared(); context.deleteDatabase("officina_stock_native4.db") }

    private fun <T> onModel(block: (StockViewModel) -> T): T {
        var result: Result<T>? = null
        scenario!!.onActivity { result = runCatching { block(ViewModelProvider(it)[StockViewModel::class.java]) } }
        return result!!.getOrThrow()
    }
    /** The map and team screens animate forever: the clock is advanced by hand, never left to idle. */
    /**
     * Clicks the button [text] in the lazy list of the screen. The clock is paused (endless animations), so the
     * list is moved with ScrollToIndex, which jumps without animating; ScrollBy would animate and never end.
     */
    private fun clickInList(text: String) {
        val list = compose.onAllNodes(hasScrollToIndexAction()).onFirst()
        var index = 0
        while (compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) {
            val moved = index < 40 && runCatching { list.performScrollToIndex(index++) }.isSuccess
            assertTrue("Non trovo '$text'. Sullo schermo: " + visibleWords().joinToString(" | "), moved)
            compose.mainClock.advanceTimeByFrame()
        }
        compose.onAllNodesWithText(text).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    }
    /** The words on screen, short enough for the 700-character CI annotation. */
    private fun visibleWords() = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
        generateSequence(listOf(root)) { level -> level.flatMap { it.children }.ifEmpty { null } }.flatten()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } + listOfNotNull(it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()) }
    }
    private fun waitFor(what: String, timeoutMs: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            assertTrue("Tempo scaduto: $what. Sullo schermo: " + runCatching { visibleWords().joinToString(" | ") }.getOrDefault("?"), System.currentTimeMillis() < end)
            compose.mainClock.advanceTimeBy(100); Thread.sleep(50)
        }
    }
    private fun settle(what: String) = waitFor(what) { onModel { it.ui.initialized && !it.ui.busy } }
    private fun shown(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun tab(label: String) {
        compose.onAllNodesWithContentDescription(label, useUnmergedTree = true).onFirst().performClick()
        settle("scheda $label")
        assertNull("Errore nella scheda $label", onModel { it.ui.message }?.takeIf { it.contains("errore", true) })
    }

    @Test fun firstStartDemoScreensQrAndReopen() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.mainClock.autoAdvance = false
        waitFor("schermata iniziale") { shown("Crea azienda") }
        compose.onNodeWithText("Nome dell'azienda (es. Officina Rossi)").performTextInput("Azienda prova")
        compose.onNodeWithText("PIN locale · 4–8 cifre").performTextInput("1234")
        // With the keyboard up the button can sit below the fold: the click goes through its semantics, not a screen point.
        compose.onNodeWithText("Crea azienda").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("creazione azienda") { shown("Dove lavoriamo?") }

        onModel { it.createWarehouse("Magazzino prova", "Sede") }; settle("magazzino")
        onModel { it.seedDemo() }; settle("dati demo")
        assertTrue("Archivio cifrato sul telefono", onModel { it.archiveEncrypted })
        val items = onModel { it.ui.items.size }
        assertTrue("Dati demo caricati", items > 0 && onModel { it.ui.placements.isNotEmpty() })
        onModel { it.dismissMessage() }

        for (label in listOf("Articoli", "Mappa", "Squadra", "Oggi")) tab(label)


        onModel { it.becomeTeamCentral("squadra-prova-2026") }; settle("telefono centrale")
        onModel { it.ui }.let { u -> assertTrue("Non è diventato centrale (${u.team.role}): ${u.message}", u.team.role==TeamRole.CENTRAL && u.team.covers(u.warehouse?.id)) }
        onModel { it.dismissMessage() }
        tab("Squadra")
        clickInList("QR per collegare un nuovo telefono")
        waitFor("QR di invito") { compose.onAllNodesWithContentDescription("QR di collegamento").fetchSemanticsNodes().isNotEmpty() }
        assertFalse(shown("QR non disponibile"))

        // 4.27.0: typing in the map search crashed the app on a phone.
        tab("Mappa")
        val name = onModel { m -> m.ui.items.first { it.placementId != null }.name }
        // Text input needs the field focused and the keyboard up: let the clock run for this step only.
        compose.mainClock.autoAdvance = true
        compose.onAllNodes(hasSetTextAction()).onFirst().performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(name.take(4))
        compose.mainClock.autoAdvance = false
        repeat(40) { compose.mainClock.advanceTimeBy(50); Thread.sleep(20) }
        waitFor("risultati della ricerca sulla mappa") { shown(name) }
        compose.onAllNodesWithText(name, useUnmergedTree = true).onFirst().performClick()
        repeat(60) { compose.mainClock.advanceTimeBy(50); Thread.sleep(20) }
        assertTrue("Mappa ancora aperta dopo la ricerca", shown(name))

        // Closing the app closes the archive; opening it again must find the company and no archive problem.
        scenario!!.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.mainClock.autoAdvance = false
        waitFor("riapertura") { shown("Azienda prova") }
        assertNull("Archivio dopo la riapertura", DbCipher.lastProblem)
        assertTrue(onModel { it.archiveEncrypted })
    }
}
