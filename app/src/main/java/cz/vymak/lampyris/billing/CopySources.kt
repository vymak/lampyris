package cz.vymak.lampyris.billing

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

private const val PLAY_STORE = "com.android.vending"

/** Where this copy of the app comes from. The manifest makes the Play Store visible to it. */
internal fun copySourceOf(context: Context): CopySource {
    val packages = context.packageManager
    val installer = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            packages.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            packages.getInstallerPackageName(context.packageName)
        }
    } catch (_: Exception) {
        null
    }
    val hasPlayStore = try {
        packages.getApplicationInfo(PLAY_STORE, 0).enabled
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
    return copySource(installer, hasPlayStore)
}

internal fun copySource(installer: String?, hasPlayStore: Boolean): CopySource = when {
    !hasPlayStore -> CopySource.NO_PLAY_STORE
    installer == PLAY_STORE -> CopySource.GOOGLE_PLAY
    else -> CopySource.ELSEWHERE
}
