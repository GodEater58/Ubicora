package com.officinastock.app

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 4.21.1: sign in with the fingerprint instead of the PIN, profile by profile, on this phone only.
 *
 * Turning it on creates a key in the Android Keystore that can be used only right after a strong
 * biometric check and that Android deletes when a new fingerprint is enrolled. A random secret is
 * sealed with it; signing in means opening that secret again, so a fingerprint the phone did not
 * verify can never sign in. The PIN keeps working and stays the way back (after 5 wrong fingerprints,
 * after a new fingerprint is added, on another phone).
 */
object BiometricLogin {
    private const val PREFS = "ubicora_biometric"
    private const val KEYSTORE = "AndroidKeyStore"
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun alias(profileId: Long) = "ubicora_fingerprint_$profileId"
    private val enc = Base64.getEncoder(); private val dec = Base64.getDecoder()

    /** The phone has a fingerprint (or another strong biometric) enrolled and usable now. */
    fun available(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    fun enabled(context: Context, profileId: Long): Boolean = prefs(context).contains("p$profileId")

    /** The PIN is asked again when its last use is older than this, even with the fingerprint on. */
    const val PIN_EVERY_MS = 7L * 24 * 60 * 60 * 1000
    /** Called after every correct PIN: the 7 days start again. */
    fun pinUsed(context: Context, profileId: Long, now: Long = System.currentTimeMillis()) {
        val awake = observe(context, now, force = true)
        prefs(context).edit().putLong("pin_at_$profileId", now).putLong("pin_up_$profileId", android.os.SystemClock.elapsedRealtime())
            .putInt("pin_boot_$profileId", bootCount(context)).putLong("pin_awake_$profileId", awake).apply()
    }
    /** 4.31: called each time the app comes to the front: keeps the latest wall time and the awake time up to date. */
    fun noteClock(context: Context) { observe(context, System.currentTimeMillis(), force = true) }
    /**
     * 4.31: records the latest wall time seen and adds the monotonic time passed since the last call to a
     * counter kept across reboots ([awakeAfter]); returns that counter. Writes at most once a minute unless [force].
     */
    private fun observe(context: Context, now: Long, force: Boolean): Long {
        val p = prefs(context)
        val boot = bootCount(context); val up = android.os.SystemClock.elapsedRealtime()
        val before = p.getLong("awake", 0L); val seen = p.getLong("clock_seen", 0L); val lastBoot = p.getInt("awake_boot", -2)
        val awake = awakeAfter(before, lastBoot, p.getLong("awake_up", -1L), boot, up)
        if (force || boot != lastBoot || now > seen + 60_000L || awake > before + 60_000L)
            p.edit().putLong("clock_seen", maxOf(seen, now)).putLong("awake", awake).putInt("awake_boot", boot).putLong("awake_up", up).apply()
        return awake
    }
    /**
     * 4.31: time that surely passed, on the monotonic clock nobody can set: in the same boot the exact
     * difference; after a reboot at least the time since the phone started. It only grows.
     */
    internal fun awakeAfter(awake: Long, lastBoot: Int, lastUp: Long, boot: Int, up: Long): Long =
        if (lastUp >= 0L && up >= lastUp && (boot < 0 || boot == lastBoot)) awake + (up - lastUp)
        else awake + up.coerceAtLeast(0L)
    private fun bootCount(context: Context) =
        android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
    /**
     * True when the fingerprint may be used now: the PIN was typed in the last 7 days. A clock moved
     * back before the last PIN also asks for the PIN, so changing the date does not stretch the 7 days.
     */
    fun pinStillFresh(context: Context, profileId: Long, now: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(context)
        val seen = p.getLong("clock_seen", 0L)
        val awake = observe(context, now, force = false)   // called from composition: writes at most once a minute
        val boot = bootCount(context)
        return pinFresh(p.getLong("pin_at_$profileId", 0L), now, seen,
            p.getInt("pin_boot_$profileId", -2), boot, p.getLong("pin_up_$profileId", -1L), android.os.SystemClock.elapsedRealtime()) &&
            awakeFresh(p.getLong("pin_awake_$profileId", -1L), awake)
    }
    /**
     * 4.31: after a reboot the date can be set back to just after the last time seen, again and again. The
     * awake time counted since the PIN cannot: it must be under 7 days too. A PIN typed before 4.31 has no
     * count yet ([pinAwake] -1): the PIN is asked once.
     */
    internal fun awakeFresh(pinAwake: Long, awake: Long): Boolean =
        pinAwake >= 0L && awake >= pinAwake && awake - pinAwake < PIN_EVERY_MS
    /**
     * 4.27: the date alone can be moved back to just after the last PIN over and over. Two more checks:
     * the wall clock may never go back more than [CLOCK_SLACK_MS] below the latest time this phone has seen,
     * and in the same boot the monotonic clock (which nobody can set) must also be under 7 days.
     */
    internal fun pinFresh(last: Long, now: Long, seen: Long, pinBoot: Int, boot: Int, pinUp: Long, up: Long): Boolean {
        if (last <= 0L || now < last || now - last >= PIN_EVERY_MS) return false
        if (now < seen - CLOCK_SLACK_MS) return false
        if (boot >= 0 && boot == pinBoot && pinUp >= 0L && (up < pinUp || up - pinUp >= PIN_EVERY_MS)) return false
        return true
    }
    /** Network time corrections move the clock back by seconds, never by minutes. */
    private const val CLOCK_SLACK_MS = 10L * 60 * 1000

    fun disable(context: Context, profileId: Long) {
        prefs(context).edit().remove("p$profileId").apply()   // the date of the last PIN stays
        runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(alias(profileId)) }
    }

    /**
     * 4.21.2: after a backup is restored the profile ids belong to another archive: every fingerprint
     * and every "PIN typed recently" date of this phone is dropped, so nobody enters a profile without its PIN.
     */
    fun forgetAll(context: Context) {
        val ids = prefs(context).all.keys.mapNotNull { k -> k.removePrefix("pin_at_").removePrefix("p").toLongOrNull() }.toSet()
        prefs(context).edit().clear().commit()
        runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.let { ks -> ids.forEach { ks.deleteEntry(alias(it)) } } }
    }

    private fun newKey(profileId: Long): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias(profileId), KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG) }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }
    private fun key(profileId: Long): SecretKey? =
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(alias(profileId), null) as? SecretKey

    /** Turns the fingerprint on for [profileId]: asks for it once, then remembers it. [done] gets null or the reason it failed. */
    fun enable(activity: FragmentActivity, profileId: Long, profileName: String, done: (String?) -> Unit) {
        val cipher = runCatching { Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, newKey(profileId)) } }
            .getOrElse { done("Impronta non disponibile su questo telefono"); return }
        prompt(activity, cipher, "Attiva l'impronta", "Per accedere a $profileName", "Annulla", { c ->
            val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val sealed = c.doFinal(secret)
            prefs(activity).edit().putString("p$profileId", enc.encodeToString(c.iv) + ":" + enc.encodeToString(sealed)).apply()
            done(null)
        }, { error -> disable(activity, profileId); done(error) })
    }

    /**
     * Signs in [profileId] with the fingerprint. [usePin]: the person chose the PIN, or the fingerprint
     * can no longer be used (then [reason] says why and the fingerprint is turned off).
     */
    fun unlock(activity: FragmentActivity, profileId: Long, profileName: String, onSuccess: () -> Unit, usePin: (String?) -> Unit) {
        val stored = prefs(activity).getString("p$profileId", null)?.split(':')
        val cipher = runCatching {
            require(stored != null && stored.size == 2)
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, requireNotNull(key(profileId)), GCMParameterSpec(128, dec.decode(stored[0])))
            }
        }.getOrElse { e ->
            // 4.21.2: only a key that can never work again is deleted (new fingerprint enrolled, key
            // or sealed data missing). A passing Keystore error must not turn the fingerprint off.
            val gone = e is KeyPermanentlyInvalidatedException || e is IllegalArgumentException
            if (gone) disable(activity, profileId)
            usePin(when {
                e is KeyPermanentlyInvalidatedException -> "Le impronte del telefono sono cambiate: accedi con il PIN e riattiva l'impronta"
                gone -> "Impronta non più disponibile: accedi con il PIN"
                else -> "Impronta momentaneamente non disponibile: accedi con il PIN"
            })
            return
        }
        prompt(activity, cipher, "Accedi a $profileName", "Appoggia il dito sul sensore", "Usa il PIN", { c ->
            c.doFinal(dec.decode(stored!![1]))   // throws unless this very fingerprint check unlocked the key
            onSuccess()
        }, { error -> usePin(error) })
    }

    private fun prompt(activity: FragmentActivity, cipher: Cipher, title: String, subtitle: String, negative: String,
                       success: (Cipher) -> Unit, failure: (String?) -> Unit) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val c = result.cryptoObject?.cipher
                if (c == null) { failure("Impronta non verificata"); return }
                runCatching { success(c) }.onFailure { failure("Impronta non verificata") }
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                // Cancelled or "Usa il PIN": no message, the PIN field opens. Anything else is said.
                val quiet = errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON || errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                failure(if (quiet) null else errString.toString())
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle(subtitle)
            .setNegativeButtonText(negative).setAllowedAuthenticators(BIOMETRIC_STRONG).build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }
}

/** The activity behind a Compose context (dialogs wrap it). */
tailrec fun Context.fragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.fragmentActivity()
    else -> null
}
