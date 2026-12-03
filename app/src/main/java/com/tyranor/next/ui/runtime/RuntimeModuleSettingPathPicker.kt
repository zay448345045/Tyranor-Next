package com.tyranor.next.ui.runtime

import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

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

/** Give each picker launch its own saved registry key so abandoned results cannot target a retry. */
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
    val invalidPath = stringResource(R.string.runtime_settings_path_rejected)
    var field by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    var fingerprint by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    var fieldType by rememberSaveable(gameUri, packageName) { mutableStateOf<Type?>(null) }
    var requestId by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    var returnedUri by rememberSaveable(gameUri, packageName) { mutableStateOf<String?>(null) }
    val currentReady by rememberUpdatedState(settingsReady)
    val currentSelected by rememberUpdatedState(onPathSelected)

    fun clear() {
        returnedUri = null
        field = null
        fieldType = null
        fingerprint = null
        requestId = null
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

    fun receive(resultRequestId: String, resultType: Type, uri: Uri?) {
        if (requestId != resultRequestId) return
        if (field == null || fingerprint == null || fieldType != resultType || uri == null) {
            clear()
        } else if (uri.toString().length > MAX_SAVED_PICKER_URI_CHARS) {
            clear()
            showUnavailable()
        } else {
            returnedUri = uri.toString()
        }
    }

    fun launchFailed(failedRequestId: String) {
        if (requestId != failedRequestId) return
        clear()
        showUnavailable()
    }

    val activeRequestType = fieldType
    val activeRequestId = requestId
    if (activeRequestId != null && returnedUri == null && activeRequestType != null) {
        key(activeRequestId) {
            RuntimeModuleSettingPathRequestLauncher(
                requestId = activeRequestId,
                type = activeRequestType,
                onResult = ::receive,
                onLaunchFailure = ::launchFailed,
            )
        }
    }

    LaunchedEffect(gameUri, packageName, requestId, returnedUri) {
        val activeRequestId = requestId ?: return@LaunchedEffect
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
        val matchesType = path?.let {
            withContext(Dispatchers.IO) {
                RuntimeModuleSettingPathResolver.matchesExpectedPathType(File(it), type)
            }
        } == true
        if (path != null) snapshotFlow { currentReady() }.first { it }
        if (requestId != activeRequestId || returnedUri != uri || fingerprint != requestFingerprint) return@LaunchedEffect
        if (path == null) showUnavailable()
        else if (!matchesType) showSelectionResult(RuntimeModulePathSelectionResult.INVALID_PATH)
        else showSelectionResult(currentSelected(key, path, requestFingerprint, type))
        clear()
    }

    return RuntimeModuleSettingPathPickerActions(
        hasPendingRequest = { field != null || requestId != null },
        canLaunchRequest = { field == null && requestId == null },
        resolvingKey = if (returnedUri != null) field else null,
        pick = { item ->
            if (field == null && requestId == null && descriptorFingerprint != null && item.type.isPathSetting) {
                field = item.key
                fieldType = item.type
                fingerprint = descriptorFingerprint
                requestId = UUID.randomUUID().toString()
            }
        },
        invalidatePendingRequest = {
            // Removing this request's keyed launcher unregisters its callback. A retry gets a new key.
            clear()
        },
    )
}

@Composable
private fun RuntimeModuleSettingPathRequestLauncher(
    requestId: String,
    type: Type,
    onResult: (requestId: String, type: Type, uri: Uri?) -> Unit,
    onLaunchFailure: (requestId: String) -> Unit,
) {
    val currentOnResult by rememberUpdatedState(onResult)
    val currentOnLaunchFailure by rememberUpdatedState(onLaunchFailure)

    when (type) {
        Type.FILE -> {
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                currentOnResult(requestId, Type.FILE, uri)
            }
            var launched by rememberSaveable(requestId) { mutableStateOf(false) }
            LaunchedEffect(requestId, launched) {
                if (!launched) {
                    launchPathPicker(requestId, currentOnLaunchFailure) {
                        launcher.launch(arrayOf("*/*"))
                        launched = true
                    }
                }
            }
        }
        Type.FOLDER -> {
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                currentOnResult(requestId, Type.FOLDER, uri)
            }
            var launched by rememberSaveable(requestId) { mutableStateOf(false) }
            LaunchedEffect(requestId, launched) {
                if (!launched) {
                    launchPathPicker(requestId, currentOnLaunchFailure) {
                        launcher.launch(null)
                        launched = true
                    }
                }
            }
        }
        else -> LaunchedEffect(requestId) {
            currentOnLaunchFailure(requestId)
        }
    }
}

private inline fun launchPathPicker(
    requestId: String,
    onLaunchFailure: (requestId: String) -> Unit,
    launch: () -> Unit,
) {
    try {
        launch()
    } catch (_: ActivityNotFoundException) {
        onLaunchFailure(requestId)
    } catch (_: SecurityException) {
        onLaunchFailure(requestId)
    } catch (_: IllegalStateException) {
        // The registry may still be finishing a prior cancelled picker on the same Activity.
        onLaunchFailure(requestId)
    }
}

private const val MAX_SAVED_PICKER_URI_CHARS = 16 * 1024
