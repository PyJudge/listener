package com.listener.service

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.delay

/**
 * 녹음할 때 블루투스 이어폰 마이크를 우선 쓰도록 오디오 경로를 바꾼다
 *
 * - 블루투스 이어폰은 평소(A2DP)엔 소리만 내보내고 마이크는 쓰지 않음
 *   → 녹음 동안만 통화용 연결(SCO, 또는 LE Audio)로 바꿔야 이어폰 마이크가 잡힘
 * - 연결을 바꾸는 데 1초 안팎 걸리므로 녹음 시작 전에 기다린다
 *   (Gap 시간은 녹음이 시작된 뒤부터 재므로 따라 말할 시간이 줄지 않음)
 * - 실패하거나 블루투스 이어폰이 없으면 false → 기존처럼 휴대폰 마이크로 녹음
 * - 녹음이 끝나면 release()로 원래 경로(고음질 재생)로 되돌림
 */
class BluetoothMicRouter(context: Context) {

    companion object {
        private const val TAG = "BluetoothMicRouter"
        private const val CONNECT_TIMEOUT_MS = 3000L
        private const val POLL_INTERVAL_MS = 50L
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** 경로를 바꿨으면 녹음기에 지정할 입력 장치 (없으면 시스템이 고름) */
    var inputDevice: AudioDeviceInfo? = null
        private set

    private var active = false
    private var previousMode = AudioManager.MODE_NORMAL

    fun isActive(): Boolean = active

    /** 블루투스 이어폰이 연결돼 있으면 녹음 경로를 이어폰 마이크로 바꾼다. 바꿨으면 true */
    suspend fun acquire(): Boolean {
        if (active) return true
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) acquireModern() else acquireLegacy()
        } catch (e: kotlinx.coroutines.CancellationException) {
            release()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "acquire failed, falling back to phone mic", e)
            release()
            false
        }
    }

    private suspend fun acquireModern(): Boolean {
        val device = audioManager.availableCommunicationDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        } ?: return false

        previousMode = audioManager.mode
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        if (!audioManager.setCommunicationDevice(device)) {
            Log.w(TAG, "setCommunicationDevice refused: ${device.productName}")
            audioManager.mode = previousMode
            return false
        }
        active = true

        val ready = waitUntil { audioManager.communicationDevice?.id == device.id }
        if (!ready) {
            Log.w(TAG, "Bluetooth mic did not become ready in time")
            release()
            return false
        }
        inputDevice = findBluetoothInput()
        Log.d(TAG, "Recording via Bluetooth mic: ${device.productName}")
        return true
    }

    @Suppress("DEPRECATION")
    private suspend fun acquireLegacy(): Boolean {
        val hasBluetoothHeadset = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        }
        if (!hasBluetoothHeadset || !audioManager.isBluetoothScoAvailableOffCall) return false

        previousMode = audioManager.mode
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.startBluetoothSco()
        audioManager.isBluetoothScoOn = true
        active = true

        val ready = waitUntil {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        }
        if (!ready) {
            Log.w(TAG, "Bluetooth SCO did not connect in time")
            release()
            return false
        }
        inputDevice = findBluetoothInput()
        Log.d(TAG, "Recording via Bluetooth SCO")
        return true
    }

    /** 녹음이 끝나면 원래 경로로 되돌림 (여러 번 불러도 안전) */
    fun release() {
        if (!active) return
        active = false
        inputDevice = null
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
            }
            audioManager.mode = previousMode
        } catch (e: Exception) {
            Log.w(TAG, "release failed", e)
        }
    }

    private fun findBluetoothInput(): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

    private suspend fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + CONNECT_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            delay(POLL_INTERVAL_MS)
        }
        return condition()
    }
}
