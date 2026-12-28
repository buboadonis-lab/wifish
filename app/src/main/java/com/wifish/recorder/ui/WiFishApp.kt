package com.wifish.recorder.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.wifish.recorder.engine.RecorderEngine

private enum class Screen { HOME, CAPTURED, CUSTOMIZE }

private val RecorderColorScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF04111D),
    secondary = Color(0xFF34D399),
    background = Color(0xFF0B111B),
    onBackground = Color(0xFFE6EDF5),
    surface = Color(0xFF131C2B),
    onSurface = Color(0xFFE6EDF5),
    surfaceVariant = Color(0xFF1B283D),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = Color(0xFFF87171)
)

@Composable
fun WiFishApp() {
    val context = LocalContext.current
    val hotspotStatus by RecorderEngine.hotspotStatus.collectAsState()
    val captures by RecorderEngine.captures.collectAsState()
    val pageConfig by RecorderEngine.pageConfig.collectAsState()
    val ssid by RecorderEngine.hotspotSsid.collectAsState()
    val portalUrl by RecorderEngine.portalUrl.collectAsState()
    val diagnostics by RecorderEngine.diagnostics.collectAsState()

    var screen by remember { mutableStateOf(Screen.HOME) }

    fun requiredPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }

    fun hasHotspotPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, requiredPermission()) == PackageManager.PERMISSION_GRANTED

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        RecorderEngine.start(context)
    }

    fun onToggle() {
        if (hotspotStatus.running || hotspotStatus.starting) {
            RecorderEngine.shutdown(context)
        } else if (!hasHotspotPermission()) {
            permissionLauncher.launch(requiredPermission())
        } else {
            RecorderEngine.start(context)
        }
    }

    MaterialTheme(colorScheme = RecorderColorScheme) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NavigationBarItem(
                        selected = screen == Screen.HOME,
                        onClick = { screen = Screen.HOME },
                        icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                        label = { Text("Home") }
                    )
                    NavigationBarItem(
                        selected = screen == Screen.CAPTURED,
                        onClick = { screen = Screen.CAPTURED },
                        icon = {
                            if (captures.isNotEmpty()) {
                                BadgedBox(badge = { Badge { Text(captures.size.toString()) } }) {
                                    Icon(Icons.Rounded.Lock, contentDescription = "Captured passwords")
                                }
                            } else {
                                Icon(Icons.Rounded.Lock, contentDescription = "Captured passwords")
                            }
                        },
                        label = { Text("Captured") }
                    )
                    NavigationBarItem(
                        selected = screen == Screen.CUSTOMIZE,
                        onClick = { screen = Screen.CUSTOMIZE },
                        icon = { Icon(Icons.Rounded.Palette, contentDescription = "Customize page") },
                        label = { Text("Customize") }
                    )
                }
            }
        ) { padding ->
            androidx.compose.foundation.layout.Box(Modifier.padding(padding)) {
                when (screen) {
                    Screen.HOME -> HomeScreen(
                        status = hotspotStatus,
                        ssid = ssid,
                        onSsidChange = { RecorderEngine.setSsid(it) },
                        portalUrl = portalUrl,
                        diagnostics = diagnostics,
                        onEnableRootRedirect = { RecorderEngine.enableRootRedirectNow() },
                        captureCount = captures.size,
                        onToggle = { onToggle() },
                        onOpenCaptured = { screen = Screen.CAPTURED },
                        onOpenCustomize = { screen = Screen.CUSTOMIZE }
                    )

                    Screen.CAPTURED -> CapturedScreen(
                        entries = captures,
                        onDelete = { RecorderEngine.deleteCapture(it) },
                        onClearAll = { RecorderEngine.clearCaptures() }
                    )

                    Screen.CUSTOMIZE -> CustomizeScreen(
                        config = pageConfig,
                        onConfigChange = { RecorderEngine.setPageConfig(it) }
                    )
                }
            }
        }
    }
}
