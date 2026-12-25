package org.onekash.kashpass.ui.components

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.text.Normalizer
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.onekash.kashpass.platform.MAX_VAULTS
import org.onekash.kashpass.platform.RememberedVault
import org.onekash.kashpass.platform.RemoveResult
import org.onekash.kashpass.platform.VaultFiles
import org.onekash.kashpass.platform.full

/**
 * What the vault sheet shows. [removing] turns every row off, and [waiting] is set while that
 * removal waits for a save to finish; [full] turns Open another vault off until a vault is
 * removed ([MAX_VAULTS]).
 */
data class VaultSheetState(
    val open: Boolean = false,
    val rows: List<VaultSheetRow> = emptyList(),
    val full: Boolean = false,
    val removing: Boolean = false,
    val waiting: Boolean = false,
)

/**
 * One vault in the sheet. [selected] marks the vault on screen; [removable] is false for the
 * current vault. [lastOpened] is set only for vaults whose names look the same.
 * [question] is set while the row asks before a removal.
 */
data class VaultSheetRow(
    val location: String,
    val name: String,
    val selected: Boolean,
    val removable: Boolean,
    val lastOpened: LastOpened?,
    val question: Question?,
)

/** When a vault was last unlocked; [time] is null when no unlock is recorded. */
data class LastOpened(val time: Instant?)

/**
 * Asks before removing a vault. [unverified] when its last save may not have finished, [failed]
 * after a removal that couldn't delete every backup.
 */
data class Question(val unverified: Boolean, val failed: Boolean)

/**
 * Holds the vault sheet of the lock screen and Settings: the listed vaults, the question before a
 * removal, and the removal, which goes on when the sheet closes. [saving] is true while a save
 * runs; a removal waits for it, so a cancelled save's last write to the state lands before the
 * vault's state is deleted.
 */
class VaultSheetViewModel(private val files: VaultFiles, private val saving: StateFlow<Boolean>) : ViewModel() {

    private data class Shown(
        val open: Boolean = false,
        val noneMarked: Boolean = false,
        val asking: String? = null,
        val unverified: Boolean = false,
        val failed: Boolean = false,
        val removing: Boolean = false,
    )

    private val shown = MutableStateFlow(Shown())

    val state: StateFlow<VaultSheetState> = combine(files.vaults, shown, saving, ::stateOf)
        .stateIn(viewModelScope, SharingStarted.Eagerly, stateOf(files.vaults.value, shown.value, saving.value))

    private fun stateOf(vaults: List<RememberedVault>, shown: Shown, saving: Boolean): VaultSheetState {
        val names = vaults.groupingBy { it.displayName.folded() }.eachCount()
        val rows = vaults.mapIndexed { i, vault ->
            VaultSheetRow(
                location = vault.location,
                name = vault.displayName,
                selected = i == 0 && !shown.noneMarked,
                removable = i > 0,
                lastOpened = LastOpened(vault.openedAt).takeIf { names.getValue(vault.displayName.folded()) > 1 },
                question = Question(shown.unverified, shown.failed).takeIf { i > 0 && vault.location == shown.asking },
            )
        }
        return VaultSheetState(shown.open, rows, vaults.full, shown.removing, waiting = shown.removing && saving)
    }

    // Equal for names that differ only in case or in how Unicode writes the same character.
    private fun String.folded() = Normalizer.normalize(this, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    /**
     * Opens the sheet. With [noneMarked], for a file on screen that isn't listed or one that waits
     * for its provider, no vault is marked, so each one, the current one included, can be
     * switched to. The row of a vault being removed, or whose removal failed while the sheet was
     * closed, shows its question again.
     */
    fun open(noneMarked: Boolean = false) = shown.update {
        if (it.removing || (it.failed && !it.open)) it.copy(open = true, noneMarked = noneMarked) else Shown(open = true, noneMarked = noneMarked)
    }

    /** Closes the sheet and forgets its question, unless a removal runs. */
    fun close() = shown.update { if (it.removing) it.copy(open = false) else Shown() }

    /**
     * Closes the sheet for a tap on the vault at [location]. Returns true when the caller switches
     * to it: false for the marked vault, for a second tap and while a removal runs.
     */
    fun take(location: String): Boolean {
        val now = shown.value
        if (!now.open || now.removing) return false
        close()
        return now.noneMarked || location != files.current()?.location
    }

    /** Closes the sheet for a tap on Open another vault; true when the caller opens the picker. */
    fun takeOpenAnother(): Boolean {
        val now = shown.value
        if (!now.open || now.removing || files.full) return false
        close()
        return true
    }

    /** Asks in the row of the vault at [location] before removing it. */
    fun ask(location: String) {
        if (shown.value.removing || location == files.current()?.location) return
        val unverified = files.savePending(location)
        shown.update { it.copy(asking = location, unverified = unverified, failed = false) }
    }

    /** Takes the question back; does nothing once the removal runs. */
    fun cancel() = shown.update { if (it.removing) it else it.copy(asking = null, failed = false) }

    /** Removes the vault asked about ([VaultFiles.remove]). A second tap does nothing. */
    fun remove() {
        val location = shown.value.asking ?: return
        if (shown.value.removing) return
        shown.update { it.copy(removing = true, failed = false) }
        viewModelScope.launch {
            saving.first { !it }
            val result = files.remove(location)
            shown.update {
                when {
                    result == RemoveResult.Failed -> it.copy(removing = false, failed = true)
                    // One vault needs no sheet.
                    files.vaults.value.size < 2 -> Shown()
                    else -> it.copy(removing = false, asking = null)
                }
            }
        }
    }
}
