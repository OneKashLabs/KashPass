package org.onekash.kashpass.ui.edit

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.onekash.kashpass.platform.QrCodeReader

/**
 * Shows the editor while [vm] has an entry open, or the QR scanner over it. Close goes to
 * [EditorViewModel.requestClose], which shows "Discard?" before dropping changes, and Back to
 * [EditorViewModel.back], which first closes an open group or tag field. Scan QR code
 * asks for the camera permission at the tap, and only then; Choose image opens the Photo Picker,
 * which needs none, between [onPickerOpened] and [onPickerClosed] so leaving for the picker
 * doesn't lock the vault. The generator's Copy goes through [copyToClipboard], which returns
 * false when nothing was copied.
 */
@Composable
fun EditorRoute(vm: EditorViewModel, copyToClipboard: (String) -> Boolean, onPickerOpened: () -> Unit = {}, onPickerClosed: () -> Unit = {}) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startScan() else vm.cameraUnavailable()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        onPickerClosed()
        val resolver = context.contentResolver
        vm.readImage(uri?.let { { QrCodeReader.decodeImage(resolver, it) } })
    }
    val current = state ?: return
    val scan = {
        when {
            !context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) -> vm.cameraUnavailable()
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> vm.startScan()
            else -> permission.launch(Manifest.permission.CAMERA)
        }
    }
    val chooseImage = {
        vm.imagePickStarted()
        onPickerOpened()
        try {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (e: ActivityNotFoundException) {
            onPickerClosed()
            vm.readImage(null)
        }
    }
    BackHandler(enabled = !current.saving && !current.otp.scanning) { vm.back() }
    if (current.otp.scanning) {
        val generation = vm.scanGeneration
        QrScanner(
            problem = current.otp.scanProblem,
            onText = { text -> vm.onScanned(text, generation) },
            onCameraFailed = vm::cameraFailed,
            onChooseImage = {
                vm.stopScan()
                chooseImage()
            },
            onClose = vm::stopScan,
        )
        return
    }
    EntryEditor(
        state = current,
        password = vm.password,
        otpKey = vm.otpKey,
        otpActions = OtpSectionActions(
            onScan = scan,
            onChooseImage = chooseImage,
            onEnterKey = vm::openOtpKey,
            onKeyChanged = vm::otpKeyChanged,
            onSwitch = vm::setOtpOn,
            onUndoRemove = { vm.setOtpOn(true) },
            onToggleSettings = vm::toggleOtpSettings,
            onDigits = vm::setOtpDigits,
            onPeriod = vm::setOtpPeriod,
            onAlgorithm = vm::setOtpAlgorithm,
        ),
        passwordActions = PasswordActions(
            onChanged = vm::passwordChanged,
            onGenerate = vm::generate,
            onToggleShown = vm::toggleShown,
            onToggleOptions = vm::toggleOptions,
            onOptions = vm::setOptions,
            onCopy = { vm.copyPassword(copyToClipboard) },
            onUndo = vm::undoGenerate,
        ),
        onTitle = vm::setTitle,
        onUserName = vm::setUserName,
        onUrl = vm::setUrl,
        onNotes = vm::setNotes,
        onGroup = vm::selectGroup,
        onSave = vm::save,
        onClose = vm::requestClose,
        groupNameActions = GroupNameActions(
            onOpen = vm::openGroupName,
            onTyped = vm::typeGroupName,
            onConfirm = vm::confirmGroupName,
            onCancel = vm::cancelGroupName,
        ),
        onTags = vm::changeTags,
    )
}
