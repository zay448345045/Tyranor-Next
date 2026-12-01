package com.tyranor.next.ui.runtime

import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.tyranor.next.R
import com.tyranor.next.core.engine.runtime.RuntimeModuleSettingItemSpec
import com.tyranor.next.core.engine.runtime.RuntimeModuleSettingItemSpec.Type
import com.tyranor.next.core.engine.runtime.RuntimeModuleSettingPathResolver
import com.tyranor.next.ui.common.notice.AppNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

internal val Type.isPathSetting: Boolean get() = this == Type.FILE || this == Type.FOLDER

internal class RuntimeModuleSettingPathPickerActions(
    private val hasPendingRequest: () -> Boolean,
    val resolvingKey: String?,
    val pick: (RuntimeModuleSettingItemSpec) -> Unit,
    val invalidatePendingRequest: () -> Unit,
) {
    val busy: Boolean get() = hasPendingRequest()
}

internal fun isRuntimeModuleSettingPathRequestCompatible(
    requestFingerprint: String?,
    requestType: Type?,
    currentFingerprint: String?,
    currentType: Type?,
): Boolean = requestFingerprint != null && requestFingerprint == currentFingerprint &&
    requestType != null && requestType == currentType

/** Keep the request with this editor so a recreated Activity can deliver the result to the same field. */
@Composable
internal fun rememberRuntimeModuleSettingPathPicker(
    gameUri: String,
    packageName: String,
    settingsReady: () -> Boolean,
    descriptorFingerprint: String?,
    onPathSelected: (key: String, path: String, requestFingerprint: String, requestType: Type) -> Boolean,
): RuntimeModuleSettingPathPickerActions {
    val context = LocalContext.current
    val unavailable = stringResource(R.string.runtime_settings_path_unavailable)
    var field by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    var fingerprint by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    var fieldType by rememberSaveable(gameUri, packageName) { mutableStateOf<Type?>(null) }
    var returnedUri by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    val currentReady by rememberUpdatedState(settingsReady)
    val currentSelected by rememberUpdatedState(onPathSelected)

    fun clear() {
        returnedUri = null
        field = null
        fieldType = null
        fingerprint = null
    }

    fun showUnavailable() {
        AppNotice.makeText(context, unavailable, Toast.LENGTH_LONG, AppNotice.Kind.Failure).show()
    }

    fun receive(uri: Uri?) {
        if (fingerprint == null || uri == null) {
            clear()
        } else if (uri.toString().length > MAX_SAVED_PICKER_URI_CHARS) {
            clear()
            showUnavailable()
        } else {
            returnedUri = uri.toString()
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), ::receive)
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), ::receive)

    LaunchedEffect(gameUri, packageName, returnedUri) {
        val uri = returnedUri ?: return@LaunchedEffect
        val key = field ?: return@LaunchedEffect
        val requestFingerprint = fingerprint ?: return@LaunchedEffect
        val type = fieldType ?: return@LaunchedEffect
        val path = try {
            RuntimeModuleSettingPathResolver.resolveLocalPath(context, uri)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (path != null) snapshotFlow { currentReady() }.first { it }
        if (returnedUri != uri || fingerprint != requestFingerprint) return@LaunchedEffect
        if (path == null || !currentSelected(key, path, requestFingerprint, type)) showUnavailable()
        clear()
    }

    return RuntimeModuleSettingPathPickerActions(
        hasPendingRequest = { field != null },
        resolvingKey = if (returnedUri != null) field else null,
        pick = { item ->
            if (field == null && descriptorFingerprint != null && item.type.isPathSetting) {
                field = item.key
                fieldType = item.type
                fingerprint = descriptorFingerprint
                try {
                    if (item.type == Type.FILE) filePicker.launch(arrayOf("*/*")) else folderPicker.launch(null)
                } catch (_: ActivityNotFoundException) {
                    clear()
                    showUnavailable()
                } catch (_: SecurityException) {
                    clear()
                    showUnavailable()
                }
            }
        },
        invalidatePendingRequest = {
            // A late system result must finish before this launcher can be reused.
            if (returnedUri == null) fingerprint = null else clear()
        },
    )
}

private const val MAX_SAVED_PICKER_URI_CHARS = 128 * 1024
