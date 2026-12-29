package com.example.ui.components

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.R
import java.io.File
import java.util.UUID

internal fun createCameraTempPhotoFile(context: Context): File {
    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
    return File(dir, "capture_${System.currentTimeMillis()}_${UUID.randomUUID()}.jpg")
}

internal fun createCameraCaptureUri(context: Context, tempFile: File): Uri {
    return FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        tempFile
    )
}

internal fun restorePendingCameraCapture(context: Context, filePath: String?): Pair<File, Uri>? {
    if (filePath.isNullOrBlank()) return null
    val file = File(filePath)
    if (!file.exists() || !file.isFile || file.length() <= 0L) return null
    val uri = runCatching { createCameraCaptureUri(context, file) }.getOrNull() ?: return null
    return file to uri
}

internal fun deleteCameraTempFileQuietly(file: File?) {
    if (file == null) return
    runCatching {
        if (file.exists()) {
            file.delete()
        }
    }
}

internal fun hasAvailableCameraApp(context: Context): Boolean {
    return runCatching {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        intent.resolveActivity(context.packageManager) != null
    }.getOrDefault(false)
}

internal fun isCameraPermissionDeclaredInManifest(context: Context): Boolean {
    return runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        info.requestedPermissions?.any { it == Manifest.permission.CAMERA } == true
    }.getOrDefault(false)
}

internal fun hasCameraPermission(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED
}

internal fun requiresRuntimeCameraPermission(context: Context): Boolean {
    return isCameraPermissionDeclaredInManifest(context) && !hasCameraPermission(context)
}

@Stable
internal class SafePhotoCaptureController(
    private val launchGalleryAction: (String?) -> Unit,
    private val launchCameraAction: (String?) -> Unit
) {
    fun launchGallery(targetJournalId: String? = null) {
        launchGalleryAction(targetJournalId)
    }

    fun launchCamera(targetJournalId: String? = null) {
        launchCameraAction(targetJournalId)
    }
}

/**
 * Shared, process-death-resilient photo capture & gallery picker controller used by
 * Canvas, Space Shelf HUD, and Pages Grid HUD.
 *
 * Persists [pendingCameraFilePath] and [pendingTargetJournalId] via [rememberSaveable]
 * so launching the external system camera survives activity/process recreation cleanly.
 * Validates camera app availability and runtime CAMERA permission before creating temp files,
 * and cleans up temp files on cancellation or error.
 */
@Composable
internal fun rememberSafePhotoCaptureController(
    onGalleryPicked: (targetJournalId: String?, uri: Uri) -> Unit,
    onCameraCaptured: (targetJournalId: String?, uri: Uri, cleanupTempFile: () -> Unit) -> Unit,
    onShowMessage: (String) -> Unit
): SafePhotoCaptureController {
    val context = LocalContext.current
    val latestOnGalleryPicked by rememberUpdatedState(onGalleryPicked)
    val latestOnCameraCaptured by rememberUpdatedState(onCameraCaptured)
    val latestOnShowMessage by rememberUpdatedState(onShowMessage)

    var pendingCameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingTargetJournalId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingGalleryTargetJournalId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPermissionTargetJournalId by rememberSaveable { mutableStateOf<String?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val targetJournalId = pendingGalleryTargetJournalId
        pendingGalleryTargetJournalId = null
        if (uri != null) {
            latestOnGalleryPicked(targetJournalId, uri)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val path = pendingCameraFilePath
        val targetJournalId = pendingTargetJournalId
        pendingCameraFilePath = null
        pendingTargetJournalId = null
        val restored = if (success) restorePendingCameraCapture(context, path) else null
        if (restored != null) {
            val (capturedFile, captureUri) = restored
            latestOnCameraCaptured(targetJournalId, captureUri) {
                deleteCameraTempFileQuietly(capturedFile)
            }
        } else {
            deleteCameraTempFileQuietly(path?.let { File(it) })
            latestOnShowMessage(context.getString(R.string.camera_capture_cancelled))
        }
    }

    fun launchCameraAfterPermissionCheck(targetJournalId: String?) {
        val createdFile = runCatching { createCameraTempPhotoFile(context) }.getOrNull()
        if (createdFile == null) {
            latestOnShowMessage(context.getString(R.string.camera_temp_file_failed))
            return
        }
        val captureUri = runCatching { createCameraCaptureUri(context, createdFile) }.getOrNull()
        if (captureUri == null) {
            deleteCameraTempFileQuietly(createdFile)
            latestOnShowMessage(context.getString(R.string.camera_uri_init_failed))
            return
        }
        pendingCameraFilePath = createdFile.absolutePath
        pendingTargetJournalId = targetJournalId
        runCatching {
            cameraLauncher.launch(captureUri)
        }.onFailure { error ->
            pendingCameraFilePath = null
            pendingTargetJournalId = null
            deleteCameraTempFileQuietly(createdFile)
            val message = when (error) {
                is ActivityNotFoundException -> context.getString(R.string.camera_no_app_available)
                is SecurityException -> context.getString(R.string.camera_permission_denied)
                else -> context.getString(R.string.camera_launch_failed)
            }
            latestOnShowMessage(message)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val targetJournalId = pendingPermissionTargetJournalId
        pendingPermissionTargetJournalId = null
        if (granted) {
            if (!hasAvailableCameraApp(context)) {
                latestOnShowMessage(context.getString(R.string.camera_no_app_available))
                return@rememberLauncherForActivityResult
            }
            launchCameraAfterPermissionCheck(targetJournalId)
        } else {
            deleteCameraTempFileQuietly(pendingCameraFilePath?.let { File(it) })
            pendingCameraFilePath = null
            pendingTargetJournalId = null
            latestOnShowMessage(context.getString(R.string.camera_permission_denied))
        }
    }

    val launchGallery: (String?) -> Unit = { targetJournalId ->
        pendingGalleryTargetJournalId = targetJournalId
        runCatching {
            galleryLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }.onFailure {
            pendingGalleryTargetJournalId = null
            latestOnShowMessage(context.getString(R.string.camera_gallery_launch_failed))
        }
    }

    val launchCamera: (String?) -> Unit = { targetJournalId ->
        if (!hasAvailableCameraApp(context)) {
            latestOnShowMessage(context.getString(R.string.camera_no_app_available))
        } else if (requiresRuntimeCameraPermission(context)) {
            pendingPermissionTargetJournalId = targetJournalId
            runCatching {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }.onFailure {
                pendingPermissionTargetJournalId = null
                latestOnShowMessage(context.getString(R.string.camera_permission_denied))
            }
        } else {
            launchCameraAfterPermissionCheck(targetJournalId)
        }
    }

    return remember(launchGallery, launchCamera) {
        SafePhotoCaptureController(
            launchGalleryAction = launchGallery,
            launchCameraAction = launchCamera
        )
    }
}
