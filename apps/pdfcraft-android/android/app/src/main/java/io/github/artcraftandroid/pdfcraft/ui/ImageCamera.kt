package io.github.artcraftandroid.pdfcraft.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.artcraftandroid.pdfcraft.R
import java.io.File

/**
 * The photo for Edit PDF's Add image, taken with the phone's camera app. Android refuses
 * IMAGE_CAPTURE to an app that declares the camera permission without having it, so the
 * permission is asked for first. Made while the activity is created: it registers the activity
 * results it needs. (Scanning has its own camera in io.github.artcraftandroid.pdfcraft.scanner, #877.)
 */
internal class ImageCamera(private val activity: ComponentActivity, private val vm: () -> AppViewModel) {
    private var pending: File? = null

    private val camera = activity.registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> vm().onImagePhoto(ok) }

    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // recreated while the dialog was up (#1016): the view model's saved state still names the file
        val f = pending ?: vm().shotFile ?: return@registerForActivityResult
        pending = null
        if (granted) launch(f) else {
            vm().tell(activity.getString(R.string.scan_camera_image_unavailable))
            vm().onImagePhoto(false)
        }
    }

    /** Take the photo into [file]. */
    fun take(file: File) {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launch(file)
            return
        }
        pending = file
        guard { permission.launch(Manifest.permission.CAMERA) }
    }

    private fun launch(file: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        guard { camera.launch(uri) }
    }

    private inline fun guard(block: () -> Unit) {
        try {
            block()
        } catch (e: ActivityNotFoundException) {
            vm().onImagePhoto(false)
            vm().tell(activity.getString(R.string.main_error_no_app))
        } catch (e: SecurityException) {
            vm().onImagePhoto(false)
            vm().tell(activity.getString(R.string.main_error_not_allowed))
        }
    }
}
