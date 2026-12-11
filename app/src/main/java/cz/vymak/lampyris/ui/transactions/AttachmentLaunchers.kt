package cz.vymak.lampyris.ui.transactions

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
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
import cz.vymak.lampyris.R
import cz.vymak.lampyris.files.MediaFiles
import cz.vymak.lampyris.files.OpenAttachmentDocument
import java.io.File

/** Starts the camera or the document picker for a new attachment. */
@Stable
class AttachmentPickers internal constructor(
    val takePhoto: () -> Unit,
    val pickFile: () -> Unit,
)

/**
 * Registers the camera (TakePicture into a new file of `cache/camera`) and the document picker
 * ([OpenAttachmentDocument] with [MediaFiles.ATTACHMENT_MIME_TYPES]). Call it unconditionally at the screen root:
 * the registry key is saveable, so a result that arrives after process death (or while the app lock hides the
 * content) still finds its callback. The camera target path is saveable for the same reason.
 *
 * @param onPhotoTaken the camera finished; `saved` is false when the user cancelled (the file must be deleted).
 * @param onDocumentPicked the user picked a document (copy it at once; the read grant does not last).
 * @param onLaunchFailed no app can take a photo or pick a file; the argument is the string resource of the snackbar.
 */
@Composable
fun rememberAttachmentPickers(
    onPhotoTaken: (file: File, saved: Boolean) -> Unit,
    onDocumentPicked: (Uri) -> Unit,
    onLaunchFailed: (message: Int) -> Unit,
): AttachmentPickers {
    val context = LocalContext.current
    val currentOnPhotoTaken by rememberUpdatedState(onPhotoTaken)
    val currentOnDocumentPicked by rememberUpdatedState(onDocumentPicked)
    val currentOnLaunchFailed by rememberUpdatedState(onLaunchFailed)
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val path = pendingCameraPath
        pendingCameraPath = null
        if (path != null) currentOnPhotoTaken(File(path), saved)
    }
    val pickDocument = rememberLauncherForActivityResult(OpenAttachmentDocument()) { uri ->
        if (uri != null) currentOnDocumentPicked(uri)
    }

    return remember(context, takePicture, pickDocument) {
        AttachmentPickers(
            takePhoto = {
                val target = try {
                    MediaFiles.newCameraTarget(context)
                } catch (e: Exception) {
                    null
                }
                if (target == null) {
                    currentOnLaunchFailed(R.string.tx_attachment_camera_failed)
                } else {
                    val (file, uri) = target
                    pendingCameraPath = file.absolutePath
                    val failure: Int? = try {
                        takePicture.launch(uri)
                        null
                    } catch (e: ActivityNotFoundException) {
                        R.string.tx_attachment_no_camera
                    } catch (e: SecurityException) {
                        // Only when a CAMERA permission is declared but not granted (e.g. merged in by a library).
                        R.string.tx_attachment_camera_failed
                    }
                    if (failure != null) {
                        pendingCameraPath = null
                        currentOnPhotoTaken(file, false)
                        currentOnLaunchFailed(failure)
                    }
                }
            },
            pickFile = {
                try {
                    pickDocument.launch(MediaFiles.ATTACHMENT_MIME_TYPES)
                } catch (e: ActivityNotFoundException) {
                    currentOnLaunchFailed(R.string.tx_attachment_no_picker)
                }
            },
        )
    }
}
