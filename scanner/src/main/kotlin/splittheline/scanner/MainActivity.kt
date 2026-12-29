package splittheline.scanner

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splittheline.scanner.ui.LocalWindow
import splittheline.scanner.ui.PhoneActions
import splittheline.scanner.ui.Screens

class MainActivity : ComponentActivity() {
    private val app get() = application as ScannerApplication
    private var hasScreenLock by mutableStateOf(true)
    private var mayUseCamera by mutableStateOf(false)
    private var cameraWasRefused = false
    private var afterConfirmation: (() -> Unit)? = null

    private val confirmation = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val then = afterConfirmation
        afterConfirmation = null
        if (it.resultCode == RESULT_OK) then?.invoke()
    }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        mayUseCamera = it
        cameraWasRefused = !it
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(transparent), SystemBarStyle.dark(transparent))
        // Codes and tickets do not belong in screenshots or in the list of recent apps.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val locked = app.desk.isLocked
            LaunchedEffect(locked) {
                if (locked) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            CompositionLocalProvider(LocalWindow provides window) {
                Screens(
                    app.station, app.desk,
                    PhoneActions(::confirmPerson, hasScreenLock, mayUseCamera, ::askForCamera, ::openSecuritySettings),
                )
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    app.desk.lockIfUnused()
                    delay(1_000)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasScreenLock = getSystemService(KeyguardManager::class.java).isDeviceSecure
        mayUseCamera = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!app.desk.isLocked) app.desk.used()
        return super.dispatchTouchEvent(event)
    }

    /** The system's own page for the PIN, pattern or password. It works on every supported version. */
    @Suppress("DEPRECATION")
    private fun confirmPerson(reason: String, then: () -> Unit) {
        val request = getSystemService(KeyguardManager::class.java)
            .createConfirmDeviceCredentialIntent(reason, null)
        if (request == null) {
            hasScreenLock = false
            return
        }
        afterConfirmation = then
        confirmation.launch(request)
    }

    private fun askForCamera() {
        if (cameraWasRefused && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun openSecuritySettings() = open(Intent(Settings.ACTION_SECURITY_SETTINGS))

    private fun open(settings: Intent) = try {
        startActivity(settings)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}
