package app.filemanagerpro

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.filemanagerpro.engine.Conflict
import app.filemanagerpro.engine.ConflictChoice
import app.filemanagerpro.engine.Failure
import app.filemanagerpro.engine.Job
import app.filemanagerpro.engine.OpResult
import app.filemanagerpro.engine.Progress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class RunningOp(
    val title: String,
    val progress: Progress = Progress(),
    val question: Question? = null,
) {
    /** 0..1, or null while the amount of work is still unknown. */
    val fraction: Float?
        get() = when {
            progress.bytesTotal > 0 -> progress.bytesDone.toFloat() / progress.bytesTotal
            progress.itemsTotal > 0 -> progress.itemsDone.toFloat() / progress.itemsTotal
            else -> null
        }?.coerceIn(0f, 1f)
}

class Question(val conflict: Conflict, private val reply: CompletableDeferred<Pair<ConflictChoice, Boolean>>) {
    fun answer(choice: ConflictChoice, forAll: Boolean) {
        reply.complete(choice to forAll)
    }
}

/** Runs file operations one after another, independent of any screen. */
class Operations(private val context: Context, cleanUp: () -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Mutex()
    private val _running = MutableStateFlow<RunningOp?>(null)
    val running: StateFlow<RunningOp?> = _running.asStateFlow()

    /** Crash leftovers are removed once, off the main thread, and always before the first operation. */
    private val cleaned by lazy(cleanUp)

    @Volatile
    private var current: Job? = null

    fun prepare() {
        scope.launch { cleaned }
    }

    fun cancel() {
        current?.cancel()
        _running.value?.question?.answer(ConflictChoice.SKIP, true)
    }

    fun start(title: String, work: (Job) -> OpResult, finished: suspend (OpResult) -> Unit) {
        scope.launch {
            val result = queue.withLock { run(title, work) }
            finished(result)
        }
    }

    private fun run(title: String, work: (Job) -> OpResult): OpResult {
        cleaned
        var lastUpdate = 0L
        var forAll: ConflictChoice? = null
        val job = Job(
            onProgress = { p ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastUpdate >= UPDATE_MS) {
                    lastUpdate = now
                    _running.update { it?.copy(progress = p) }
                }
            },
            onConflict = { conflict ->
                forAll ?: runBlocking {
                    val reply = CompletableDeferred<Pair<ConflictChoice, Boolean>>()
                    _running.update { it?.copy(question = Question(conflict, reply)) }
                    val (choice, all) = reply.await()
                    _running.update { it?.copy(question = null) }
                    if (all) forAll = choice
                    choice
                }
            },
        )
        current = job
        _running.value = RunningOp(title)
        // Quick jobs finish before this fires, so they never flash a notification.
        val service = scope.launch {
            delay(SERVICE_DELAY_MS)
            // Refused if the app just went to the background; the job itself still runs.
            runCatching { context.startForegroundService(Intent(context, OperationService::class.java)) }
        }
        try {
            return work(job)
        } catch (e: RuntimeException) {
            // Report the unexpected instead of closing the app. Originals are only removed after a verified copy.
            return OpResult(0, 0, listOf(Failure("", "Something went wrong: ${e.message ?: e.javaClass.simpleName}")), job.isCancelled)
        } finally {
            service.cancel()
            current = null
            _running.value = null
        }
    }

    private companion object {
        const val UPDATE_MS = 80L
        const val SERVICE_DELAY_MS = 600L
    }
}

/** Keeps the app alive and shows progress while a long operation runs. */
class OperationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching = false
    private val operations get() = (application as App).operations

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) operations.cancel()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "File operations", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, ID, notification(operations.running.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (!watching) {
            watching = true
            scope.launch {
                operations.running.collect { op ->
                    if (op == null) {
                        ServiceCompat.stopForeground(this@OperationService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        manager.notify(ID, notification(op))
                    }
                    delay(500)
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Android limits background work to a few hours. Stop cleanly instead of being killed mid-file. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        operations.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
    }

    private fun notification(op: RunningOp?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, OperationService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        val fraction = op?.fraction
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_folder_fill)
            .setContentTitle(op?.title ?: "Finishing")
            .setContentText(if (op?.question != null) "Waiting for your answer" else op?.progress?.currentName)
            .setProgress(100, ((fraction ?: 0f) * 100).toInt(), fraction == null)
            .setContentIntent(open)
            .addAction(0, "Cancel", cancel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private companion object {
        const val CHANNEL = "operations"
        const val CANCEL = "cancel"
        const val ID = 1
    }
}
