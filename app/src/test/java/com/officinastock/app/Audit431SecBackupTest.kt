package com.officinastock.app

import android.net.Uri
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream

/** 4.31: a backup carries no PIN verifier and no readable team password. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class Audit431SecBackupTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: StockDb
    private lateinit var file: File

    @Before fun prepare() {
        context.deleteDatabase("officina_stock_native4.db")
        db = StockDb(context)
        file = File(context.cacheDir, "audit431-${UUID.randomUUID()}.osbackup")
    }
    @After fun clean() { db.close(); file.delete() }

    private fun clearText(): String = BackupCipher.decrypt(file.inputStream().buffered(), "password-test-1234").use { clear ->
        ZipInputStream(clear).let { zip -> buildString { while (zip.nextEntry != null) append(zip.readBytes().toString(Charsets.UTF_8)) } }
    }

    @Test fun aRestoredProfileWaitsForANewPin() {
        val profile = db.createProfile("Officina", "1234")
        val archive = BackupArchive(context, db)
        assertFalse(archive.pinPending(profile))
        archive.export(Uri.fromFile(file), "password-test-1234")
        val text = clearText()
        assertFalse(text.contains("verifier"))
        assertFalse(text.contains("\"salt\""))
        archive.restore(Uri.fromFile(file), "password-test-1234")
        assertTrue(archive.pinPending(profile))
        assertFalse(db.authenticate(profile, "1234"))          // the old PIN is not in the backup
        assertTrue(archive.setRestoredPin(profile, "4321"))
        assertFalse(archive.pinPending(profile))
        assertTrue(db.authenticate(profile, "4321"))
        assertFalse(archive.setRestoredPin(profile, "9999"))    // only once: then the normal PIN rules
        assertTrue(db.authenticate(profile, "4321"))
    }

    @Test fun aTeamPasswordThatCouldNotBeSealedStaysOutOfTheBackup() {
        db.createProfile("Officina", "1234")
        db.writableDatabase.execSQL("INSERT OR REPLACE INTO team_sync_settings(key,value) VALUES('password','segreta-in-chiaro')")
        BackupArchive(context, db).export(Uri.fromFile(file), "password-test-1234")
        assertFalse(clearText().contains("segreta-in-chiaro"))
    }
}
