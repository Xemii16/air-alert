package ua.alert.phone.audio

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import ua.alert.shared.VibrationIntensity

/**
 * Provides configurable emergency vibration on Android phones (without sound).
 * Uses USAGE_ALARM attributes when bypassing Do Not Disturb, or USAGE_NOTIFICATION otherwise.
 */
class PhoneAlertVibrator(private val context: Context) {

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    /**
     * Starts continuous repeating alarm vibration pulses scaled to the selected intensity.
     */
    fun startRepeatingAlarm(
        intensity: VibrationIntensity = VibrationIntensity.MAX,
        bypassDnd: Boolean = true
    ) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        stop()
        try {
            val amp = intensity.amplitude.coerceIn(1, 255)
            val timings = longArrayOf(0, 600, 150, 600, 150, 900, 350)
            val amplitudes = intArrayOf(0, amp, 0, amp, 0, amp, 0)

            val effect = if (v.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(timings, amplitudes, 0)
            } else {
                VibrationEffect.createWaveform(timings, 0)
            }

            vibrateWithUsage(v, effect, bypassDnd)
            Log.d(TAG, "Started repeating alarm vibration (intensity=$intensity, bypassDnd=$bypassDnd)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start repeating vibration on phone", e)
        }
    }

    /**
     * Plays a repeating test pulse at the given intensity until stopped.
     */
    fun startTestVibration(intensity: VibrationIntensity) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        stop()
        try {
            val amp = intensity.amplitude.coerceIn(1, 255)
            val timings = longArrayOf(0, 350, 180, 350, 450)
            val amplitudes = intArrayOf(0, amp, 0, amp, 0)
            val effect = if (v.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(timings, amplitudes, 0)
            } else {
                VibrationEffect.createWaveform(timings, 0)
            }
            vibrateWithUsage(v, effect, bypassDnd = true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start test vibration on phone", e)
        }
    }

    /**
     * Plays a distinct double confirmation vibration pulse for All Clear.
     */
    fun playAllClearPulse(
        intensity: VibrationIntensity = VibrationIntensity.MAX,
        bypassDnd: Boolean = true
    ) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        stop()
        try {
            val peak = intensity.amplitude.coerceIn(1, 255)
            val soft = (peak * 0.86f).toInt().coerceIn(1, 255)
            val timings = longArrayOf(0, 300, 150, 450)
            val amplitudes = intArrayOf(0, soft, 0, peak)

            val effect = if (v.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(timings, amplitudes, -1)
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }

            vibrateWithUsage(v, effect, bypassDnd)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to play all clear vibration pulse on phone", e)
        }
    }

    private fun vibrateWithUsage(v: Vibrator, effect: VibrationEffect, bypassDnd: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val usage = if (bypassDnd) {
                VibrationAttributes.USAGE_ALARM
            } else {
                VibrationAttributes.USAGE_NOTIFICATION
            }
            val attrs = VibrationAttributes.createForUsage(usage)
            v.vibrate(effect, attrs)
        } else {
            @Suppress("DEPRECATION")
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(
                    if (bypassDnd) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION
                )
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            @Suppress("DEPRECATION")
            v.vibrate(effect, audioAttrs)
        }
    }

    fun stop() {
        try {
            vibrator?.cancel()
        } catch (e: Exception) {
            Log.e(TAG, "Error cancelling vibration on phone", e)
        }
    }

    companion object {
        private const val TAG = "PhoneAlertVibrator"
    }
}
