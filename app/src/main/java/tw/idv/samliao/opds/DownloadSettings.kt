package tw.idv.samliao.opds

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TREE = "download_tree"
private const val FOLDER_NAME = "download_folder_name"
private const val ASKED_NOTIFICATIONS = "asked_notifications"
private const val TREE_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

@Composable
internal fun rememberDownloadFolder(): MutableState<Uri?> {
    val context = LocalContext.current
    return remember(context) {
        val prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
        mutableStateOf(prefs.getString(TREE, null)?.let(Uri::parse))
    }
}

@Composable
internal fun DownloadSettings(folder: MutableState<Uri?>) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }

    fun canChange(): Boolean {
        if (!hasActiveDownloads()) return true
        Toast.makeText(context, R.string.download_folder_busy, Toast.LENGTH_SHORT).show()
        return false
    }

    fun select(uri: Uri?, name: String?) {
        val previous = folder.value
        prefs.edit { putString(TREE, uri?.toString()).putString(FOLDER_NAME, name) }
        folder.value = uri
        if (previous != null && previous != uri) {
            runCatching { resolver.releasePersistableUriPermission(previous, TREE_FLAGS) }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        checking = true
        scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val id = DocumentsContract.getTreeDocumentId(uri)
                    val doc = DocumentsContract.buildDocumentUriUsingTree(uri, id)
                    val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS)
                    checkNotNull(resolver.query(doc, columns, null, null, null)).use {
                        check(it.moveToFirst() && (it.getInt(1) and Document.FLAG_DIR_SUPPORTS_CREATE) != 0)
                        it.getString(0) ?: id
                    }
                }
                if (canChange()) {
                    resolver.takePersistableUriPermission(uri, TREE_FLAGS)
                    select(uri, name)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, R.string.invalid_download_folder, Toast.LENGTH_LONG).show()
            } finally {
                checking = false
            }
        }
    }
    val name = if (folder.value == null) {
        stringResource(R.string.default_download_folder)
    } else {
        prefs.getString(FOLDER_NAME, null) ?: folder.value?.lastPathSegment.orEmpty()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            enabled = !checking,
            modifier = Modifier.weight(1f),
            onClick = {
                focus.clearFocus()
                if (canChange()) {
                    runCatching { picker.launch(null) }.onFailure {
                        Toast.makeText(context, R.string.invalid_download_folder, Toast.LENGTH_LONG).show()
                    }
                }
            }
        ) {
            Icon(Icons.Filled.FolderOpen, contentDescription = null)
            Text(
                stringResource(R.string.download_folder, name),
                modifier = Modifier.padding(start = 8.dp).basicMarquee(),
                maxLines = 1
            )
        }
        if (folder.value != null) {
            TextButton(enabled = !checking, onClick = { if (canChange()) select(null, null) }) {
                Text(stringResource(R.string.reset_download_folder))
            }
        }
    }
}

@Composable
internal fun rememberDownloadAction(
    state: OpdsUiState,
    tree: Uri?,
    onReselect: () -> Unit
): (OpdsViewModel.BookActionLink) -> Unit {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
    var pending by remember { mutableStateOf<OpdsViewModel.BookActionLink?>(null) }

    fun start(action: OpdsViewModel.BookActionLink) {
        enqueueBookDownload(context, action, state.activeUrl, state.activeUsername, state.activePassword, tree)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted || Build.VERSION.SDK_INT >= 33) {
            pending?.let(::start)
        } else {
            Toast.makeText(context, R.string.storage_permission_required, Toast.LENGTH_LONG).show()
            onReselect()
        }
        pending = null
    }
    return { action ->
        val required = when {
            Build.VERSION.SDK_INT < 29 && tree == null -> Manifest.permission.WRITE_EXTERNAL_STORAGE
            Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean(ASKED_NOTIFICATIONS, false) ->
                Manifest.permission.POST_NOTIFICATIONS
            else -> null
        }
        if (tree != null && context.contentResolver.persistedUriPermissions.none {
                it.uri == tree && it.isReadPermission && it.isWritePermission
            }) {
            Toast.makeText(context, R.string.invalid_download_folder, Toast.LENGTH_LONG).show()
            onReselect()
        } else if (required != null && context.checkSelfPermission(required) != PackageManager.PERMISSION_GRANTED) {
            if (Build.VERSION.SDK_INT >= 33) prefs.edit { putBoolean(ASKED_NOTIFICATIONS, true) }
            pending = action
            permission.launch(required)
        } else {
            start(action)
        }
    }
}
