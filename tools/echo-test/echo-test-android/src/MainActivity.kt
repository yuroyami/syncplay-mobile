package app.echotest

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CompletableDeferred

class MainActivity : ComponentActivity() {

    private var answer: CompletableDeferred<Boolean>? = null
    private val question = registerForActivityResult(ActivityResultContracts.RequestPermission()) { answer?.complete(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.enableEdgeToEdge(window)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val device = AndroidDevice(applicationContext, ::askForMicrophone)
        setContent { EchoTestScreen(device) }
    }

    private suspend fun askForMicrophone(): Boolean {
        val waiting = CompletableDeferred<Boolean>().also { answer = it }
        question.launch(Manifest.permission.RECORD_AUDIO)
        return waiting.await()
    }
}
