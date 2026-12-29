package splittheline.scanner

import android.app.Application
import android.util.Log
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

class ScannerApplication : Application() {
    private val scope = MainScope()

    val station: Station by lazy {
        Station(this) { failure, cause ->
            // Messages of the system's own exceptions may quote what was being stored.
            Log.e("Scanner", failure.name + generateSequence<Throwable>(cause) { it.cause }
                .joinToString("") { " < ${it.javaClass.simpleName}" })
        }
    }

    val desk: Desk by lazy { Desk(station, scope) }

    override fun onCreate() {
        super.onCreate()
        // Tests use stations of their own, in the same process.
        scope.launch { station.start() }
    }
}
