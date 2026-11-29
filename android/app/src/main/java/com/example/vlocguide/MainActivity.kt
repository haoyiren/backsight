package com.example.vlocguide

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vlocguide.data.AppViewModel
import com.example.vlocguide.ui.VlocTheme
import org.opencv.android.OpenCVLoader

enum class Screen { Home, Mapping, Cases, Guide, Settings }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Log.i("VlocGuide", "OpenCV init=${OpenCVLoader.initLocal()}")
        val startWithTest = intent?.getBooleanExtra("testImage", false) == true
        val startWithTrack = intent?.getBooleanExtra("testTrack", false) == true
        val startCase = intent?.getStringExtra("case")
        val initial = when (intent?.getStringExtra("screen")) {
            "cases" -> Screen.Cases
            "settings" -> Screen.Settings
            "mapping" -> Screen.Mapping
            "guide" -> Screen.Guide
            else -> if (startWithTest || startWithTrack || startCase != null) Screen.Guide else Screen.Home
        }
        setContent {
            VlocTheme { AppRoot(startWithTest, startWithTrack, initial, startCase) }
        }
    }
}

@Composable
private fun AppRoot(
    startWithTest: Boolean,
    startWithTrack: Boolean,
    initialScreen: Screen,
    startCaseId: String?,
) {
    val appVm: AppViewModel = viewModel()
    val context = LocalContext.current
    val message by appVm.message.collectAsState()
    var screen by remember { mutableStateOf(initialScreen) }
    var guideCaseId by remember { mutableStateOf(startCaseId ?: "demo") }
    var autoTest by remember { mutableStateOf(startWithTest) }
    var autoTrack by remember { mutableStateOf(startWithTrack) }
    var lastMessage by remember { mutableStateOf("") }
    val camPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.any { it }) appVm.updateLocation(context)
    }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            camPermission.launch(Manifest.permission.CAMERA)
        }
        val fine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) {
            appVm.updateLocation(context)
        } else {
            locationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
        }
    }

    LaunchedEffect(message) {
        if (message.isNotBlank() && message != lastMessage) {
            lastMessage = message
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = screen != Screen.Home) {
        screen = when (screen) {
            Screen.Guide -> Screen.Cases
            Screen.Mapping -> Screen.Home
            Screen.Settings -> Screen.Home
            Screen.Cases -> Screen.Home
            Screen.Home -> Screen.Home
        }
        if (screen != Screen.Guide) {
            autoTest = false
            autoTrack = false
        }
    }

    when (screen) {
        Screen.Home -> HomeScreen(
            appVm,
            onMapping = { screen = Screen.Mapping },
            onCases = { screen = Screen.Cases },
            onSettings = { screen = Screen.Settings },
        )
        Screen.Cases -> CasesScreen(
            appVm,
            onBack = { screen = Screen.Home },
            onOpenCase = { id ->
                guideCaseId = id
                autoTest = false
                autoTrack = false
                screen = Screen.Guide
            },
        )
        Screen.Guide -> GuideRoute(
            appVm = appVm,
            caseId = guideCaseId,
            onBack = {
                autoTest = false
                autoTrack = false
                screen = Screen.Cases
            },
            startWithTest = autoTest,
            startWithTrack = autoTrack,
        )
        Screen.Settings -> SettingsScreen(
            appVm,
            onBack = { screen = Screen.Home },
            onSaved = { screen = Screen.Home },
        )
        Screen.Mapping -> MappingScreen(
            appVm,
            onBack = { screen = Screen.Home },
            onOpenCases = { screen = Screen.Cases },
        )
    }
}
