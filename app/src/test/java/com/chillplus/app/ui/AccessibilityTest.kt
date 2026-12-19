package com.chillplus.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityCheckOptions
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker
import com.github.takahirom.roborazzi.checkRoboAccessibility
import com.chillplus.app.ble.FoundDevice
import com.chillplus.app.ble.SavedFridge
import com.chillplus.app.link.LinkState
import com.chillplus.app.link.RestingVoltage
import com.chillplus.app.protocol.FridgeStatus
import com.chillplus.app.protocol.TempUnit
import com.chillplus.app.ui.theme.ChillTheme
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import com.google.android.apps.common.testing.accessibility.framework.checks.TextContrastCheck
import com.google.android.apps.common.testing.accessibility.framework.uielement.ViewHierarchyElement
import org.hamcrest.BaseMatcher
import org.hamcrest.Description
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs Google's Accessibility Test Framework over every screen: touch targets, contrast,
 * missing labels, duplicate descriptions. Any error fails the test.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class AccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private val status = FridgeStatus(
        powerOn = true, buzzerOn = true, compressorOn = true, doorOpen = true,
        unit = TempUnit.CELSIUS, usbOn = false, pin = 0,
        cabinetTempC = 4, cabinetTempF = 39, voltageTenths = 121,
        setTempC = 3, setTempF = 37, batteryProtectionCode = 2, brightness = 2,
        serialNumber = 42, pcbTemp = 30, subTempC = 4, subTempF = 39,
    )

    private val real = UiState(
        screen = Screen.DASHBOARD, deviceName = "MT45J", address = "A1:B2:C3:D4:E5:F6",
        link = LinkState.CONNECTED, status = status, allowChanges = true, unlocked = true,
        restingVoltage = RestingVoltage(127, 0), lastFrameMillis = System.currentTimeMillis(), rssi = -62,
    )

    private fun check(content: @Composable () -> Unit) {
        compose.setContent { ChillTheme { content() } }
        compose.onRoot().checkRoboAccessibility(
            RoborazziATFAccessibilityCheckOptions(
                checker = RoborazziATFAccessibilityChecker(suppressions = TextInsideTurnedOffControl),
                failureLevel = RoborazziATFAccessibilityChecker.CheckLevel.Warning,
            ),
        )
    }

    /**
     * WCAG 1.4.3 doesn't ask for contrast on controls that are turned off (read-only or
     * disconnected): Material greys those out on purpose. The checker reads the text inside a
     * button on its own, so it can't see the button is off; skip only that one case.
     */
    private object TextInsideTurnedOffControl : BaseMatcher<AccessibilityViewCheckResult>() {
        override fun matches(item: Any?): Boolean {
            val r = item as? AccessibilityViewCheckResult ?: return false
            if (r.sourceCheckClass != TextContrastCheck::class.java) return false
            var e: ViewHierarchyElement? = r.element
            while (e != null) {
                if (!e.isEnabled) return true
                e = e.parentView
            }
            return false
        }

        override fun describeTo(description: Description) {
            description.appendText("text contrast inside a turned-off control")
        }
    }

    @Test
    fun connect() = check { ConnectScreen(saved = SavedFridge("A1:B2:C3:D4:E5:F6", "MT45J"), onConnectSaved = {}, onFind = {}, onForget = {}, onDemo = {}) }

    @Test
    fun scan() = check {
        ScanScreen(
            scan = ScanState(scanning = false).with(FoundDevice("A1:B2:C3:D4:E5:F6", "MT45J", -60, emptyList())),
            onPick = {}, onRescan = {}, onShowAll = {}, onBack = {},
        )
    }

    @Test
    fun dashboard() = check { DashboardScreen(real, NoActions) }

    @Test
    fun dashboardStaleWeak() = check { DashboardScreen(real.copy(stale = true, rssi = -90), NoActions) }

    @Test
    fun dashboardReadOnlyDisconnected() = check { DashboardScreen(real.copy(allowChanges = false, link = LinkState.DISCONNECTED), NoActions) }

    @Test
    fun demoLog() = check {
        LogScreen(real.copy(screen = Screen.LOG, demo = DemoState(), address = null), Diagnostics(framesReceived = 3, rssi = null), NoActions, onBack = {})
    }
}
