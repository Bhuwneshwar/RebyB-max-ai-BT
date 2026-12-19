package com.rebyb.vokey

import com.rebyb.vokey.audio.BluetoothDeviceMatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothAutoStartTest {

    @Test
    fun matchesParticularBluetoothDeviceByAddressOrNameOrAny() {
        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                targetAddress = "",
                targetName = "",
                connectedAddress = "AA:BB:CC:11:22:33",
                connectedName = "Any Buds"
            )
        )

        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                targetAddress = "aa:bb:cc:11:22:33",
                targetName = "OnePlus Bullets",
                connectedAddress = "AA:BB:CC:11:22:33",
                connectedName = "OnePlus Bullets Z2"
            )
        )

        assertFalse(
            BluetoothDeviceMatcher.matchesTargetDevice(
                targetAddress = "AA:BB:CC:11:22:33",
                targetName = "OnePlus Bullets",
                connectedAddress = "11:22:33:44:55:66",
                connectedName = "OnePlus Bullets"
            )
        )

        assertTrue(
            BluetoothDeviceMatcher.matchesTargetDevice(
                targetAddress = "",
                targetName = "Boat Rockerz",
                connectedAddress = "",
                connectedName = "boat rockerz"
            )
        )
    }

    @Test
    fun shouldAutoStartRespectsToggleRunningStateAndDebounce() {
        // Starts when toggle is ON, service is OFF, target matches, and not debounced
        assertTrue(
            BluetoothAutoStartMatcherCase(
                autoStartEnabled = true,
                isRunning = false,
                nowMs = 10_000L,
                lastTriggerMs = 0L
            )
        )

        // Does NOT start if toggle is OFF
        assertFalse(
            BluetoothAutoStartMatcherCase(
                autoStartEnabled = false,
                isRunning = false,
                nowMs = 10_000L,
                lastTriggerMs = 0L
            )
        )

        // Does NOT start if service is already listening
        assertFalse(
            BluetoothAutoStartMatcherCase(
                autoStartEnabled = true,
                isRunning = true,
                nowMs = 10_000L,
                lastTriggerMs = 0L
            )
        )

        // Debounces rapid duplicate connection events
        assertFalse(
            BluetoothAutoStartMatcherCase(
                autoStartEnabled = true,
                isRunning = false,
                nowMs = 11_000L,
                lastTriggerMs = 10_000L
            )
        )
    }

    @Test
    fun shouldAutoStopDependsOnToggleServiceStateAndParticularDevice() {
        assertTrue(
            BluetoothDeviceMatcher.shouldAutoStop(
                autoStopEnabled = true,
                isServiceCurrentlyRunning = true,
                targetAddress = "AA:BB:CC:11:22:33",
                targetName = "My Headset",
                disconnectedAddress = "AA:BB:CC:11:22:33",
                disconnectedName = "My Headset"
            )
        )

        // Does NOT stop if auto-stop toggle is OFF
        assertFalse(
            BluetoothDeviceMatcher.shouldAutoStop(
                autoStopEnabled = false,
                isServiceCurrentlyRunning = true,
                targetAddress = "AA:BB:CC:11:22:33",
                targetName = "My Headset",
                disconnectedAddress = "AA:BB:CC:11:22:33",
                disconnectedName = "My Headset"
            )
        )

        // Does NOT stop if listening is already OFF
        assertFalse(
            BluetoothDeviceMatcher.shouldAutoStop(
                autoStopEnabled = true,
                isServiceCurrentlyRunning = false,
                targetAddress = "AA:BB:CC:11:22:33",
                targetName = "My Headset",
                disconnectedAddress = "AA:BB:CC:11:22:33",
                disconnectedName = "My Headset"
            )
        )

        // Does NOT stop if a different Bluetooth device disconnects
        assertFalse(
            BluetoothDeviceMatcher.shouldAutoStop(
                autoStopEnabled = true,
                isServiceCurrentlyRunning = true,
                targetAddress = "AA:BB:CC:11:22:33",
                targetName = "My Headset",
                disconnectedAddress = "99:88:77:66:55:44",
                disconnectedName = "Other Headset"
            )
        )
    }

    private fun BluetoothAutoStartMatcherCase(
        autoStartEnabled: Boolean,
        isRunning: Boolean,
        nowMs: Long,
        lastTriggerMs: Long
    ): Boolean {
        return BluetoothDeviceMatcher.shouldAutoStart(
            autoStartEnabled = autoStartEnabled,
            isServiceCurrentlyRunning = isRunning,
            targetAddress = "AA:BB:CC:11:22:33",
            targetName = "My Headset",
            connectedAddress = "AA:BB:CC:11:22:33",
            connectedName = "My Headset",
            nowMs = nowMs,
            lastTriggerMs = lastTriggerMs
        )
    }
}
