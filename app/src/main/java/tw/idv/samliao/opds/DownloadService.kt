package tw.idv.samliao.opds

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.annotation.MainThread
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

private class Download(
    val call: Call,
    val action: OpdsViewModel.BookActionLink,
    val treeUri: Uri?
)

// 佇列只在主執行緒存取，網址和驗證資料不經過 Intent 或持久化。
private val downloads = mutableStateMapOf<Int, Download>()
private val client by lazy { OkHttpClient() }
private var nextId = 1

fun hasActiveDownloads(): Boolean = downloads.isNotEmpty()

@MainThread
fun enqueueBookDownload(
    context: Context,
    action: OpdsViewModel.BookActionLink,
    rootUrl: String,
    username: String,
    password: String,
    treeUri: Uri?
) {
    val url = action.url.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build()
    if (url == null || url.username.isNotEmpty() || url.password.isNotEmpty()) {
        Toast.makeText(context, R.string.download_invalid, Toast.LENGTH_LONG).show()
        return
    }
    if (downloads.values.any { it.call.request().url == url }) {
        Toast.makeText(context, R.string.download_duplicate, Toast.LENGTH_SHORT).show()
        return
    }
    val id = ++nextId
    try {
        val request = Request.Builder().url(url)
        // OkHttp 在跨來源重新導向時移除 Authorization。
        if (username.isNotBlank() && sameOrigin(rootUrl, url.toString())) {
            request.header("Authorization", Credentials.basic(username, password))
        }
        downloads[id] = Download(client.newCall(request.build()), action, treeUri)
        if (downloads.size == 1) {
            checkNotNull(ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)))
        }
        Toast.makeText(context, R.string.download_queued, Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        downloads.remove(id)
        Toast.makeText(context, R.string.download_start_failed, Toast.LENGTH_LONG).show()
    }
}

class DownloadService : Service() {
    private val scope = MainScope()
    private val manager by lazy { getSystemService(NotificationManager::class.java)!! }
    private var currentId: Int? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val cancelId = intent?.getIntExtra("cancel", -1)
        if (cancelId != null && cancelId == currentId) {
            downloads[cancelId]?.call?.cancel()
        }
        if (currentId == null) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                while (downloads.isNotEmpty()) {
                    val id = downloads.keys.minOrNull() ?: break
                    currentId = id
                    val task = downloads.getValue(id)
                    try {
                        showForeground(id)
                    } catch (_: Exception) {
                        downloads.clear()
                        Toast.makeText(this@DownloadService, R.string.download_start_failed, Toast.LENGTH_LONG).show()
                        break
                    }
                    val message = withContext(Dispatchers.IO) {
                        val result = try {
                            downloadBook(task.call, task.action, task.treeUri)
                        } catch (_: Exception) {
                            getString(R.string.download_network_failed)
                        }
                        if (task.call.isCanceled()) getString(R.string.download_cancelled) else result
                    }
                    downloads.remove(id)
                    showResult(id, message)
                }
                currentId = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun showForeground(id: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.download_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val cancel = PendingIntent.getService(
            this, id, Intent(this, DownloadService::class.java).putExtra("cancel", id),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.download_active))
            .setOngoing(true)
            .setProgress(0, 0, true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.download_cancel), cancel)
            .build()
        startForeground(1, notification)
    }

    private fun showResult(id: Int, message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        runCatching {
            val result = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(getString(R.string.download_channel))
                .setContentText(message)
                .build()
            manager.notify(id, result)
        }
    }

    override fun onDestroy() {
        currentId?.let {
            downloads[it]?.call?.cancel()
            downloads.clear()
        }
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "book_downloads"
    }
}
