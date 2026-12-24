package app.storywire.player.di

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

private const val CONFIRMATION_MS = 90L

@Suppress("DEPRECATION")
internal fun confirmTimerExtension(context: Context) {
    val vibrator = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        context.getSystemService(Vibrator::class.java)
    }
    if (vibrator == null || !vibrator.hasVibrator()) return

    // A timer can be extended with the screen off. Respect notification vibration settings.
    if (Build.VERSION.SDK_INT >= 33) {
        val attributes = VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_NOTIFICATION).build()
        vibrator.vibrate(VibrationEffect.createOneShot(CONFIRMATION_MS, VibrationEffect.DEFAULT_AMPLITUDE), attributes)
    } else {
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build()
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createOneShot(CONFIRMATION_MS, VibrationEffect.DEFAULT_AMPLITUDE), attributes)
        } else {
            vibrator.vibrate(CONFIRMATION_MS, attributes)
        }
    }
}
