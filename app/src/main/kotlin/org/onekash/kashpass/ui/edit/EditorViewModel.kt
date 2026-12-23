package org.onekash.kashpass.ui.edit

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.onekash.kashpass.platform.ImageScan
import org.onekash.kashpass.session.EditCheck
import org.onekash.kashpass.session.SaveCoordinator
import org.onekash.kashpass.session.SessionHolder
import org.onekash.kashpass.vault.doc.ProtectedText
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.edit.EditResult
import org.onekash.kashpass.vault.edit.EntryDraft
import org.onekash.kashpass.vault.edit.EntryEdits
import org.onekash.kashpass.vault.edit.EntryGroups
import org.onekash.kashpass.vault.edit.EntryTags
import org.onekash.kashpass.vault.edit.GroupChoice
import org.onekash.kashpass.vault.edit.Place
import org.onekash.kashpass.vault.edit.named
import org.onekash.kashpass.vault.generate.GeneratorOptions
import org.onekash.kashpass.vault.generate.GeneratorOptionsStore
import org.onekash.kashpass.vault.generate.PasswordGenerator
import org.onekash.kashpass.vault.otp.OtpAlgorithm
import org.onekash.kashpass.vault.otp.OtpChange
import org.onekash.kashpass.vault.otp.OtpInput
import org.onekash.kashpass.vault.otp.OtpSpec
import org.onekash.kashpass.vault.save.SaveResult

/** What the editor shows; null while no entry is being edited or added. */
data class EditorUiState(
    /** The entry being edited, or null when adding one. */
    val entryId: String?,
    val title: String,
    val userName: String,
    val url: String,
    val notes: String,
    /** The group the entry goes into (null: the top level), unless [newGroup] is set. */
    val groupId: String?,
    val groups: List<GroupChoice>,
    val saving: Boolean = false,
    /** Why the last save stopped, shown in the editor, or null. */
    val problem: SaveResult? = null,
    /** Standard fields stored protected; the editor shows them without keyboard learning. */
    val protectedKeys: Set<String> = emptySet(),
    /** True after a close with unsaved changes; "Discard?" shows in Cancel's place until tapped. */
    val discardConfirm: Boolean = false,
    val otp: OtpEditorState = OtpEditorState(),
    val generator: GeneratorState = GeneratorState(),
    /** True when the entry is in the recycle bin: no group shows, and a save leaves it there. */
    val inRecycleBin: Boolean = false,
    /** The name of the group Save creates for the entry, or null. */
    val newGroup: String? = null,
    /** The text of the open "New group name" field, or null while it is closed. */
    val groupName: String? = null,
    val tags: TagEditorState = TagEditorState(),
    /**
     * True when the entry being edited had a blank title as the editor opened; Save then doesn't
     * ask for one. False for a new entry.
     */
    val openedUntitled: Boolean = false,
) {
    val adding: Boolean get() = entryId == null

    /** True when Save waits for a title: it is blank, in a new entry or one that had a title. */
    val needsTitle: Boolean get() = title.isBlank() && !openedUntitled

    /** True while Save is disabled: no title, or a one-time code key or period it can't write. */
    val blocksSave: Boolean get() = needsTitle || otp.blocksSave

    /** The group that has the typed [groupName] already, or null. */
    val groupNamed: GroupChoice? get() = groupName?.let(groups::named)

    /**
     * Returns the state with the typed group name taken and its field closed: a group that has
     * the name is chosen, another name becomes [newGroup], and a name with nothing in it leaves
     * the choice as it was.
     */
    internal fun withGroupName(): EditorUiState {
        val name = groupName?.let(EntryGroups::cleanName) ?: return copy(groupName = null)
        val existing = groupNamed ?: return copy(groupName = null, newGroup = name)
        return copy(groupName = null, newGroup = null, groupId = existing.id)
    }

    /** Returns the state Save saves: what is typed in an open group or tag field is taken. */
    internal fun confirmed(): EditorUiState = withGroupName().copy(tags = tags.commit())

    override fun toString() = "EditorUiState(adding=$adding, saving=$saving)"
}

/**
 * The password field and its generator. Holds no password: the text is in
 * [EditorViewModel.password].
 */
data class GeneratorState(
    val options: GeneratorOptions = GeneratorOptions(),
    /** True while the options show under the field. */
    val open: Boolean = false,
    /** True while the password is readable. */
    val shown: Boolean = false,
    /** True once a password was generated, while the field has text. */
    val canCopy: Boolean = false,
    /** True when generating replaced a password that Undo can bring back. */
    val canUndo: Boolean = false,
    val copyResult: PasswordCopy = PasswordCopy.NONE,
)

/** What the last Copy did with the password now in the field. */
enum class PasswordCopy { NONE, COPIED, FAILED }

/**
 * The editor's one-time code section. [current] is the code the entry has (null: none or none
 * usable), [hasKeyFields] true when it has fields that switching off deletes, [replaces] the
 * older key fields a new key removes. The key itself is only in [EditorViewModel.otpKey];
 * [keyValid] and [keyProblem] describe it, and [linkIssuer] and [linkAccount] name what a valid
 * link is for. [digits], [period] (as typed) and [algorithm] are the settings a new key is saved
 * with.
 */
data class OtpEditorState(
    val current: OtpSummary? = null,
    val hasKeyFields: Boolean = false,
    val replaces: List<String> = emptyList(),
    /** True when the key field is open (Enter key, Replace, or a scanned or chosen code). */
    val keyOpen: Boolean = false,
    /**
     * True after switching off an entry with key fields, until Undo; Save removes every key
     * field.
     */
    val removed: Boolean = false,
    /** True once the section is opened: the switch turned on, Enter key, Replace, or a scan. */
    val setupOpen: Boolean = false,
    val keyValid: Boolean = false,
    val keyProblem: OtpInput.Invalid? = null,
    val digits: Int = OtpSpec.DEFAULT_DIGITS,
    val period: String = OtpSpec.DEFAULT_PERIOD.toString(),
    val algorithm: OtpAlgorithm = OtpSpec.DEFAULT_ALGORITHM,
    val settingsOpen: Boolean = false,
    /** Why the last scan or image gave no key, or null. */
    val scanProblem: ScanProblem? = null,
    /** True while the camera scanner covers the editor. */
    val scanning: Boolean = false,
    val linkIssuer: String? = null,
    val linkAccount: String? = null,
) {
    /** True when the switch is on: key fields not removed, or the user turned it on. */
    val switchOn: Boolean get() = !removed && (current != null || hasKeyFields || setupOpen)

    /** The typed period, or null when it is not a whole number of seconds in [OtpInput.PERIOD]. */
    val periodSeconds: Long? get() = period.trim().toLongOrNull()?.takeIf { it in OtpInput.PERIOD }

    /** True when the section holds something Save cannot write: an invalid key or period. */
    val blocksSave: Boolean get() = keyOpen && !removed && (keyProblem != null || (keyValid && periodSeconds == null))

    /** True when Save changes the one-time code. */
    val changes: Boolean get() = removed || (keyOpen && (keyValid || keyProblem != null))
}

/** The settings of an entry's current code, for the section's summary line. */
data class OtpSummary(val digits: Int, val period: Long)

/** Why a scan or a chosen image gave no key. */
enum class ScanProblem { CAMERA_OFF, CAMERA_FAILED, NOT_A_SETUP_LINK, HOTP_LINK, STEAM_LINK, LINK_SETTINGS, NO_QR_CODE, UNREADABLE_IMAGE }

/** What a close request does; see [resolveEditorDismiss]. */
enum class EditorDismiss { DISMISS, SHOW_CONFIRM, BLOCKED }

/**
 * Resolves a close request. A running save blocks it; with nothing changed it closes; with changes
 * the first request shows the confirmation and the second, once it shows, closes.
 */
fun resolveEditorDismiss(saving: Boolean, hasChanges: Boolean, confirmShowing: Boolean): EditorDismiss = when {
    saving -> EditorDismiss.BLOCKED
    !hasChanges -> EditorDismiss.DISMISS
    confirmShowing -> EditorDismiss.DISMISS
    else -> EditorDismiss.SHOW_CONFIRM
}

/** A short message for the screen behind the editor. */
enum class EditorNotice { UPDATED, ENTRY_GONE, CHECK_FAILED, TIMED_OUT, SLOW }

/** What Save did, for the browser to show once the editor has closed. */
sealed interface SaveNotice {
    data object Saved : SaveNotice

    /**
     * Saved, with the entry moved or put in a new group: [group] is the group's label, null for
     * the top level.
     */
    data class SavedIn(val group: String?) : SaveNotice

    /** Not saved: the vault has no such entry. */
    data object EntryGone : SaveNotice
}

/**
 * Edits and adds entries for the unlocked session. Lives in the activity's view model store, so a
 * configuration change keeps an edit in progress; nothing is saved to instance state, and a lock
 * ([SessionHolder.current] turning null) discards the edit and wipes the password and key fields.
 * [EditorViewModelTest] pins each transition.
 */
class EditorViewModel(
    private val sessions: SessionHolder,
    private val coordinator: SaveCoordinator,
    private val generatorOptions: GeneratorOptionsStore,
    private val now: () -> Instant = Instant::now,
    /** Runs whole-document work (copy, history, index) off the main thread. */
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val mutable = MutableStateFlow<EditorUiState?>(null)
    private val notices = MutableSharedFlow<EditorNotice>(extraBufferCapacity = 4)

    val state: StateFlow<EditorUiState?> = mutable.asStateFlow()

    /** Messages from the checks before the editor opens, while the browser shows. */
    val messages: SharedFlow<EditorNotice> = notices.asSharedFlow()

    private val saveNotices = Channel<SaveNotice>(Channel.CONFLATED)

    /**
     * What Save did, directly or through Retry on the save-problem sheet. Buffered until the
     * browser collects it, since the editor covers the browser until it closes; a lock drops it.
     */
    val saved: Flow<SaveNotice> = saveNotices.receiveAsFlow()

    // What [saved] reports when the save in progress succeeds. A lock closes the editor before
    // that save's result reaches it, and [close] clears this, so the next unlock shows no notice.
    private var pendingNotice: SaveNotice? = null

    /**
     * The password field. Never saved to instance state; cleared whenever the editor closes. Call
     * [passwordChanged] after it changes.
     */
    val password = TextFieldState()

    /**
     * The one-time code key field: a setup key or an `otpauth://totp/` link. Never saved to
     * instance state; cleared whenever the editor closes. Call [otpKeyChanged] after it changes.
     */
    val otpKey = TextFieldState()

    // The entry a save in progress sets a key on, for [codeSetUp].
    private var pendingSetUp: String? = null

    // The entry's code when the editor opened: a Set with the same key and settings reports no
    // set-up.
    private var currentSpec: OtpSpec? = null

    // The key text [otpKeyChanged] last read; a link's settings apply only when the text changes,
    // not when the key field is shown again.
    private var lastKey = CharArray(0)
    private val setUps = Channel<String>(Channel.CONFLATED)

    /**
     * Emits the entry id after a save that set a one-time code succeeds, directly or through
     * Retry on the save-problem sheet, so the browser opens the entry with its code. Buffered
     * until the browser collects it; a lock drops it.
     */
    val codeSetUp: Flow<String> = setUps.receiveAsFlow()

    // The fields as the editor opened them, to tell whether a close loses anything. The password
    // copy is wiped on close, like the field.
    private var baseline: EditorUiState? = null
    private val baselinePassword = SecretCopy()

    // The password last generated, and those generating replaced, the newest last, for Undo.
    private val generated = SecretCopy()
    private val replaced = ArrayDeque<SecretCopy>()

    // The password Copy last tried to take, for [GeneratorState.copyResult].
    private val copied = SecretCopy()

    // The password Copy last put on the clipboard. It can be on a site from then on, so
    // [generate] keeps it for Undo.
    private val taken = SecretCopy()

    /** True while a copy of a password is held for Copy or Undo, for tests. */
    internal val holdsPasswords: Boolean get() = !generated.isEmpty || !copied.isEmpty || !taken.isEmpty || replaced.isNotEmpty()

    init {
        viewModelScope.launch {
            sessions.current.filter { it == null }.collect {
                // A running check would use the key of a released session.
                checking?.cancel()
                retry = null
                setUps.tryReceive()
                saveNotices.tryReceive()
                close()
            }
        }
        // Retry and Save as copy write the edit as it was at Save, Reload drops it, and each closes
        // the editor when it succeeds. Their sheet can be swiped away while they run, so the
        // editor takes no changes until they end.
        viewModelScope.launch {
            coordinator.resolving.collect { running ->
                if (mutable.value?.problem != null) change { copy(saving = running) }
            }
        }
        // A retry from the choices sheet that succeeds finishes this edit too.
        viewModelScope.launch {
            coordinator.results.collect { event ->
                if (event.result is SaveResult.Saved && mutable.value?.problem != null) finishSave()
            }
        }
    }

    /**
     * Opens the editor on [entryId] after re-reading the file: when it changed, the session is
     * reloaded first and the editor shows the latest version, or reports the entry gone. A tap
     * while a check runs is ignored.
     */
    fun startEdit(entryId: String) {
        if (checking?.isActive == true) return
        checking = viewModelScope.launch {
            when (val check = coordinator.refreshForEdit(entryId)) {
                EditCheck.Locked -> return@launch
                EditCheck.EntryGone -> {
                    notices.tryEmit(EditorNotice.ENTRY_GONE)
                    return@launch
                }
                is EditCheck.Failed -> {
                    retry = { startEdit(entryId) }
                    notices.tryEmit(
                        when {
                            check.timedOut -> EditorNotice.TIMED_OUT
                            check.slow -> EditorNotice.SLOW
                            else -> EditorNotice.CHECK_FAILED
                        },
                    )
                    return@launch
                }
                EditCheck.Updated -> notices.tryEmit(EditorNotice.UPDATED)
                EditCheck.Ready -> Unit
            }
            val document = sessions.current.value?.session?.opened?.document ?: return@launch
            val opening = withContext(compute) { read(document, entryId) }
            if (sessions.current.value?.session?.opened?.document !== document) return@launch
            if (opening == null) {
                notices.tryEmit(EditorNotice.ENTRY_GONE)
                return@launch
            }
            password.setTextAndPlaceCursorAtEnd(opening.password.reveal())
            currentSpec = opening.spec
            open(opening.state)
        }
    }

    private class Opening(val state: EditorUiState, val password: ProtectedText, val spec: OtpSpec?)

    // What the editor shows of [entryId], or null when [document] doesn't have it.
    private fun read(document: VaultDocument, entryId: String): Opening? {
        val draft = EntryEdits.draftOf(document, entryId) ?: return null
        val otp = EntryEdits.otpOf(document, entryId)
        val place = EntryGroups.placeOf(document, entryId)
        val state = EditorUiState(
            entryId, draft.title, draft.userName, draft.url, draft.notes,
            groupId = (place as? Place.InGroup)?.id,
            groups = EntryEdits.groups(document),
            inRecycleBin = place == Place.InRecycleBin,
            tags = TagEditorState(draft.tags.orEmpty(), EntryTags.of(document)),
            protectedKeys = EntryEdits.protectedKeys(document, entryId),
            openedUntitled = draft.title.isBlank(),
            otp = OtpEditorState(
                current = otp?.spec?.let { OtpSummary(it.digits, it.period) },
                hasKeyFields = otp?.hasKeyFields == true,
                replaces = otp?.replaces.orEmpty(),
            ),
        )
        return Opening(state, draft.password, otp?.spec)
    }

    // The re-read before Edit or New entry; a tap while it runs is ignored.
    private var checking: kotlinx.coroutines.Job? = null

    // The last failed check, for Try again.
    private var retry: (() -> Unit)? = null

    /** Runs the last failed check again: Try again on [EditorNotice.TIMED_OUT]. */
    fun retryCheck() {
        retry?.also { retry = null }?.invoke()
    }


    /**
     * Opens the editor on a new entry in [groupId] (the top level when null, or when the latest
     * version of the file doesn't have it), with the vault's default user name and an empty
     * password. The file is re-read first, as for an edit; a tap while that check runs is ignored.
     */
    fun startAdd(groupId: String?) {
        if (checking?.isActive == true) return
        checking = viewModelScope.launch {
            when (val check = coordinator.refreshForAdd()) {
                EditCheck.Locked -> return@launch
                is EditCheck.Failed -> {
                    retry = { startAdd(groupId) }
                    notices.tryEmit(
                        when {
                            check.timedOut -> EditorNotice.TIMED_OUT
                            check.slow -> EditorNotice.SLOW
                            else -> EditorNotice.CHECK_FAILED
                        },
                    )
                    return@launch
                }
                EditCheck.Updated -> notices.tryEmit(EditorNotice.UPDATED)
                EditCheck.Ready, EditCheck.EntryGone -> Unit
            }
            val document = sessions.current.value?.session?.opened?.document ?: return@launch
            val state = withContext(compute) {
                val groups = EntryEdits.groups(document)
                EditorUiState(
                    null, "", EntryEdits.newDraft(document, ProtectedText.of("")).userName, "", "",
                    groupId = groupId?.takeIf { id -> groups.any { it.id == id && !it.isTopLevel } },
                    groups = groups,
                    protectedKeys = EntryEdits.protectedKeys(document, null),
                    tags = TagEditorState(known = EntryTags.of(document)),
                )
            }
            if (sessions.current.value?.session?.opened?.document !== document) return@launch
            password.clearText()
            open(state)
        }
    }

    private fun open(opened: EditorUiState) {
        val state = opened.copy(generator = GeneratorState(generatorOptions.read()))
        generation++
        clearGenerated()
        mutable.value = state
        baseline = state
        baselinePassword.set(password.text)
    }

    /**
     * Returns true when a field differs from how the editor opened, with typed text in an open
     * group or tag field taken as Save takes it. The generator settings and the order of the tags
     * don't count.
     */
    private fun hasChanges(state: EditorUiState): Boolean {
        val b = baseline ?: return false
        val s = state.confirmed()
        if (s.title != b.title || s.userName != b.userName || s.url != b.url || s.notes != b.notes || s.groupId != b.groupId || s.newGroup != null) return true
        if (s.tags.applied.toSet() != b.tags.applied.toSet()) return true
        if (s.otp.changes) return true
        return !baselinePassword.matches(password.text)
    }

    /**
     * Runs Back: closes the open group or tag field and drops its text, else asks to close the
     * editor ([requestClose]).
     */
    fun back() {
        val s = mutable.value ?: return
        when {
            s.saving -> Unit
            s.groupName != null -> cancelGroupName()
            s.tags.input != null -> changeTags { cancel() }
            else -> requestClose()
        }
    }

    /** Runs Close: see [resolveEditorDismiss]. */
    fun requestClose() {
        val s = mutable.value ?: return
        when (resolveEditorDismiss(s.saving, hasChanges(s), s.discardConfirm)) {
            EditorDismiss.DISMISS -> close()
            EditorDismiss.SHOW_CONFIRM -> change { copy(discardConfirm = true) }
            EditorDismiss.BLOCKED -> Unit
        }
    }

    fun setTitle(value: String) = change { copy(title = value) }
    fun setUserName(value: String) = change { copy(userName = value) }
    fun setUrl(value: String) = change { copy(url = value) }
    fun setNotes(value: String) = change { copy(notes = value) }
    fun selectGroup(id: String?) = change { copy(groupId = id, newGroup = null) }

    /**
     * Opens the "New group name" field, with the name chosen before; text in the tag field is
     * added first, so one of the two is open at a time.
     */
    fun openGroupName() = change { copy(groupName = newGroup.orEmpty(), tags = tags.commit()) }

    /**
     * Takes the name field's text while the field is open: a text field that leaves the screen
     * sends its text once more.
     */
    fun typeGroupName(text: String) = change { if (groupName == null) this else copy(groupName = text) }

    /** Takes the typed name ([EditorUiState.withGroupName]). */
    fun confirmGroupName() = change { withGroupName() }

    /** Closes the name field, with the group chosen before. */
    fun cancelGroupName() = change { copy(groupName = null) }

    /** Changes the tags; opening the tag field takes a typed group name first. */
    fun changeTags(edit: TagEditorState.() -> TagEditorState) = change {
        val next = copy(tags = tags.edit())
        if (next.tags.input == null) next else next.withGroupName()
    }

    // Counts editor openings and closes; a scan or image result from an earlier one is dropped.
    private var generation = 0L

    /** Identifies the open edit; pass it back with a scan or image result. */
    val scanGeneration: Long get() = generation

    /** Shows the camera scanner; call after the camera permission is granted. */
    fun startScan() {
        imageEpoch++
        change { copy(otp = otp.copy(scanning = true, scanProblem = null)) }
    }

    /** Closes the scanner: Close or Back. */
    fun stopScan() = change { copy(otp = otp.copy(scanning = false, scanProblem = null)) }

    /** Reports that the camera permission was refused or the phone has no camera. */
    fun cameraUnavailable() = change { copy(otp = otp.copy(scanning = false, scanProblem = ScanProblem.CAMERA_OFF)) }

    /** Reports that the camera failed to open. */
    fun cameraFailed() = change { copy(otp = otp.copy(scanning = false, scanProblem = ScanProblem.CAMERA_FAILED)) }

    /**
     * Takes the text of a QR code the scanner found during edit [generation]. An `otpauth://`
     * link closes the scanner and fills the key field. Other text, and a link of another type or
     * with counter-based, Steam or unsupported settings, shows why it can't be used and scanning
     * goes on. Returns true
     * when the link was taken.
     */
    fun onScanned(text: String, generation: Long): Boolean {
        if (generation != this.generation || mutable.value?.otp?.scanning != true) return false
        val refused = if (!isSetupLink(text)) ScanProblem.NOT_A_SETUP_LINK else unusableLink(text)
        if (refused != null) {
            change { copy(otp = otp.copy(scanProblem = refused)) }
            return false
        }
        fillKey(text)
        return true
    }

    // The reason a setup link needs a different QR code, or null when the key field can take it
    // (a link with an empty, short or badly written key goes there, which names the problem).
    private fun unusableLink(text: String): ScanProblem? = when ((OtpInput.parse(text) as? OtpInput.Invalid)?.problem) {
        OtpInput.Problem.NOT_A_LINK -> ScanProblem.NOT_A_SETUP_LINK
        OtpInput.Problem.HOTP -> ScanProblem.HOTP_LINK
        OtpInput.Problem.STEAM -> ScanProblem.STEAM_LINK
        OtpInput.Problem.UNSUPPORTED_ALGORITHM, OtpInput.Problem.UNSUPPORTED_DIGITS, OtpInput.Problem.BAD_PERIOD -> ScanProblem.LINK_SETTINGS
        else -> null
    }

    // The edit the open Photo Picker belongs to; its result is dropped once that edit ends.
    private var pickGeneration = -1L

    // Bumped when the user changes the key another way (switch off, Enter key, Replace, Scan,
    // typing), so an image still being read is dropped.
    private var imageEpoch = 0L

    /** Records that the Photo Picker opens for the current edit. */
    fun imagePickStarted() {
        pickGeneration = generation
    }

    /**
     * Reads the image the Photo Picker returned with [read], off the main thread, and takes what
     * it held; a read that throws counts as [ImageScan.Unreadable]. Does nothing when the picker
     * was cancelled ([read] null), the edit it opened for has ended, or the user changed the key
     * another way while it was read.
     */
    fun readImage(read: (suspend () -> ImageScan)?) {
        val forEdit = pickGeneration
        pickGeneration = -1L
        if (read == null || forEdit != generation) return
        val epoch = imageEpoch
        viewModelScope.launch {
            val scan = withContext(compute) {
                try {
                    read()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ImageScan.Unreadable
                } catch (e: OutOfMemoryError) {
                    ImageScan.Unreadable
                }
            }
            if (epoch == imageEpoch) onImage(scan, forEdit)
        }
    }

    /** Takes what a chosen image held, during edit [generation]. */
    fun onImage(scan: ImageScan, generation: Long) {
        if (generation != this.generation || mutable.value == null) return
        when (scan) {
            is ImageScan.Found -> {
                val refused = if (!isSetupLink(scan.text)) ScanProblem.NOT_A_SETUP_LINK else unusableLink(scan.text)
                if (refused == null) fillKey(scan.text) else change { copy(otp = otp.copy(scanProblem = refused)) }
            }
            ImageScan.NoQrCode -> change { copy(otp = otp.copy(scanProblem = ScanProblem.NO_QR_CODE)) }
            ImageScan.Unreadable -> change { copy(otp = otp.copy(scanProblem = ScanProblem.UNREADABLE_IMAGE)) }
        }
    }

    private fun isSetupLink(text: String) = OtpInput.isLink(text)

    private fun fillKey(text: String) {
        otpKey.setTextAndPlaceCursorAtEnd(text.trim())
        change { copy(otp = otp.copy(scanning = false, scanProblem = null, keyOpen = true, removed = false, setupOpen = true)) }
        otpKeyChanged()
    }

    /** Opens the key field: Enter key, or Replace on an entry with a key. */
    fun openOtpKey() {
        imageEpoch++
        change { copy(otp = otp.copy(keyOpen = true, removed = false, setupOpen = true, scanProblem = null)) }
    }

    /**
     * Reads [otpKey] again. A valid link, when the text changed since the last call, sets the
     * settings from its parameters and, on a new entry, fills an empty title and user name from
     * its issuer and account; a filled field never changes. A valid link's issuer and account,
     * without bidirectional control characters, go to [OtpEditorState.linkIssuer] and
     * [OtpEditorState.linkAccount] so the section shows what the link is for.
     */
    fun otpKeyChanged() {
        val text = otpKey.text.toString()
        val input = OtpInput.parse(text)
        val chars = text.toCharArray()
        val changed = !chars.contentEquals(lastKey)
        if (changed) imageEpoch++
        lastKey.fill('\u0000')
        lastKey = chars
        change {
            val link = (input as? OtpInput.Valid)?.takeIf { it.fromLink }
            var next = copy(
                otp = otp.copy(
                    keyValid = input is OtpInput.Valid,
                    keyProblem = input as? OtpInput.Invalid,
                    linkIssuer = link?.issuer?.let(::withoutBidi),
                    linkAccount = link?.account?.let(::withoutBidi),
                ),
            )
            if (changed && input is OtpInput.Valid && input.fromLink) {
                // The link's issuer and account fill only a new entry.
                val adding = entryId == null
                next = next.copy(
                    title = if (adding) title.ifEmpty { input.issuer?.let(::withoutBidi).orEmpty() } else title,
                    userName = if (adding) userName.ifEmpty { input.account?.let(::withoutBidi).orEmpty() } else userName,
                    otp = next.otp.copy(digits = input.setup.digits, period = input.setup.period.toString(), algorithm = input.setup.algorithm),
                )
            }
            next
        }
    }

    /**
     * Turns the one-time code section on or off. On shows the setup buttons, or takes back a
     * removal. Off drops the key typed, scanned or being read from an image, and the settings
     * with it; an entry with key fields has them marked for removal on Save, and Undo or
     * switching on again takes it back.
     */
    fun setOtpOn(on: Boolean) {
        if (on) {
            change { copy(otp = otp.copy(removed = false, setupOpen = true)) }
            return
        }
        imageEpoch++
        clearOtpKey()
        change {
            copy(
                otp = OtpEditorState(
                    current = otp.current,
                    hasKeyFields = otp.hasKeyFields,
                    replaces = otp.replaces,
                    removed = otp.current != null || otp.hasKeyFields,
                ),
            )
        }
    }

    // Wipes the key field and the copy of it [otpKeyChanged] keeps.
    private fun clearOtpKey() {
        otpKey.clearText()
        lastKey.fill('\u0000')
        lastKey = CharArray(0)
    }

    fun toggleOtpSettings() = change { copy(otp = otp.copy(settingsOpen = !otp.settingsOpen)) }
    fun setOtpDigits(digits: Int) = change { copy(otp = otp.copy(digits = digits.coerceIn(OtpInput.DIGITS))) }
    fun setOtpPeriod(text: String) = change { copy(otp = otp.copy(period = text.filter { it.isDigit() }.take(5))) }
    fun setOtpAlgorithm(algorithm: OtpAlgorithm) = change { copy(otp = otp.copy(algorithm = algorithm)) }

    /**
     * Puts a generated password in the field, shows it and stores the options it was made with.
     * Keeps for [undoGenerate] the password it replaces, unless that one was itself generated and
     * not copied; the saved one when the user emptied the field; and the one Copy last took,
     * wherever it went since. Does nothing while a save runs.
     */
    fun generate() {
        val s = mutable.value ?: return
        if (s.saving) return
        val emptied = password.text.isEmpty()
        if (emptied && replaced.isEmpty() && !baselinePassword.isEmpty) replaced += baselinePassword.duplicate()
        if (!taken.isEmpty && !taken.matches(password.text) && replaced.none { it.sameAs(taken) }) replaced += taken.duplicate()
        if (!emptied && !isDisposable()) replaced += SecretCopy().also { it.set(password.text) }
        val made = PasswordGenerator.generate(s.generator.options)
        generated.take(made)
        password.setTextAndPlaceCursorAtEnd(String(made))
        generatorOptions.write(s.generator.options)
        change { copy(generator = generator.copy(shown = true, canUndo = replaced.isNotEmpty())) }
        passwordChanged()
    }

    // True when the field holds the password last generated and Copy didn't take it. The field
    // itself is compared, since [passwordChanged] arrives after an edit.
    private fun isDisposable() = !generated.isEmpty && generated.matches(password.text) && !taken.matches(password.text)

    /**
     * Changes the generator options. While the field holds the password last generated and Copy
     * didn't take it, a new one replaces it; any other password stays. Does nothing while a save
     * runs.
     */
    fun setOptions(edit: GeneratorOptions.() -> GeneratorOptions) {
        val s = mutable.value ?: return
        val options = s.generator.options.edit()
        if (s.saving || options == s.generator.options) return
        change { copy(generator = generator.copy(options = options)) }
        if (isDisposable()) generate()
    }

    fun toggleOptions() = change { copy(generator = generator.copy(open = !generator.open)) }

    fun toggleShown() = change { copy(generator = generator.copy(shown = !generator.shown)) }

    /**
     * Reads [password] again: Copy shows only while the field has text, and what the last Copy did
     * only while the text is the same.
     */
    fun passwordChanged() = change {
        val sameAsCopied = !copied.isEmpty && copied.matches(password.text)
        copy(
            generator = generator.copy(
                canCopy = !generated.isEmpty && password.text.isNotEmpty(),
                copyResult = if (sameAsCopied) generator.copyResult else PasswordCopy.NONE,
            ),
        )
    }

    /**
     * Copies the field through [toClipboard], which returns false when nothing was copied. Does
     * nothing for an empty field or while a save runs.
     */
    fun copyPassword(toClipboard: (String) -> Boolean) {
        val text = password.text.toString()
        if (text.isEmpty() || mutable.value?.saving != false) return
        copied.set(text)
        val result = if (toClipboard(text)) PasswordCopy.COPIED else PasswordCopy.FAILED
        if (result == PasswordCopy.COPIED) taken.set(text)
        change { copy(generator = generator.copy(copyResult = result)) }
    }

    /**
     * Brings back the password the last [generate] kept, hidden, and closes the options; again,
     * the one before it. Does nothing without one or while a save runs.
     */
    fun undoGenerate() {
        if (mutable.value?.saving != false) return
        val last = replaced.removeLastOrNull() ?: return
        password.setTextAndPlaceCursorAtEnd(last.reveal())
        last.clear()
        generated.clear()
        copied.clear()
        change { copy(generator = GeneratorState(generator.options, canUndo = replaced.isNotEmpty())) }
    }

    private fun clearGenerated() {
        generated.clear()
        copied.clear()
        taken.clear()
        replaced.forEach { it.clear() }
        replaced.clear()
    }

    /**
     * Saves the entry. With nothing changed it closes without saving; otherwise the change is
     * saved at once and the editor closes after a verified save, or stays open with the reason.
     * Text in an open group or tag field is taken first ([EditorUiState.confirmed]). Does nothing
     * while [EditorUiState.blocksSave].
     */
    fun save() {
        val s = mutable.value?.confirmed() ?: return
        if (s.saving || s.blocksSave) return
        val unlocked = sessions.current.value ?: return
        val document = unlocked.session.opened.document
        val otp = otpChange(s.otp) ?: return
        val chars = password.text.toString().toCharArray()
        val draft = EntryDraft(s.title, s.userName, ProtectedText.of(chars), s.url, s.notes, otp, s.tags.applied)
        change { s.copy(saving = true, problem = null) }
        pendingSetUp = null
        viewModelScope.launch {
            val edited = when (val outcome = withContext(compute) { applyTo(document, s, draft) }) {
                Outcome.Unchanged -> return@launch close()
                Outcome.EntryGone -> {
                    saveNotices.trySend(SaveNotice.EntryGone)
                    return@launch close()
                }
                is Outcome.Edited -> outcome
            }
            val current = currentSpec
            if (otp is OtpChange.Set && (current == null || !otp.setup.spec().sameAs(current))) pendingSetUp = edited.entryId
            pendingNotice = edited.notice
            val result = coordinator.save(edited.document, basedOn = unlocked).await()
            when (result) {
                null -> close()
                is SaveResult.Saved -> finishSave()
                else -> change { copy(saving = false, problem = result) }
            }
        }
    }

    private sealed interface Outcome {
        data object Unchanged : Outcome
        data object EntryGone : Outcome
        class Edited(val document: VaultDocument, val entryId: String, val notice: SaveNotice) : Outcome
    }

    // Applies [s] to [document] in one version: the fields, then the new group, then the move, so
    // the history item an edit adds holds the entry as it was. An entry in the recycle bin stays
    // there.
    private fun applyTo(document: VaultDocument, s: EditorUiState, draft: EntryDraft): Outcome {
        val at = now()
        val entryId = s.entryId
        fun withGroup(base: VaultDocument) = s.newGroup?.let { EntryGroups.add(base, it, at) }
        val savedIn = SaveNotice.SavedIn(s.newGroup ?: s.groups.firstOrNull { it.id == s.groupId }?.label)
        if (entryId == null) {
            val group = withGroup(document)
            val added = EntryEdits.add(group?.document ?: document, group?.groupId ?: s.groupId, draft, at)
            return Outcome.Edited(added.document, added.entryId, if (group == null) SaveNotice.Saved else savedIn)
        }
        val edited = when (val result = EntryEdits.edit(document, entryId, draft, at)) {
            EditResult.Unchanged -> document
            EditResult.EntryNotFound -> return Outcome.EntryGone
            is EditResult.Changed -> result.document
        }
        if (s.inRecycleBin) return if (edited === document) Outcome.Unchanged else Outcome.Edited(edited, entryId, SaveNotice.Saved)
        val group = withGroup(edited)
        val moved = EntryGroups.move(group?.document ?: edited, entryId, group?.groupId ?: s.groupId, at)
        return when {
            moved.document !== edited -> Outcome.Edited(moved.document, moved.entryId, savedIn)
            edited !== document -> Outcome.Edited(edited, entryId, SaveNotice.Saved)
            else -> Outcome.Unchanged
        }
    }

    // A verified save: the notice, the set-up report for the browser, then close.
    private fun finishSave() {
        pendingNotice?.let { saveNotices.trySend(it) }
        pendingSetUp?.let { setUps.trySend(it) }
        close()
    }

    // What Save does to the one-time code; null when the key field holds an invalid key.
    private fun otpChange(o: OtpEditorState): OtpChange? = when {
        o.removed -> OtpChange.Remove
        !o.keyOpen -> OtpChange.Keep
        else -> when (val input = OtpInput.parse(otpKey.text.toString())) {
            OtpInput.Blank -> OtpChange.Keep
            is OtpInput.Invalid -> null
            is OtpInput.Valid -> OtpChange.Set(input.setup.with(o.digits, o.periodSeconds ?: return null, o.algorithm))
        }
    }

    /** Closes the editor without saving; the password and key fields are wiped. */
    fun close() {
        generation++
        mutable.value = null
        pendingSetUp = null
        pendingNotice = null
        currentSpec = null
        password.clearText()
        clearOtpKey()
        clearGenerated()
        baseline = null
        baselinePassword.clear()
    }

    private fun change(block: EditorUiState.() -> EditorUiState) = mutable.update { it?.block() }

    private companion object {
        // Bidirectional formatting characters, which can make a crafted issuer read as another
        // name: the marks, the embeddings and overrides, and the isolates.
        val BIDI = setOf('\u061C', '\u200E', '\u200F') + ('\u202A'..'\u202E') + ('\u2066'..'\u2069')

        fun withoutBidi(text: String): String? = text.filterNot { it in BIDI }.trim().ifEmpty { null }
    }
}

/** A copy of a password that is overwritten with zeros when it is replaced or cleared. */
private class SecretCopy {
    private var chars = CharArray(0)

    val isEmpty: Boolean get() = chars.isEmpty()

    /** Holds [value] itself, without copying it. */
    fun take(value: CharArray) {
        clear()
        chars = value
    }

    fun set(text: CharSequence) = take(CharArray(text.length) { text[it] })

    fun duplicate() = SecretCopy().also { it.take(chars.copyOf()) }

    fun matches(text: CharSequence) = text.length == chars.size && chars.indices.all { text[it] == chars[it] }

    fun sameAs(other: SecretCopy) = chars.contentEquals(other.chars)

    fun reveal() = String(chars)

    fun clear() {
        chars.fill('\u0000')
        chars = CharArray(0)
    }
}
