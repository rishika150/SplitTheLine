package splittheline.scanner

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Process
import java.io.File
import kotlin.concurrent.thread
import splittheline.core.Bytes
import splittheline.core.scanner.Command
import splittheline.core.scanner.NonceSource
import splittheline.core.scanner.Scanner
import splittheline.core.scanner.ScannerStore
import splittheline.core.scanner.ScannerStore.Work
import splittheline.scanner.keys.DeviceKey
import splittheline.scanner.store.RoomScannerStore

/**
 * Carries out one command in a process of its own, and kills that process on one side of the commit.
 * It uses the real engine, database and key of the app. It never answers.
 */
class InterruptedCommands : Service() {
    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        thread { run(intent) }
        return START_NOT_STICKY
    }

    private fun run(intent: Intent) {
        val store = RoomScannerStore(this, checkNotNull(intent.getStringExtra(DATABASE)))
        val key = checkNotNull(DeviceKey.find(checkNotNull(intent.getStringExtra(KEY))))
        val killing = if (intent.getBooleanExtra(AFTER_COMMIT, false)) {
            object : ScannerStore by store {
                override fun <T> write(work: Work<T>): T = store.write(work).also { die() }
            }
        } else {
            object : ScannerStore by store {
                override fun <T> write(work: Work<T>): T =
                    store.write { transaction -> work.run(transaction).also { die() } }
            }
        }
        val scanner = Scanner.open(killing, key.signer, NonceSource.secure()) { _, _ -> }
        val message = { Bytes.of(checkNotNull(intent.getByteArrayExtra(MESSAGE))) }
        scanner.execute(
            when (val name = intent.getStringExtra(COMMAND)) {
                "admit" -> Command.Admit(message())
                "request" -> Command.Request(intent.getLongExtra(GROUP, -1), intent.getIntExtra(SOURCE, -1))
                "export" -> Command.Export(message())
                "import" -> Command.Import(message())
                "acknowledge" -> Command.Acknowledge(message())
                else -> error("unknown command $name")
            },
        )
        error("the process should be dead")
    }

    /** The file shows that it got this far, and did not end for any other reason. */
    private fun die() {
        barrier(this).createNewFile()
        Process.killProcess(Process.myPid())
        while (true) Thread.sleep(1_000)
    }

    companion object {
        private const val DATABASE = "database"
        private const val KEY = "key"
        private const val AFTER_COMMIT = "afterCommit"
        private const val COMMAND = "command"
        private const val MESSAGE = "message"
        private const val GROUP = "group"
        private const val SOURCE = "source"

        const val PROCESS_SUFFIX = ":interrupted"

        fun barrier(context: Context) = File(context.filesDir, "barrier-reached")

        fun intent(
            context: Context, database: String, key: String, afterCommit: Boolean, command: Command,
        ): Intent = Intent(context, InterruptedCommands::class.java)
            .putExtra(DATABASE, database)
            .putExtra(KEY, key)
            .putExtra(AFTER_COMMIT, afterCommit)
            .apply {
                when (command) {
                    is Command.Admit -> message("admit", command.ticket())
                    is Command.Export -> message("export", command.request())
                    is Command.Import -> message("import", command.grantChain())
                    is Command.Acknowledge -> message("acknowledge", command.receipt())
                    is Command.Request ->
                        putExtra(COMMAND, "request")
                            .putExtra(GROUP, command.group()).putExtra(SOURCE, command.source())
                    else -> error("not prepared for $command")
                }
            }

        private fun Intent.message(command: String, message: Bytes) =
            putExtra(COMMAND, command).putExtra(MESSAGE, message.toByteArray())
    }
}
