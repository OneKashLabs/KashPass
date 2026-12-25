package org.onekash.kashpass.platform

import android.net.Uri
import androidx.core.net.toUri
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.onekash.kashpass.vault.storage.KeyFileRead
import org.onekash.kashpass.vault.storage.VaultStorage
import org.onekash.kashpass.vault.storage.readKeyFile
import org.onekash.kashpass.vault.storage.startsWithKeePassSignature

/** Outcome of [KeyFiles.choose]. */
enum class KeyFileChoice {
    Chosen,

    /**
     * The provider refused the grant, or the location holds a line feed; the previous key file
     * stays.
     */
    Failed,

    /** The file is a KeePass vault; the previous key file stays. */
    KeePassVault,

    /** A later pick or removal came first, or the vault was removed; nothing changed. */
    Superseded,
}

/** Remembers and reads the vault's key file for the lock screen. */
interface KeyFiles {
    /** Returns the key file remembered for the vault at [vault], or null. */
    fun current(vault: String): RememberedKeyFile?

    /** Makes [uri] the key file of the vault at [vault]; see [KeyFileAccess.choose]. Main-safe. */
    suspend fun choose(vault: String, uri: Uri): KeyFileChoice

    /** Forgets the key file of the vault at [vault] and releases its grant. Main-safe. */
    suspend fun remove(vault: String)

    /** Reads the key file of the vault at [vault] for one unlock. Main-safe. */
    suspend fun read(vault: String): KeyFileRead

    /**
     * Reads the key file at [uri] for one unlock, with the picker's grant for this session;
     * nothing is remembered and no grant is kept. Main-safe.
     */
    suspend fun readOnce(uri: Uri): KeyFileRead

    /** Returns true when the last unlock of the vault at [vault] used a key file. */
    fun keyFileUnlock(vault: String): Boolean

    /** Records whether an unlock of the vault at [vault] used a key file ([used]). */
    fun saveKeyFileUnlock(vault: String, used: Boolean)
}

/**
 * Remembers one key file for each listed vault, by location and display name only. The key file is
 * read again for every unlock and its bytes are never stored. Key files get a read grant only
 * ([UriGrants.READ]), kept while any listed vault uses the file; [VaultFileAccess.remove] forgets
 * a removed vault's key file. [KeyFileAccessTest] pins each rule.
 */
class KeyFileAccess(
    private val grants: UriGrants,
    private val store: PrefsVaultStateStore,
    /** The app's deadline storage, so a read stops after 30 s. */
    private val storage: VaultStorage,
    private val io: CoroutineDispatcher,
    private val displayName: suspend (Uri) -> String?,
) : KeyFiles {

    override fun current(vault: String): RememberedKeyFile? = store.keyFile(vault)

    /**
     * Makes [uri] the key file of the vault at [vault] with a read grant, and releases the
     * previous key file's grant unless another listed vault uses that file. A KeePass vault, known
     * by its first 8 bytes ([startsWithKeePassSignature]), and the vault itself are refused without
     * a grant; the whole file is read only at unlock. A file that can't be read now is remembered
     * too; the unlock reports why. The provider is asked before the lock, so a slow one holds up
     * no other pick; the picker's own grant covers the questions. A later pick or removal in the
     * meantime wins, and a vault removed meanwhile stays forgotten ([KeyFileChoice.Superseded]).
     */
    override suspend fun choose(vault: String, uri: Uri): KeyFileChoice = withContext(io) {
        val location = uri.toString()
        // Releasing a read grant on the vault would remove read from its read and write grant.
        if (location == vault) return@withContext KeyFileChoice.KeePassVault
        // The stored record can't hold a location with a line feed.
        if ('\n' in location) return@withContext KeyFileChoice.Failed
        val change = nextChange(vault)
        if (storage.startsWithKeePassSignature(location)) {
            return@withContext if (change == changes[vault]) KeyFileChoice.KeePassVault else KeyFileChoice.Superseded
        }
        val name = nameOrSegment(uri, displayName)
        store.grantChanges.withLock {
            if (change != changes[vault] || store.vaults().none { it.location == vault }) return@withContext KeyFileChoice.Superseded
            try {
                grants.take(uri, UriGrants.READ)
            } catch (e: SecurityException) {
                return@withContext KeyFileChoice.Failed
            }
            val previous = current(vault)
            store.saveKeyFile(vault, location, name)
            if (previous != null && previous.location != location) releaseUnlessUsed(previous.location)
            KeyFileChoice.Chosen
        }
    }

    override suspend fun remove(vault: String) = withContext(io) {
        nextChange(vault)
        store.grantChanges.withLock {
            val previous = current(vault) ?: return@withContext
            store.clearKeyFile(vault)
            releaseUnlessUsed(previous.location)
        }
    }

    // Bumped by each pick and removal, by vault; a pick applies only while its number is the last.
    private val changes = ConcurrentHashMap<String, Int>()

    private fun nextChange(vault: String): Int = changes.merge(vault, 1, Int::plus)!!

    // Keeps the grant while any listed vault has [location] as its file or its key file.
    private fun releaseUnlessUsed(location: String) {
        if (location !in store.usedLocations()) grants.release(location.toUri(), UriGrants.READ)
    }

    override suspend fun read(vault: String): KeyFileRead {
        val keyFile = current(vault) ?: return KeyFileRead.None
        return storage.readKeyFile(keyFile.location)
    }

    override suspend fun readOnce(uri: Uri): KeyFileRead = storage.readKeyFile(uri.toString())

    override fun keyFileUnlock(vault: String): Boolean = store.keyFileUnlock(vault)

    override fun saveKeyFileUnlock(vault: String, used: Boolean) = store.saveKeyFileUnlock(vault, used)
}
