package app.storywire.player.ui.downloads

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** Requests visible download notifications only at the moment a transfer is started. */
@Composable
fun rememberDownloadStartAction(
    shouldRequestPermission: Boolean,
    onStart: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // A denied notification permission should not prevent the user’s requested transfer.
        onStart()
    }
    return {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            shouldRequestPermission &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else onStart()
    }
}
