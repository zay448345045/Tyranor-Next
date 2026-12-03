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
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal val Type.isPathSetting: Boolean get() = this == Type.FILE || this == Type.FOLDER

internal enum class RuntimeModulePathSelectionResult {
    APPLIED,
    BINDING_CHANGED,
    DESCRIPTION_CHANGED,
    INVALID_PATH,
}

internal class RuntimeModuleSettingPathPickerActions(
    private val hasPendingRequest: () -> Boolean,
    private val canLaunchRequest: () -> Boolean,
    val resolvingKey: String?,
    val pick: (RuntimeModuleSettingItemSpec) -> Unit,
    val invalidatePendingRequest: () -> Unit,
) {
    val busy: Boolean get() = hasPendingRequest()
    val canPick: Boolean get() = canLaunchRequest()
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
    onPathSelected: (key: String, path: String, requestFingerprint: String, requestType: Type) -> RuntimeModulePathSelectionResult,
): RuntimeModuleSettingPathPickerActions {
    val context = LocalContext.current
    val unavailable = stringResource(R.string.runtime_settings_path_unavailable)
    val bindingChanged = stringResource(R.string.runtime_settings_binding_changed)
    val descriptionChanged = stringResource(R.string.runtime_settings_description_changed)
    val invalidPath = stringResource(R.string.runtime_settings_input_invalid)
    var field by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    var fingerprint by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    var fieldType by rememberSaveable(gameUri, packageName) { mutableStateOf<Type?>(null) }
    var returnedUri by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    var launcherInFlight by rememberSaveable(gameUri, packageName) { mutableStateOf(false) }
    var launchedInThisComposition by remember(gameUri, packageName) { mutableStateOf(false) }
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

    fun showSelectionResult(result: RuntimeModulePathSelectionResult) {
        val message = when (result) {
            RuntimeModulePathSelectionResult.APPLIED -> return
            RuntimeModulePathSelectionResult.BINDING_CHANGED -> bindingChanged
            RuntimeModulePathSelectionResult.DESCRIPTION_CHANGED -> descriptionChanged
            RuntimeModulePathSelectionResult.INVALID_PATH -> invalidPath
        }
        AppNotice.makeText(context, message, Toast.LENGTH_LONG, AppNotice.Kind.Failure).show()
    }

    fun receive(uri: Uri?) {
        if (!launcherInFlight) return
        launcherInFlight = false
        launchedInThisComposition = false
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

    LaunchedEffect(gameUri, packageName, launcherInFlight) {
        if (!launcherInFlight) return@LaunchedEffect
        // ActivityResultRegistry delivers a completed result before the editor's resumed reload
        // finishes. If the host resumed without a result, release the abandoned request so it
        // cannot leave path fields disabled forever.
        if (launchedInThisComposition) {
            snapshotFlow { currentReady() }.first { !it }
            snapshotFlow { currentReady() }.first { it }
        } else {
            // A restored request can already be foregrounded when this composition starts.
            snapshotFlow { currentReady() }.first { it }
        }
        delay(500)
        if (launcherInFlight && returnedUri == null) {
            launcherInFlight = false
            launchedInThisComposition = false
            clear()
        }
    }

    LaunchedEffect(gameUri, packageName, returnedUri) {
        val uri = returnedUri ?: return@LaunchedEffect
        val key = field ?: run { clear(); return@LaunchedEffect }
        val requestFingerprint = fingerprint ?: run { clear(); return@LaunchedEffect }
        val type = fieldType ?: run { clear(); return@LaunchedEffect }
        val path = try {
            RuntimeModuleSettingPathResolver.resolveLocalPath(context, uri)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (path != null) snapshotFlow { currentReady() }.first { it }
        if (returnedUri != uri || fingerprint != requestFingerprint) return@LaunchedEffect
        if (path == null) showUnavailable()
        else showSelectionResult(currentSelected(key, path, requestFingerprint, type))
        clear()
    }

    return RuntimeModuleSettingPathPickerActions(
        hasPendingRequest = { field != null },
        canLaunchRequest = { !launcherInFlight },
        resolvingKey = if (returnedUri != null) field else null,
        pick = { item ->
            if (field == null && !launcherInFlight && descriptorFingerprint != null && item.type.isPathSetting) {
                field = item.key
                fieldType = item.type
                fingerprint = descriptorFingerprint
                launcherInFlight = true
                launchedInThisComposition = true
                try {
                    if (item.type == Type.FILE) filePicker.launch(arrayOf("*/*")) else folderPicker.launch(null)
                } catch (_: ActivityNotFoundException) {
                    launcherInFlight = false
                    launchedInThisComposition = false
                    clear()
                    showUnavailable()
                } catch (_: SecurityException) {
                    launcherInFlight = false
                    launchedInThisComposition = false
                    clear()
                    showUnavailable()
                } catch (_: IllegalStateException) {
                    // ActivityResultRegistry can still be finishing a cancelled system picker.
                    launcherInFlight = false
                    launchedInThisComposition = false
                    clear()
                    showUnavailable()
                }
            }
        },
        invalidatePendingRequest = {
            // Keep the launcher reserved until its result arrives. This lets the page recover while
            // preventing a late result from being mistaken for a newer selection.
            clear()
        },
    )
}

private const val MAX_SAVED_PICKER_URI_CHARS = 16 * 1024
