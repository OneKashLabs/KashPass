package org.onekash.kashpass.platform

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.provider.OpenableColumns
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.onekash.kashpass.vault.backup.BackupStore
import org.onekash.kashpass.vault.backup.SaveMarkerStore
import org.onekash.kashpass.vault.storage.UnlockKeyStore

/** Persistable URI grants, separated from the resolver so a failing grant can be tested. */
interface UriGrants {
    /** Takes a persistable grant with [flags]; throws SecurityException when refused. */
    fun take(uri: Uri, flags: Int)

    /** Releases the grant [take] took with the same [flags]. */
    fun release(uri: Uri, flags: Int)

    /** Returns every persisted grant KashPass holds, each with its [READ] or [READ_WRITE] flags. */
    fun persisted(): List<Pair<Uri, Int>>

    companion object {
        /** Read only: key files, and a vault whose provider refuses a write grant. */
        const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION

        /** Write only, for releasing the write half of a [READ_WRITE] grant. */
        const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** Read and write: the vault file, so saving needs no second pick. */
        const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

/** [UriGrants] over the content resolver. */
class ResolverUriGrants(private val resolver: ContentResolver) : UriGrants {
    override fun take(uri: Uri, flags: Int) = resolver.takePersistableUriPermission(uri, flags)
    override fun release(uri: Uri, flags: Int) = try {
        resolver.releasePersistableUriPermission(uri, flags)
    } catch (e: SecurityException) {
        // Already gone (file deleted or grant revoked); nothing left to release.
    }

    override fun persisted(): List<Pair<Uri, Int>> = resolver.persistedUriPermissions.map { permission ->
        val read = if (permission.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0
        val write = if (permission.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
        permission.uri to (read or write)
    }
}

/** Returns [nameOf]'s name for [uri], or the URI's last path segment when it gives none. */
internal suspend fun nameOrSegment(uri: Uri, nameOf: suspend (Uri) -> String?): String =
    nameOf(uri)?.let(::shownName)?.ifEmpty { null } ?: shownName(uri.lastPathSegment.orEmpty())

/** Outcome of [VaultFiles.choose]. */
enum class ChooseResult {
    Chosen,

    /** The provider refused the grant, or the location holds a line feed; nothing changed. */
    Failed,

    /** [MAX_VAULTS] are listed and the file isn't one of them; nothing changed. */
    Full,

    /** A later pick, a switch or [VaultFiles.cancelPick] came first; nothing changed. */
    Superseded,
}

/** Outcome of [VaultFiles.remove]. */
enum class RemoveResult {
    Removed,

    /** A backup couldn't be deleted; the vault stays listed and can be removed again. */
    Failed,

    /** The vault is current or isn't listed; nothing changed. */
    Refused,
}

/** How many vaults KashPass lists. The user removes one to open another; none goes by itself. */
const val MAX_VAULTS = 3

/** True when no file can be added to the list until a vault is removed. */
val List<RememberedVault>.full: Boolean get() = size >= MAX_VAULTS

/** True while [VaultFiles.vaults] is full. */
val VaultFiles.full: Boolean get() = vaults.value.full

/** Remembers the vault files for the lock screen and Settings. */
interface VaultFiles {
    /**
     * The listed vaults: the current one first, then the others, the one last current first.
     * Empty before the first pick.
     */
    val vaults: StateFlow<List<RememberedVault>>

    /** Returns the current vault, the one the lock screen opens, or null before the first pick. */
    fun current(): RememberedVault?

    /**
     * Makes [uri] the current vault, adding it to the list; see [VaultFileAccess.choose].
     * Main-safe.
     */
    suspend fun choose(uri: Uri): ChooseResult

    /** Drops a [choose] that hasn't changed the list yet. Never waits for a provider. */
    fun cancelPick()

    /**
     * Makes the listed vault at [location] current and changes nothing else of it: its KDF baseline
     * stays, so a file replaced by a weaker one is still refused. Returns false, with nothing
     * changed, when it isn't listed or is being removed. Never waits for a provider.
     */
    fun switchTo(location: String): Boolean

    /** Removes a vault from KashPass, never its file; see [VaultFileAccess.remove]. Main-safe. */
    suspend fun remove(location: String): RemoveResult

    /** Records that the listed vault at [location] was unlocked now. */
    fun recordOpened(location: String)

    /** Returns true while the last save to [location] is unverified. */
    fun savePending(location: String): Boolean

    /**
     * Takes a persistable read and write grant for [uri], a file another app handed over;
     * returns false when the provider refuses it. Main-safe.
     */
    suspend fun takeOffered(uri: Uri): Boolean

    /**
     * Releases the grant [takeOffered] took for [uri] once the offer is dropped, unless [uri] is
     * a listed vault or its key file. Main-safe.
     */
    suspend fun releaseOffered(uri: Uri)

    /** Returns the provider's name for [uri], or its last path segment. Main-safe. */
    suspend fun displayName(uri: Uri): String
}

/**
 * Remembers up to [MAX_VAULTS] vault files the user picked. Choosing a file, a listed one
 * included, resets that file's KDF baseline and weak-warning dismissal: re-picking is how the user
 * accepts settings that were refused as a downgrade. The other vaults keep their grant, stored
 * biometric key, key file and state until the user removes them ([remove]). A file whose provider
 * refuses a write grant is remembered read-only ([RememberedVault.readOnly]).
 */
class VaultFileAccess(
    private val grants: UriGrants,
    private val store: PrefsVaultStateStore,
    private val io: CoroutineDispatcher,
    private val unlockKeys: UnlockKeyStore,
    private val backups: BackupStore,
    private val markers: SaveMarkerStore,
    private val now: () -> Instant = Instant::now,
    private val nameOf: suspend (Uri) -> String?,
) : VaultFiles {

    override val vaults: StateFlow<List<RememberedVault>> get() = store.vaultList

    // Guards [removing] and [picks] against a switch. [switchTo] runs on the main thread, so it is
    // held for this store and the system's grant calls, never while a provider is asked.
    private val switching = Any()

    private var removing: String? = null

    // Bumped by each pick, switch and [cancelPick]; a pick applies only while its number is last.
    private var picks = 0

    override fun current(): RememberedVault? = store.vault()

    /**
     * Makes [uri] the current vault. An unlisted file is refused while the list is full, before
     * any grant is taken. The grant is read and write, or read alone when the provider refuses
     * writing; when both are refused nothing changes. The provider (another app) is asked for the
     * name on [io] and before the lock, so a slow one holds up no other pick; the picker's own
     * grant covers the question. A later pick or switch in the meantime wins
     * ([ChooseResult.Superseded]). Waits for a removal that is running.
     */
    override suspend fun choose(uri: Uri): ChooseResult {
        val pick = synchronized(switching) { ++picks }
        val location = uri.toString()
        // The stored list can't hold a location with a line feed.
        if ('\n' in location) return ChooseResult.Failed
        return withContext(io) {
            val name = nameOrSegment(uri, nameOf)
            store.grantChanges.withLock { synchronized(switching) { if (pick == picks) add(uri, name) else ChooseResult.Superseded } }
        }
    }

    private fun add(uri: Uri, name: String): ChooseResult {
        val location = uri.toString()
        val listed = store.vaults()
        if (listed.full && listed.none { it.location == location }) return ChooseResult.Full
        val flags = takeGrant(uri) ?: return ChooseResult.Failed
        store.clear(location)
        store.saveVault(location, name, readOnly = flags == UriGrants.READ)
        return ChooseResult.Chosen
    }

    override fun cancelPick() {
        synchronized(switching) { picks++ }
    }

    override fun switchTo(location: String): Boolean = synchronized(switching) {
        (removing != location && store.select(location)).also { if (it) picks++ }
    }

    /**
     * Removes the listed vault at [location] from KashPass: its backups, stored biometric key,
     * save marker, remembered state and place in the list, then its grants. The vault file and the
     * key file are never touched. The current vault is refused. The place in the list goes after
     * the backups, so a removal the process doesn't finish leaves the vault listed, to remove
     * again. A grant another listed vault uses stays.
     */
    override suspend fun remove(location: String): RemoveResult = withContext(io) {
        store.grantChanges.withLock {
            val vault = synchronized(switching) {
                store.vaults().drop(1).firstOrNull { it.location == location }?.also { removing = location }
            } ?: return@withContext RemoveResult.Refused
            try {
                if (!backups.deleteAll(location)) return@withContext RemoveResult.Failed
                unlockKeys.delete(location)
                markers.clear(location)
                val keyFile = store.keyFile(location)
                // A vault that can be listed again after a restart keeps its grants; if it isn't,
                // the start releases them ([releaseUnusedGrants]).
                if (store.forget(location)) releaseGrants(vault, keyFile)
                RemoveResult.Removed
            } finally {
                synchronized(switching) { removing = null }
            }
        }
    }

    private fun releaseGrants(vault: RememberedVault, keyFile: RememberedKeyFile?) {
        val used = store.usedLocations()
        val uri = vault.location.toUri()
        when {
            vault.location !in used -> grants.release(uri, if (vault.readOnly) UriGrants.READ else UriGrants.READ_WRITE)
            // It is another vault's key file, which needs reading only.
            !vault.readOnly -> grants.release(uri, UriGrants.WRITE)
        }
        if (keyFile != null && keyFile.location !in used) grants.release(keyFile.location.toUri(), UriGrants.READ)
    }

    override fun recordOpened(location: String) = store.recordOpened(location, now())

    override fun savePending(location: String): Boolean = markers.get(location) != null

    // The flags of the grant taken, or null when the provider refuses reading too.
    private fun takeGrant(uri: Uri): Int? = try {
        grants.take(uri, UriGrants.READ_WRITE)
        UriGrants.READ_WRITE
    } catch (e: SecurityException) {
        try {
            grants.take(uri, UriGrants.READ)
            UriGrants.READ
        } catch (e: SecurityException) {
            null
        }
    }

    override suspend fun takeOffered(uri: Uri): Boolean = withContext(io) {
        // [choose] would refuse it.
        if ('\n' in uri.toString()) return@withContext false
        store.grantChanges.withLock {
            try {
                grants.take(uri, UriGrants.READ_WRITE)
                true
            } catch (e: SecurityException) {
                false
            }
        }
    }

    // Releasing a listed vault's or key file's URI would take its own grant away.
    override suspend fun releaseOffered(uri: Uri) = withContext(io) {
        store.grantChanges.withLock { if (uri.toString() !in store.usedLocations()) grants.release(uri, UriGrants.READ_WRITE) }
    }

    /**
     * Releases every persisted grant that is neither a listed vault's nor its key file's:
     * one left by a process that ended while a file was offered, before its grant was released.
     * Call it once at process start, before any pick or offer takes a grant. The grant list and
     * the releases go to the system, not to a provider, so it runs on the caller's thread.
     */
    fun releaseUnusedGrants() {
        val keep = store.usedLocations()
        for ((uri, flags) in grants.persisted()) {
            if (uri.toString() !in keep) grants.release(uri, flags)
        }
    }

    override suspend fun displayName(uri: Uri): String = withContext(io) { nameOrSegment(uri, nameOf) }

    companion object {
        /**
         * Asks [nameOf] in [scope] and gives null when it takes longer than [timeout], so a
         * provider that never answers doesn't hold the lock screen. The call can't be cancelled:
         * it finishes in [scope] and its late name is dropped.
         */
        fun answeredInTime(
            scope: CoroutineScope,
            timeout: Duration = Duration.ofSeconds(30),
            nameOf: (Uri) -> String?,
        ): suspend (Uri) -> String? = { uri ->
            val name = scope.async { nameOf(uri) }
            withTimeoutOrNull(timeout.toMillis()) { name.await() }
        }

        /** Reads the picker's display name for [uri] from the provider. */
        fun displayNameFrom(resolver: ContentResolver): (Uri) -> String? = { uri ->
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (e: RuntimeException) {
                // A provider can throw anything here (revoked grant, unknown document, restart);
                // choose() then falls back to the URI's last segment.
                null
            }
        }
    }
}
