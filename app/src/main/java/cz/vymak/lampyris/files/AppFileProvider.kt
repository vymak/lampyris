package cz.vymak.lampyris.files

import androidx.core.content.FileProvider
import cz.vymak.lampyris.R

/**
 * The app's own FileProvider subclass (using FileProvider directly is documented as unreliable on some devices).
 * Authority: "${applicationId}.fileprovider" — build it with [authority], never hard-code it (debug has ".debug").
 */
class AppFileProvider : FileProvider(R.xml.file_paths) {
    companion object {
        fun authority(packageName: String): String = "$packageName.fileprovider"
    }
}
