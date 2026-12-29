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
import java.io.ByteArrayOutputStream
import java.io.IOException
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
    private var fileToSave: ByteArray? = null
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

    private val saving =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { place ->
            val content = fileToSave
            fileToSave = null
            // Without a place somebody has changed their mind, which is no failure.
            if (place != null) app.desk.fileSaved(content != null && write(place, content))
        }

    private val opening = registerForActivityResult(ActivityResultContracts.OpenDocument()) { place ->
        if (place != null) app.desk.openEvent(read(place))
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
                    PhoneActions(
                        ::confirmPerson, hasScreenLock, mayUseCamera, ::askForCamera, ::openSecuritySettings,
                        saveFile = { name, content ->
                            fileToSave = content
                            saving.launch(name)
                        },
                        openFile = { opening.launch(arrayOf("*/*")) },
                    ),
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

    private fun write(place: Uri, content: ByteArray): Boolean = try {
        checkNotNull(contentResolver.openOutputStream(place, "wt")).use { it.write(content) }
        true
    } catch (_: IOException) {
        false
    } catch (_: IllegalStateException) {
        false
    }

    private fun read(place: Uri): ByteArray? = try {
        contentResolver.openInputStream(place)?.use { file ->
            val content = ByteArrayOutputStream()
            val part = ByteArray(8_192)
            var size = file.read(part)
            while (size >= 0 && content.size() <= LARGEST_EVENT_FILE) {
                content.write(part, 0, size)
                size = file.read(part)
            }
            content.toByteArray().takeIf { it.size <= LARGEST_EVENT_FILE }
        }
    } catch (_: IOException) {
        null
    }

    private fun openSecuritySettings() = open(Intent(Settings.ACTION_SECURITY_SETTINGS))

    private fun open(settings: Intent) = try {
        startActivity(settings)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }

    private companion object {
        const val LARGEST_EVENT_FILE = 1_000_000
    }
}
