package app.gamenative.wow.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.gamenative.R
import app.gamenative.utils.StorageUtils
import app.gamenative.wow.addons.AddonMode
import app.gamenative.wow.addons.DocumentAddonFolder
import app.gamenative.wow.addons.DocumentTree
import app.gamenative.wow.product.GameVersion
import app.gamenative.wow.ui.components.FwButton
import app.gamenative.wow.ui.components.FwButtonKind
import app.gamenative.wow.ui.components.FwChip
import app.gamenative.wow.ui.components.FwRow
import app.gamenative.wow.ui.theme.Fw
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Sets up addon manager mode: the addons folder of a game that runs some other way, and its game version.
 * [onStarted] runs once the mode is on, with the folder to manage.
 */
@Composable
fun AddonModeScreen(onBack: () -> Unit, onStarted: (AddonMode.Folder) -> Unit) {
    val context = LocalContext.current
    val last = remember { AddonMode.lastFolder(context) }
    var choices by remember { mutableStateOf(listOfNotNull(last)) }
    var chosen by remember { mutableStateOf(last) }
    var version by remember { mutableStateOf(last?.version) }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(StorageUtils.hasStoragePermission(context, "")) }
    LifecycleResumeEffect(Unit) {
        // Back from Android's file access screen.
        access = StorageUtils.hasStoragePermission(context, "")
        onPauseOrDispose { }
    }

    fun choose(folder: AddonMode.Folder) {
        chosen = folder
        version = folder.version ?: version
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        checking = true
        error = null
        chosen = null
        choices = emptyList()
        scope.launch {
            val path = StorageUtils.getPathFromTreeUri(context, uri).orEmpty()
            try {
                val found = withContext(Dispatchers.IO) { if (needsPicker(uri, path)) resolveInApp(context, uri) else AddonMode.resolve(File(path)) }
                if (found.isEmpty()) error = "No addons folder in $path. Pick the game's Interface/AddOns folder, or the folder for your game version, such as _retail_."
                choices = found
                found.singleOrNull()?.let(::choose)
            } catch (e: IOException) {
                Timber.w(e, "Can't manage addons in $uri")
                error = context.getString(R.string.fw_addon_folder_no_access)
            } finally {
                checking = false
            }
        }
    }

    FwPage(stringResource(R.string.fw_addon_manager_mode), onBack) {
        FwSection(stringResource(R.string.fw_only_manage_addons)) {
            Text(
                stringResource(R.string.fw_addon_mode_intro),
                style = Fw.Text,
            )
        }

        FwSection(stringResource(R.string.fw_addons_folder)) {
            Text(stringResource(R.string.fw_choose_the_game_s_interface_addons_folder), style = Fw.Secondary)
            if (choices.size > 1) {
                Column {
                    choices.forEach { folder ->
                        FwRow(selected = folder == chosen, onClick = { choose(folder) }) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(folder.version?.displayName ?: stringResource(R.string.fw_unknown_version), style = Fw.Text)
                                Text(folder.addonsDir.path, style = Fw.Data)
                            }
                            if (folder == chosen) Text(stringResource(R.string.fw_selected), style = Fw.Data.copy(color = Fw.Brass))
                        }
                    }
                }
            } else {
                chosen?.let { Text(it.addonsDir.path, style = Fw.Data.copy(color = Fw.Bone)) }
            }
            error?.let { Text(it, style = Fw.Secondary.copy(color = Fw.Warn)) }
            FwButton(if (chosen == null) stringResource(R.string.fw_choose_folder) else stringResource(R.string.fw_choose_another_folder), { picker.launch(null) }, kind = FwButtonKind.Ghost, enabled = !checking)
            Text(stringResource(R.string.fw_folders_inside_another_app_s_private_storage), style = Fw.Secondary)
            Text(stringResource(R.string.fw_addon_folder_in_app), style = Fw.Secondary)
        }

        if (chosen != null) {
            FwSection(stringResource(R.string.fw_game_version)) {
                Text(
                    if (chosen?.version != null) stringResource(R.string.fw_addons_folder_found) else stringResource(R.string.fw_addons_choose_version),
                    style = Fw.Secondary,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GameVersion.entries.forEach { v -> FwChip(v.displayName, v == version, { version = v }) }
                }
            }
        }

        // A folder opened through the picker comes with its own access.
        val allowed = access || chosen?.tree != null
        if (!allowed) {
            FwSection(stringResource(R.string.fw_file_access)) {
                Text(stringResource(R.string.fw_addon_mode_permission), style = Fw.Secondary)
                FwButton(stringResource(R.string.fw_allow_file_access), { StorageUtils.requestManageExternalStoragePermission(context) }, kind = FwButtonKind.Ghost)
            }
        }

        val folder = chosen
        val v = version
        FwButton(
            stringResource(R.string.fw_start_addon_manager_mode),
            {
                if (folder != null && v != null) {
                    AddonMode.enable(context, folder, v)
                    onStarted(folder.copy(version = v))
                }
            },
            enabled = folder != null && v != null && allowed,
        )
    }
}

/** True when [path], from the picked folder [uri], is in another app's private storage, where plain files can't be opened. */
private fun needsPicker(uri: Uri, path: String) = uri.authority != "com.android.externalstorage.documents" && !File(path).canWrite()

/** The addon folders in a folder of another app, once a test there shows that app lets us change its files. */
private fun resolveInApp(context: Context, uri: Uri): List<AddonMode.Folder> {
    try {
        // Without this the access ends when the app closes.
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    } catch (e: SecurityException) {
        throw IOException(e)
    }
    val docs = DocumentTree(context.contentResolver, uri)
    val found = AddonMode.resolve(docs, docs.rootId, uri.toString())
    if (found.isNotEmpty()) DocumentAddonFolder(docs, docs.rootId, emptyList(), context.cacheDir).check()
    return found
}
