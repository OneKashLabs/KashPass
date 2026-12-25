package org.onekash.kashpass.testing

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.onekash.kashpass.platform.ChooseResult
import org.onekash.kashpass.platform.RememberedVault
import org.onekash.kashpass.platform.RemoveResult
import org.onekash.kashpass.platform.VaultFiles
import org.onekash.kashpass.platform.full

/**
 * Shared fake of [VaultFiles]. [choose] lists the file as "picked.kdbx" and makes it current
 * unless [failChoose] or the list is full, after [gate] completes when set; a pick, [switchTo] or
 * [cancelPick] in the meantime supersedes it. [takeOffered] answers
 * [offeredWritable] and records the file in [taken]; [releaseOffered] records it in [released]
 * unless it is listed, whose grant the real one keeps. Names come from [names], else the last path
 * segment, after the file's entry in [nameGates] completes when there is one.
 */
class FakeVaultFiles : VaultFiles {
    private val list = MutableStateFlow<List<RememberedVault>>(emptyList())
    override val vaults: StateFlow<List<RememberedVault>> = list.asStateFlow()

    /** The current vault; setting it replaces it and leaves the [others]. */
    var vault: RememberedVault?
        get() = list.value.firstOrNull()
        set(value) {
            list.value = listOfNotNull(value) + others
        }

    /** The listed vaults that aren't current. */
    var others: List<RememberedVault>
        get() = list.value.drop(1)
        set(value) {
            list.value = listOfNotNull(vault) + value
        }

    /** What [remove] answers after [removeGate] completes, when set. */
    var removeResult = RemoveResult.Removed
    var removeGate: CompletableDeferred<Unit>? = null
    val removals = mutableListOf<String>()
    val opened = mutableListOf<String>()
    var pendingSaves = setOf<String>()

    var failChoose = false
    var gate: CompletableDeferred<Unit>? = null
    val chosen = mutableListOf<Uri>()

    /** What [takeOffered] answers. */
    var offeredWritable = false
    val taken = mutableListOf<Uri>()
    val released = mutableListOf<Uri>()
    val names = mutableMapOf<String, String>()
    val nameGates = mutableMapOf<String, CompletableDeferred<Unit>>()

    override fun current() = vault

    private var picks = 0

    override suspend fun choose(uri: Uri): ChooseResult {
        val pick = ++picks
        gate?.await()
        if (pick != picks) return ChooseResult.Superseded
        if (failChoose) return ChooseResult.Failed
        val known = list.value.firstOrNull { it.location == uri.toString() }
        if (known == null && full) return ChooseResult.Full
        chosen += uri
        makeCurrent(known ?: RememberedVault(uri.toString(), "picked.kdbx"))
        return ChooseResult.Chosen
    }

    private fun makeCurrent(v: RememberedVault) {
        list.value = listOf(v) + list.value.filter { it.location != v.location }
    }

    override fun cancelPick() {
        picks++
    }

    private var removing: String? = null

    override fun switchTo(location: String): Boolean {
        if (location == removing) return false
        makeCurrent(list.value.firstOrNull { it.location == location } ?: return false)
        picks++
        return true
    }

    override suspend fun remove(location: String): RemoveResult {
        removals += location
        if (location == vault?.location) return RemoveResult.Refused
        removing = location
        removeGate?.await()
        removing = null
        if (removeResult == RemoveResult.Removed) list.value = list.value.filter { it.location != location }
        return removeResult
    }

    override fun recordOpened(location: String) {
        opened += location
    }

    override fun savePending(location: String) = location in pendingSaves

    override suspend fun takeOffered(uri: Uri): Boolean {
        taken += uri
        return offeredWritable
    }

    override suspend fun releaseOffered(uri: Uri) {
        if (list.value.none { it.location == uri.toString() }) released += uri
    }

    override suspend fun displayName(uri: Uri): String {
        nameGates[uri.toString()]?.await()
        return names[uri.toString()] ?: uri.lastPathSegment.orEmpty()
    }
}
