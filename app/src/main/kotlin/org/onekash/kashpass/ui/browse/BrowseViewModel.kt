package org.onekash.kashpass.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.onekash.kashpass.vault.index.FieldValue
import kotlinx.coroutines.Job
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.onekash.kashpass.session.SaveCoordinator
import org.onekash.kashpass.session.SessionHolder
import org.onekash.kashpass.session.PendingDeletes
import kotlin.time.Duration
import org.onekash.kashpass.vault.storage.CryptoHandle
import org.onekash.kashpass.vault.storage.Confirmation
import org.onekash.kashpass.session.EnableResult
import org.onekash.kashpass.session.BiometricUnlock
import org.onekash.kashpass.vault.edit.DeleteKind
import org.onekash.kashpass.vault.edit.EntryDelete
import org.onekash.kashpass.vault.save.SaveResult
import org.onekash.kashpass.session.Unlocked
import org.onekash.kashpass.vault.backup.BackupInfo
import org.onekash.kashpass.vault.doc.ReadOnlyReason
import org.onekash.kashpass.vault.doc.Saveability
import org.onekash.kashpass.vault.header.KdfSettings
import org.onekash.kashpass.vault.index.VaultView
import org.onekash.kashpass.vault.index.AttachmentKind
import org.onekash.kashpass.vault.index.EntryAttachments
import org.onekash.kashpass.vault.index.EntryDetails
import org.onekash.kashpass.vault.index.EntryField
import org.onekash.kashpass.vault.index.EntryHistory
import org.onekash.kashpass.vault.index.EntryRow
import org.onekash.kashpass.vault.index.FieldKind
import org.onekash.kashpass.vault.index.MenuItem
import org.onekash.kashpass.vault.index.PreviousPassword
import org.onekash.kashpass.vault.otp.OtpReading
import org.onekash.kashpass.vault.index.SearchMatch
import org.onekash.kashpass.vault.index.SearchText
import org.onekash.kashpass.vault.index.VaultIndex
import org.onekash.kashpass.vault.open.VaultOpening

/** What the browser shows for the unlocked vault. */
data class BrowseUiState(
    /** The menu of views, with counts ([VaultIndex.menu]). */
    val menu: List<MenuItem>,
    val selectedView: VaultView,
    val query: String,
    /** True when [query] has text, so [rows] are matches from every view but the recycle bin. */
    val searching: Boolean,
    /** True for the full A to Z list (All, no query), which gets letter headers. */
    val letterHeaders: Boolean,
    /**
     * True when rows can come from more than one group (All, One-time codes, Expired, search), so
     * each names its group.
     */
    val groupInRows: Boolean,
    val rows: List<EntryRow>,
    /** True until the screen has given the search field focus once in this unlocked session. */
    val searchFocusPending: Boolean = false,
    /** Why each shown row matched, by row id; empty unless [searching]. */
    val matches: Map<String, SearchMatch> = emptyMap(),
    /** True when no entry exists outside the recycle bin. */
    val vaultEmpty: Boolean,
    /** The settings to warn about, or null when there is no banner. */
    val weakKdf: KdfSettings?,
    /** The entry in the details sheet, or null when the sheet is closed. */
    val openEntry: EntryDetails?,
    /**
     * The open entry's fields as the sheet shows and copies them, by field name, with `{REF:}`
     * references resolved; null while they are being resolved or when no entry is open.
     */
    val shownFields: Map<String, ShownField>? = null,
    /** The open entry's previous passwords, or null when it has none or they are not read yet. */
    val previous: PreviousPasswordsState? = null,
    /**
     * What each of the open entry's attachments holds, by name, or null while they are being
     * read, which starts after [shownFields] is set.
     */
    val attachments: Map<String, AttachmentKind>? = null,
    /** The attachment in the viewer, or null when the viewer is closed. */
    val openAttachment: OpenAttachment? = null,
    /** The field whose copy waits for the inline confirm, or null. */
    val copyConfirm: String? = null,
    /** True while the open entry's sheet shows the banner after a one-time code was set up. */
    val codeSetUpBanner: Boolean = false,
    /** Names of the open entry's protected fields that are shown in clear. */
    val revealed: Set<String>,
    /**
     * True when the open entry's current and next one-time codes are shown; they are hidden by
     * default and again when the sheet closes, another entry opens or the vault locks.
     */
    val codeRevealed: Boolean = false,
    /** True when the vault can be saved, so edit, add and delete controls show. */
    val canEdit: Boolean = false,
    /**
     * Why the vault is read-only, for the banner that can't be dismissed; null when it can be
     * saved.
     */
    val readOnly: ReadOnlyBanner? = null,
    /** The newest change seen in an earlier version, while this file is older; else null. */
    val olderThan: Instant? = null,
    /**
     * True while a saveable vault's bytes have data after their end block
     * ([org.onekash.kashpass.session.Unlocked.bytesAfterEnd]) and the user has not dismissed the
     * row about it.
     */
    val bytesAfterEnd: Boolean = false,
    /** True when the one-time offer of biometric unlock shows. */
    val biometricOffer: Boolean = false,
    /** Number of deletes Undo restores; the Undo snackbar shows while it is above 0. */
    val pendingDeletes: Int = 0,
    /** The time the state was built, for marking expired entries. */
    val now: Instant = Instant.EPOCH,
    /** True while the app reads, reopens or writes the file ([SaveCoordinator.working]). */
    val working: Boolean = false,
    /** True while Turn on from the offer card runs. */
    val enabling: Boolean = false,
) {
    /**
     * True when a warning banner shows above the list (read-only, older file, weak KDF, bytes after
     * the end); BrowseScreen draws one row for each. The biometric offer is not a warning.
     */
    val warningShown: Boolean
        get() = readOnly != null || olderThan != null || weakKdf != null || bytesAfterEnd
}

/**
 * A field of the open entry as shown: [value] with its references resolved, masked when the field
 * is ([EntryField.isProtected]) or when it inserts a password ([insertsPassword], which makes a
 * copy show a confirm first), and [keepsPlaceholders] when it holds a placeholder after resolution,
 * which KashPass shows as written.
 */
data class ShownField(val value: FieldValue, val insertsPassword: Boolean, val keepsPlaceholders: Boolean)

/**
 * The attachment [name] in the viewer: its whole [text] and the [blocks] the viewer shows
 * ([TextBlocks]), both null until it is read, and the [position] the viewer was scrolled to.
 * [toString] leaves the content out.
 */
class OpenAttachment(val name: String, val text: String? = null, val blocks: List<String>? = null, val position: ViewerPosition = ViewerPosition()) {

    /** True when [text] is over [MAX_COPY_CHARS], so it can't be copied. */
    val tooLongToCopy: Boolean get() = text != null && text.length > MAX_COPY_CHARS

    override fun toString() = "OpenAttachment(read=${text != null})"

    companion object {
        /**
         * The most characters copied: at most 200 KB of the 1 MB transaction buffer that a whole
         * process shares (developer.android.com/reference/android/os/TransactionTooLargeException),
         * in KashPass and in the app that pastes.
         */
        const val MAX_COPY_CHARS = 100_000
    }
}

/** Where the attachment viewer is scrolled to: the first [block] shown and the [offset] into it. */
class ViewerPosition {
    var block = 0
        private set
    var offset = 0
        private set

    fun set(block: Int, offset: Int) {
        this.block = block
        this.offset = offset
    }
}

/** What a copy tap did: copied, failed, or waiting for the inline confirm. */
enum class CopyOutcome { COPIED, FAILED, CONFIRM }

/** The read-only banner: [reason], and the backup shown when one is open instead of the file. */
data class ReadOnlyBanner(
    val reason: ReadOnlyReason,
    val backup: BackupInfo?,
)

/**
 * Drives the vault browser from [SessionHolder.current]. State lives only in memory (never in
 * saved instance state) and belongs to one unlock ([Unlocked.token]): [uiState] is null while
 * locked, and a new unlock, an opened backup and a closed one start from All with no query, no open
 * entry and nothing revealed. A save or reload within the unlock keeps the query, the chosen view
 * and the open entry, masked again with the new session's values, and an open attachment, read
 * again from the new session. SessionSwapTest pins it.
 */
class BrowseViewModel(
    private val sessions: SessionHolder,
    private val opener: VaultOpening,
    private val saves: SaveCoordinator? = null,
    private val clock: Clock = Clock.systemUTC(),
    /** Runs whole-document work (copy, delete, undo) off the main thread. */
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    private val biometric: BiometricUnlock? = null,
    private val copyToClipboard: (text: String) -> Boolean,
) : ViewModel() {

    // The unlock the offer card belongs to (by lock count and file), set once when it opens.
    private data class Offer(val location: String, val lockCount: Long)

    private val offer = MutableStateFlow<Offer?>(null)
    private val enabling = MutableStateFlow(false)
    private val biometricOn = MutableSharedFlow<String>(extraBufferCapacity = 2)

    /** The file name, once biometric unlock was turned on from the offer card. */
    val biometricTurnedOn: SharedFlow<String> = biometricOn.asSharedFlow()

    private val biometricFailure = MutableSharedFlow<Unit>(extraBufferCapacity = 2)

    /** Emits when the prompt passed but the phone couldn't store the key; the card stays. */
    val biometricFailed: SharedFlow<Unit> = biometricFailure.asSharedFlow()

    private val deleteEvents = MutableSharedFlow<DeleteEvent>(extraBufferCapacity = 4)

    /** Results of deletes, to show once. */
    val deletes: SharedFlow<DeleteEvent> = deleteEvents.asSharedFlow()

    private val noDeletes = MutableStateFlow(PendingDeletes(emptyList(), emptySet()))
    private val idle = MutableStateFlow(false)

    // The open entry's fields, by name, with their references resolved, and the passwords it had
    // before.
    private class Resolved(val fields: Map<String, ShownField>, val previous: List<PreviousPassword>)

    private data class Local(
        val owner: Unlocked?,
        val query: String = "",
        val view: VaultView = VaultView.All,
        val entryId: String? = null,
        // True when [view]'s group or [entryId] repeats a UUID in the owner's vault. Recorded when
        // chosen, since the owner's index can't be read once the next session is in place.
        val viewRepeats: Boolean = false,
        val entryRepeats: Boolean = false,
        val revealed: Set<String> = emptySet(),
        val codeRevealed: Boolean = false,
        // What the sheet shows of [entryId], once read; [withEntry] clears it with the entry.
        val shown: Resolved? = null,
        val previousOpen: Boolean = false,
        val previousRevealed: Set<Int> = emptySet(),
        // What the attachments of [entryId] hold, once read, and the one in the viewer.
        val attachments: Map<String, AttachmentKind>? = null,
        val viewer: OpenAttachment? = null,
        val copyConfirm: String? = null,
        // The entry whose sheet shows the banner after a one-time code was set up; never stored.
        val codeSetUp: String? = null,
        // The weak settings whose banner was dismissed; other weak settings show it again.
        val dismissedKdf: KdfSettings? = null,
        // Bumped to rebuild the state after Unlocked.searchFocusGiven, olderThan or
        // bytesAfterEndDismissed changes.
        val focusRevision: Int = 0,
    ) {
        // Opens [id] in the sheet (null closes it) with nothing revealed, resolved or confirming,
        // no attachment open and no set-up banner.
        fun withEntry(id: String?, repeats: Boolean = false) = copy(entryId = id, entryRepeats = repeats, revealed = emptySet(), codeRevealed = false, shown = null, previousOpen = false, previousRevealed = emptySet(), attachments = null, viewer = null, copyConfirm = null, codeSetUp = null)
    }

    private val local = MutableStateFlow(Local(owner = null))

    // Eagerly, not WhileSubscribed: the browser leaves composition on lock, and its state must
    // turn null at once instead of keeping the last rows.
    val uiState: StateFlow<BrowseUiState?> = combine(
        sessions.current,
        local,
        // Paired, since combine's typed overloads take five flows at most; canEdit reads busy only.
        combine(saves?.busy ?: idle, saves?.working ?: idle, ::Pair),
        combine(offer, enabling, ::Pair),
        saves?.pendingDeletes ?: noDeletes,
    ) { u, l, (saving, working), (o, enablingNow), pending ->
        build(u, l, saving, pending)?.copy(
            biometricOffer = o != null && u != null && o.location == u.location && o.lockCount == sessions.lockCount && u.backup == null,
            working = working,
            enabling = enablingNow,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        build(sessions.current.value, local.value, saves?.busy?.value == true, saves?.pendingDeletes?.value ?: noDeletes.value)
            ?.copy(working = saves?.working?.value == true),
    )

    init {
        // The offer is set when a file session opens and stays for that unlock, so the card
        // doesn't vanish when it is first shown or when a save swaps the session.
        viewModelScope.launch {
            sessions.current.collect { u ->
                val o = offer.value
                if (u == null) {
                    offer.value = null
                } else if (o == null || o.lockCount != sessions.lockCount || o.location != u.location) {
                    offer.value = if (biometric?.offerVisible(u) == true) Offer(u.location, sessions.lockCount) else null
                }
            }
        }
        // Drop everything built from the old session: all of it at a lock, else what [forSession]
        // doesn't keep, which is written back here and the open entry resolved again.
        viewModelScope.launch {
            sessions.current.collect { u ->
                if (local.value.owner !== u) stopReading()
                if (matchesKey?.first !== u) {
                    matchesKey = null
                    matchesValue = emptyMap()
                }
                if (u == null) {
                    local.value = Local(owner = null)
                } else {
                    change { this }
                    local.value.let { l -> if (l.entryId != null && l.shown == null) resolve(l.entryId) }
                }
            }
        }
    }

    fun setQuery(query: String) = change { copy(query = query) }

    fun selectView(view: VaultView) = change { index ->
        copy(view = view, viewRepeats = view is VaultView.Group && index.repeatsGroup(view.id))
    }

    private var resolving: Job? = null

    /**
     * Opens [id] in the sheet, and resolves its fields and reads its previous passwords on
     * [compute] once per opening; reveal and state rebuilds reuse the result. Its attachments are
     * read after that, so fields show and copy without waiting for them.
     */
    fun openEntry(id: String) {
        change { index -> withEntry(id, index.repeatsEntry(id)) }
        resolve(id)
    }

    private fun resolve(id: String) {
        val unlocked = sessions.current.value ?: return
        stopReading()
        if (!unlocked.session.isOpen) return
        val details = unlocked.session.index.details(id) ?: return
        val refs = unlocked.session.refs
        val document = unlocked.session.opened.document
        resolving = viewModelScope.launch {
            val resolved = withContext(compute) {
                val fields = details.fields.associate { field ->
                    // The one-time code key is read as stored, as KeePass 2 reads it.
                    if (field.kind == FieldKind.OTP_KEY) return@associate field.name to ShownField(field.value, insertsPassword = false, keepsPlaceholders = false)
                    val value = refs.resolve(field.value, details.customNames)
                    field.name to ShownField(value.value, value.insertsPassword, value.keepsPlaceholders)
                }
                Resolved(fields, EntryHistory.previousPasswords(document, id))
            }
            if (sessions.current.value !== unlocked) return@launch
            change { if (entryId == id && shown == null) copy(shown = resolved) else this }
            val kinds = if (details.attachmentNames.isEmpty()) emptyMap() else withContext(compute) { EntryAttachments.kinds(document, id) { ensureActive() } }
            if (sessions.current.value !== unlocked) return@launch
            change {
                if (entryId == id) copy(attachments = kinds, viewer = viewer?.takeIf { kinds[it.name] == AttachmentKind.TEXT }) else this
            }
            // The viewer stayed open over a session swap, which dropped its text.
            local.value.viewer?.let { if (it.text == null) readAttachment(it) }
        }
    }

    private var reading: Job? = null

    /** Opens the open entry's attachment [name] in the viewer, when it is text. */
    fun openAttachment(name: String) {
        val viewer = OpenAttachment(name)
        change { if (attachments?.get(name) == AttachmentKind.TEXT) copy(viewer = viewer) else this }
        if (local.value.viewer === viewer) readAttachment(viewer)
    }

    // Reads the text for [viewer] on [compute]. The result is dropped when another viewer, or
    // none, is in place by then: closing, reopening and a session swap each replace the object.
    private fun readAttachment(viewer: OpenAttachment) {
        val unlocked = sessions.current.value?.takeIf { it.session.isOpen } ?: return
        val id = local.value.entryId ?: return
        val document = unlocked.session.opened.document
        reading?.cancel()
        reading = viewModelScope.launch {
            val read = withContext(compute) {
                EntryAttachments.text(document, id, viewer.name)?.let { OpenAttachment(viewer.name, it, TextBlocks.of(it), viewer.position) }
            }
            change { if (this.viewer === viewer) copy(viewer = read) else this }
        }
    }

    /** Closes the viewer; the entry stays open. */
    fun closeAttachment() {
        reading?.cancel()
        change { copy(viewer = null) }
    }

    /**
     * Copies the whole text of the attachment in the viewer (marked sensitive, cleared later);
     * returns false when nothing was copied: it is not read yet, is too long
     * ([OpenAttachment.tooLongToCopy]) or the system refused it.
     */
    fun copyAttachment(): Boolean {
        val unlocked = sessions.current.value ?: return false
        val viewer = local.value.forSession(unlocked).viewer ?: return false
        if (viewer.tooLongToCopy) return false
        return copyToClipboard(viewer.text ?: return false)
    }

    // Stops reading what the open entry's sheet and the viewer show.
    private fun stopReading() {
        resolving?.cancel()
        reading?.cancel()
    }

    fun closeEntry() {
        stopReading()
        change { withEntry(null) }
    }

    /**
     * Opens [id]'s sheet with the banner that asks for a code on the site, after a save that set
     * up its one-time code.
     */
    fun showCodeSetUp(id: String) {
        openEntry(id)
        change { if (entryId == id) copy(codeSetUp = id) else this }
    }

    /** Hides the set-up banner; it is not stored. */
    fun dismissCodeSetUp() = change { copy(codeSetUp = null) }

    /**
     * Opens the only result of the current search, read from the index at call time (the query
     * as typed) without the rows a staged delete hides; does nothing with no query or with zero or
     * more than one result.
     */
    fun openSingleResult() {
        val unlocked = sessions.current.value ?: return
        if (!unlocked.session.isOpen) return
        val l = local.value.forSession(unlocked)
        if (l.query.isBlank()) return
        val only = unlocked.session.index.rows(l.view, l.query).singleOrNull { it.id !in hidden() } ?: return
        openEntry(only.id)
    }

    /** Records that the search field got its focus for this unlocked session. */
    fun consumeSearchFocus() {
        val unlocked = sessions.current.value ?: return
        unlocked.searchFocusGiven = true
        change { copy(focusRevision = focusRevision + 1) }
    }

    // Match reasons depend only on the session, view and query; other changes (reveal, open,
    // close) reuse them instead of re-snippeting every result. They include rows a staged delete
    // hides, which Undo brings back.
    private var matchesKey: Triple<Unlocked, VaultView, String>? = null
    private var matchesValue: Map<String, SearchMatch> = emptyMap()

    /** True while search results built from the vault are cached; false after a lock. */
    internal val holdsSearchMatches: Boolean get() = matchesKey != null

    private fun matchesFor(unlocked: Unlocked, view: VaultView, query: String): Map<String, SearchMatch> {
        val key = Triple(unlocked, view, query)
        if (key != matchesKey) {
            val index = unlocked.session.index
            matchesValue = index.rows(view, query).mapNotNull { row -> index.matchFor(row.id, query)?.let { row.id to it } }.toMap()
            matchesKey = key
        }
        return matchesValue
    }

    /** Shows or hides the open entry's current and next one-time codes together. */
    fun toggleCodeReveal() = change { copy(codeRevealed = !codeRevealed) }

    fun toggleReveal(fieldName: String) = change {
        copy(revealed = if (fieldName in revealed) revealed - fieldName else revealed + fieldName)
    }

    // The open entry's shown [field], once resolved.
    private fun shownField(field: EntryField): ShownField? {
        val unlocked = sessions.current.value ?: return null
        val l = local.value.forSession(unlocked)
        return l.shown?.fields?.get(field.name)
    }

    /** Shows or hides the open entry's previous passwords; hiding masks each again. */
    fun togglePrevious() = change { copy(previousOpen = !previousOpen, previousRevealed = emptySet()) }

    /** Shows or masks the previous password at [index]. */
    fun togglePreviousReveal(index: Int) = change {
        copy(previousRevealed = if (index in previousRevealed) previousRevealed - index else previousRevealed + index)
    }

    /**
     * Copies the open entry's previous password at [index] (marked sensitive, cleared later);
     * returns false when nothing was copied.
     */
    fun copyPrevious(index: Int): Boolean {
        val unlocked = sessions.current.value ?: return false
        val l = local.value.forSession(unlocked)
        val item = l.shown?.previous?.getOrNull(index) ?: return false
        return copyToClipboard(item.password.reveal())
    }

    /**
     * Copies [field]'s shown value (marked sensitive, cleared later). A value that inserts another
     * entry's password waits for [confirmCopy] instead; nothing is copied before the entry is
     * resolved.
     */
    fun copy(field: EntryField): CopyOutcome {
        val shown = shownField(field) ?: return CopyOutcome.FAILED
        if (shown.insertsPassword) {
            change { copy(copyConfirm = field.name) }
            return CopyOutcome.CONFIRM
        }
        return if (copyToClipboard(shown.value.reveal())) CopyOutcome.COPIED else CopyOutcome.FAILED
    }

    /** Copies [field] after its inline confirm; returns false if nothing was copied. */
    fun confirmCopy(field: EntryField): Boolean {
        val unlocked = sessions.current.value ?: return false
        if (local.value.forSession(unlocked).copyConfirm != field.name) return false
        val shown = shownField(field) ?: return false
        change { copy(copyConfirm = null) }
        return copyToClipboard(shown.value.reveal())
    }

    /**
     * Copies [code], the one-time code the open entry's code row showed at the tap (marked
     * sensitive, cleared later). Copies nothing unless [code] is that entry's code for the current
     * or the previous period, so a tap at a period boundary copies what was on screen.
     */
    fun copyCode(code: String): Boolean {
        val unlocked = sessions.current.value ?: return false
        if (!unlocked.session.isOpen) return false
        val id = local.value.forSession(unlocked).entryId ?: return false
        val spec = (unlocked.session.index.details(id)?.oneTimeCode as? OtpReading.Code)?.spec ?: return false
        val now = Math.floorDiv(clock.millis(), 1000L)
        if (code != spec.code(now) && code != spec.code(now - spec.period)) return false
        return copyToClipboard(code)
    }

    /** Closes the inline confirm without copying. */
    fun cancelCopy() = change { copy(copyConfirm = null) }

    /**
     * Hides the weak-settings banner at once and, through the opener, for later unlocks; for a
     * session-only file only for this session, since nothing is stored for it.
     */
    fun dismissWeakWarning() {
        val unlocked = sessions.current.value ?: return
        change { copy(dismissedKdf = unlocked.kdf) }
        if (unlocked.sessionOnly) return
        viewModelScope.launch { opener.dismissWeakWarning(unlocked.location, unlocked.kdf) }
    }

    /** Returns how [id] is deleted: to the recycle bin (undoable) or for good (confirm first). */
    fun deleteKind(id: String): DeleteKind? {
        val unlocked = sessions.current.value ?: return null
        return EntryDelete.kindOf(unlocked.session.opened.document, id)
    }

    /**
     * Moves [id] to the recycle bin after an undo [window], writing nothing until then
     * ([SaveCoordinator.stageDelete]); its row hides at once. Ignored for a permanent delete,
     * which goes through [deletePermanently] after the row's confirm.
     */
    fun delete(id: String, window: Duration) {
        val coordinator = saves ?: return
        if (local.value.entryId == id) closeEntry()
        coordinator.stageDelete(id, window)
    }

    /** Restores every staged delete; nothing is written. */
    fun undoDeletes() {
        saves?.undoStaged()
    }

    /** Deletes [id] permanently and saves at once; staged deletes go into the same save. */
    fun deletePermanently(id: String) {
        val coordinator = saves ?: return
        if (local.value.entryId == id) closeEntry()
        viewModelScope.launch {
            // Built after a running commit ends, from the session it leaves, so the two saves can't
            // conflict; staged deletes go into this save.
            coordinator.awaitCommit()
            val unlocked = sessions.current.value ?: return@launch
            val deleted = withContext(compute) { EntryDelete.delete(unlocked.session.opened.document, id, clock.instant()) } ?: return@launch
            val result = coordinator.save(deleted.document, basedOn = unlocked).await() ?: return@launch
            deleteEvents.emit(if (result is SaveResult.Saved) DeleteEvent.Deleted else DeleteEvent.NotSaved)
        }
    }

    /** Closes the open entry and searches for [tag] ([SearchText.tagQuery]). */
    fun searchTag(tag: String) {
        stopReading()
        change { withEntry(null).copy(query = SearchText.tagQuery(tag)) }
    }

    /** Records that the offer card was shown, so it isn't offered again for this file. */
    fun offerShown() {
        offer.value?.let { biometric?.markOfferShown(it.location) }
    }

    /** Hides the offer card ("Not now"); [offerShown] already recorded it. */
    fun dismissOffer() {
        offer.value = null
    }

    /** Runs "Turn on" on the offer card: seals the key after [confirm]; Cancel leaves the card. */
    fun enableBiometric(confirm: suspend (CryptoHandle) -> Confirmation, fileName: String) {
        val unlock = biometric ?: return
        val unlocked = sessions.current.value ?: return
        // A second tap before the card disables its buttons is ignored.
        if (enabling.value) return
        enabling.value = true
        viewModelScope.launch {
            try {
                when (unlock.enable(unlocked, confirm)) {
                    EnableResult.Enabled -> {
                        offer.value = null
                        biometricOn.tryEmit(fileName)
                    }
                    EnableResult.Failed -> biometricFailure.tryEmit(Unit)
                    // A cancelled or interrupted prompt (NotEnabled) and Busy leave the card,
                    // with no message.
                    is EnableResult.NotEnabled, EnableResult.Busy -> Unit
                }
            } finally {
                enabling.value = false
            }
        }
    }

    /** Hides the row about data after the end of the file for the rest of this unlock. */
    fun dismissBytesAfterEnd() {
        val unlocked = sessions.current.value ?: return
        unlocked.bytesAfterEndDismissed = true
        change { copy(focusRevision = focusRevision + 1) }
    }

    /** Accepts a file older than a version seen before ("Use this version"). */
    fun acceptOlderFile() {
        val coordinator = saves ?: return
        viewModelScope.launch {
            coordinator.acceptOlderFile()
            change { copy(focusRevision = focusRevision + 1) }
        }
    }

    /** Leaves the open backup and opens the file again. */
    fun closeBackup() {
        val coordinator = saves ?: return
        viewModelScope.launch { coordinator.closeBackup() }
    }

    /**
     * Returns the group a new entry goes into: the chosen group's, else null (top). With no entries
     * the title doesn't show the chosen group, so it is the top then too.
     */
    fun addTarget(): String? {
        val unlocked = sessions.current.value ?: return null
        val l = local.value.forSession(unlocked)
        return (l.view as? VaultView.Group)?.id?.takeIf { l.query.isBlank() && !unlocked.session.index.isEmptyWithout(hidden()) }
    }

    /** Returns the ids of the entries that staged deletes hide. */
    private fun hidden(): Set<String> = saves?.pendingDeletes?.value?.hidden.orEmpty()

    /** True when no entry is left outside the recycle bin once [hidden] are gone. */
    private fun VaultIndex.isEmptyWithout(hidden: Set<String>): Boolean =
        isEmpty || hidden.isNotEmpty() && rows(VaultView.All, "").all { it.id in hidden }

    private fun change(block: Local.(VaultIndex) -> Local) {
        val unlocked = sessions.current.value?.takeIf { it.session.isOpen } ?: return
        local.update { current -> current.forSession(unlocked).block(unlocked.session.index) }
    }

    /**
     * Returns the state as it applies to [unlocked]: itself for its owner, a fresh one for another
     * unlock ([Unlocked.token]). For the next session of the same unlock it keeps the query, and
     * the chosen group and open entry when the new vault has them (by id, unless the id repeats a
     * UUID in either vault). An open attachment stays open by name, without its text. Resolved
     * values, revealed fields and codes and a waiting confirm go.
     */
    private fun Local.forSession(unlocked: Unlocked): Local {
        if (owner === unlocked) return this
        if (owner?.token !== unlocked.token) return Local(owner = unlocked)
        val index = unlocked.session.index
        val id = entryId?.takeIf { !entryRepeats && !index.repeatsEntry(it) && index.details(it) != null }
        val kept = when (view) {
            is VaultView.Group -> index.group(view.id).takeIf { !viewRepeats && !index.repeatsGroup(view.id) } ?: VaultView.All
            else -> view
        }
        return withEntry(id).copy(owner = unlocked, view = kept, viewRepeats = false, codeSetUp = codeSetUp?.takeIf { it == id }, viewer = viewer?.takeIf { id != null }?.let { OpenAttachment(it.name) })
    }

    private fun build(unlocked: Unlocked?, stored: Local, saving: Boolean, pending: PendingDeletes): BrowseUiState? {
        if (unlocked == null || !unlocked.session.isOpen) return null
        val l = stored.forSession(unlocked)
        val index = unlocked.session.index
        val hidden = pending.hidden
        val now = clock.instant()
        val rows = index.rows(l.view, l.query, now).filter { it.id !in hidden }
        val searching = l.query.isNotBlank()
        return BrowseUiState(
            menu = index.menu(now, hidden, l.view),
            selectedView = l.view,
            query = l.query,
            searching = searching,
            letterHeaders = !searching && l.view == VaultView.All,
            groupInRows = searching || l.view is VaultView.All || l.view is VaultView.OneTimeCodes || l.view is VaultView.Expired,
            rows = rows,
            matches = if (searching) matchesFor(unlocked, l.view, l.query) else emptyMap(),
            vaultEmpty = index.isEmptyWithout(hidden),
            weakKdf = unlocked.kdf.takeIf { unlocked.showWeakWarning && it != l.dismissedKdf },
            openEntry = l.entryId?.takeIf { it !in hidden }?.let(index::details),
            shownFields = l.shown?.fields,
            previous = l.shown?.previous?.takeIf { it.isNotEmpty() }?.let { PreviousPasswordsState(it, l.previousOpen, l.previousRevealed) },
            attachments = l.attachments,
            openAttachment = l.viewer,
            copyConfirm = l.copyConfirm,
            codeSetUpBanner = l.codeSetUp != null && l.codeSetUp == l.entryId,
            revealed = l.revealed,
            codeRevealed = l.codeRevealed,
            searchFocusPending = !unlocked.searchFocusGiven,
            // While a save runs nothing else changes the vault: a change made then would be built
            // from a document the running save is about to replace.
            canEdit = unlocked.session.saveability == Saveability.Saveable && !saving,
            readOnly = (unlocked.session.saveability as? Saveability.ReadOnly)?.let { ReadOnlyBanner(it.reason, unlocked.backup) },
            olderThan = unlocked.olderThan.takeIf { unlocked.backup == null },
            bytesAfterEnd = unlocked.bytesAfterEnd && !unlocked.bytesAfterEndDismissed && unlocked.session.saveability == Saveability.Saveable,
            pendingDeletes = pending.count,
            now = now,
        )
    }
}

/** A delete result to show once. */
enum class DeleteEvent { Deleted, NotSaved }
