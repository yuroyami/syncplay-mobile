package app.echotest

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIApplication

@Suppress("FunctionName", "unused") // Called from EchoTestApp.swift.
fun ViewController() = ComposeUIViewController {
    UIApplication.sharedApplication.idleTimerDisabled = true
    EchoTestScreen(device)
}

private val device = IosDevice()
