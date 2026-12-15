package com.officinastock.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * 4.29.2: the camera permission, also after «Non chiedere più». Android then drops every new request without
 * showing anything, so [request] opens the app's permission page instead; coming back to the app checks it again.
 */
internal class CameraAccess(val granted: Boolean, val blocked: Boolean, val request: () -> Unit)

@Composable internal fun rememberCameraAccess(askAtStart: Boolean, onResult: (Boolean) -> Unit = {}): CameraAccess {
    val context = LocalContext.current
    fun has() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has()) }
    // 4.30: kept on disk, not only for this screen: after the app is reopened the first tap already opens the settings.
    val prefs = remember { context.getSharedPreferences("camera_access", Context.MODE_PRIVATE) }
    var blocked by remember { mutableStateOf(prefs.getBoolean("blocked", false)) }
    fun setBlocked(value: Boolean) { blocked = value; prefs.edit().putBoolean("blocked", value).apply() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        setBlocked(!ok && cameraRefusedForGood(context))
        onResult(ok)
    }
    LifecycleResumeEffect(Unit) {
        granted = has(); if (granted && blocked) setBlocked(false)
        onPauseOrDispose { }
    }
    if (askAtStart) LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    return CameraAccess(granted, blocked) {
        if (blocked) runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else launcher.launch(Manifest.permission.CAMERA)
    }
}

/** Refused with no explanation to show: that is how Android reports «Non chiedere più» right after a request. */
internal fun cameraRefusedForGood(context: Context): Boolean {
    var c: Context? = context
    while (c is ContextWrapper && c !is Activity) c = c.baseContext
    val activity = c as? Activity ?: return false
    return !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
}
