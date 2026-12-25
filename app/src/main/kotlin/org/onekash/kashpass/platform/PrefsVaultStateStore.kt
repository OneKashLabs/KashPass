package org.onekash.kashpass.platform

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import org.onekash.kashpass.vault.backup.Sha256
import org.onekash.kashpass.vault.header.Argon2Variant
import org.onekash.kashpass.vault.header.KdfSettings
import org.onekash.kashpass.vault.storage.VaultStateStore

/**
 * A vault KashPass remembers: its content URI, the name the picker showed, whether its provider
 * granted reading only ([readOnly]), so it opens read-only, and when it was last unlocked, null
 * when no unlock is recorded.
 */
data class RememberedVault(val location: String, val displayName: String, val readOnly: Boolean = false, val openedAt: Instant? = null)

/** The key file remembered for a vault: its content URI and the name the picker showed. */
data class RememberedKeyFile(val location: String, val displayName: String)

/**
 * Keeps the app's vault state in one private preferences file: the listed vaults and which one is
 * current, and for each vault its KDF baseline, weak-warning dismissal, newest change seen,
 * biometric offer, whether its biometric key needs a key file, its key file's location, whether
 * its grant is read only and whether its last unlock used a key file; and the app-wide backup
 * count. None of it is vault content, a password or key-file content; [PrefsVaultStateStoreTest]
 * pins the exact key set.
 *
 * Per-vault state is a string set with one "<location>\n<value>" record per vault. Version 1.2
 * kept one record for one vault under the OLD_ keys: it is read when the set has none for that
 * vault, and removed when that vault's state is written or cleared. One lock covers every change,
 * since each writes back the whole set.
 */
class PrefsVaultStateStore(context: Context) : VaultStateStore {

    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val lock = Any()

    /**
     * Held by every change to which files KashPass keeps a grant for ([VaultFileAccess] and
     * [KeyFileAccess]), so one can't release a grant another is taking.
     */
    val grantChanges = Mutex()

    private fun strings(key: String): Set<String> = prefs.getStringSet(key, emptySet()).orEmpty()

    private fun change(block: SharedPreferences.Editor.() -> Unit) = synchronized(lock) {
        prefs.edit(action = block)
        list.value = vaults()
    }

    // Declared after what vaults() reads.
    private val list = MutableStateFlow(vaults())

    /** The listed vaults, as [vaults] returns them, updated with every change. */
    val vaultList: StateFlow<List<RememberedVault>> = list.asStateFlow()

    /** Returns the current vault, the one the lock screen opens, or null before the first pick. */
    fun vault(): RememberedVault? {
        val location = prefs.getString(KEY_VAULT, null) ?: return null
        return RememberedVault(location, shownName(prefs.getString(KEY_NAME, null).orEmpty()), prefs.getBoolean(KEY_READ_ONLY, false), openedAt(location))
    }

    /**
     * Returns every listed vault: the current one first, then the others, the one last current
     * first. A record that can't be read is left out; the current vault has its own keys, so it
     * is always listed.
     */
    fun vaults(): List<RememberedVault> {
        val current = vault() ?: return emptyList()
        return listOf(current) + listed().map { it.vault }.filter { it.location != current.location }
    }

    /**
     * Lists the vault at [location], shown as [displayName], and makes it current; [readOnly] when
     * its provider granted reading only. The other vaults stay listed.
     */
    fun saveVault(location: String, displayName: String, readOnly: Boolean = false) = change {
        makeCurrent(RememberedVault(location, displayName, readOnly, openedAt(location)))
    }

    /** Makes the listed vault at [location] current; returns false when it isn't listed. */
    fun select(location: String): Boolean = synchronized(lock) {
        val vault = vaults().firstOrNull { it.location == location } ?: return false
        change { makeCurrent(vault) }
        true
    }

    /** Records that the listed vault at [location] was unlocked at [time]. */
    fun recordOpened(location: String, time: Instant) = change {
        writeList(records().map { if (it.vault.location == location) it.copy(vault = it.vault.copy(openedAt = time)) else it })
    }

    /**
     * Removes everything stored for the vault at [location], its place in the list included. Does
     * nothing for the current vault. Returns false when the change didn't reach the disk, so the
     * vault can be listed again after a restart. Waits for the disk, so call it off the main
     * thread.
     */
    fun forget(location: String): Boolean {
        change {
            if (location == prefs.getString(KEY_VAULT, null)) return@change
            writeList(records().filter { it.vault.location != location })
            for ((key, old) in PER_VAULT) removeRecord(key, old, location)
            val hash = Sha256.ofLocation(location)
            for (key in HASH_SETS) putStringSet(key, strings(key) - hash)
        }
        // An empty commit writes the change above and waits for it outside [lock], which the main
        // thread takes.
        return prefs.edit().commit()
    }

    /** Returns the location of every listed vault and of its key file. */
    fun usedLocations(): Set<String> = vaults().flatMapTo(mutableSetOf()) { listOfNotNull(it.location, keyFile(it.location)?.location) }

    // One record of KEY_LIST. [order] is higher for a vault that was current later; a counter, so
    // a changed clock doesn't reorder the list.
    private data class Listed(val order: Long, val vault: RememberedVault)

    // Stored as "<order>\n<opened, epoch seconds or empty>\n<r or w>\n<location>\n<name>"; the
    // name comes last, since it can hold a line feed.
    private fun listed(): List<Listed> = strings(KEY_LIST).mapNotNull { record ->
        val (order, opened, access, location, name) = record.split('\n', limit = 5).takeIf { it.size == 5 } ?: return@mapNotNull null
        if (location.isEmpty() || access !in setOf("r", "w")) return@mapNotNull null
        Listed(order.toLongOrNull() ?: return@mapNotNull null, RememberedVault(location, shownName(name), readOnly = access == "r", openedAt = instant(opened)))
    }.sortedByDescending { it.order }.distinctBy { it.vault.location }

    // Every listed vault's record. Version 1.2 wrote none for its one vault, the current one.
    private fun records(): List<Listed> {
        val listed = listed()
        val current = vault()?.takeIf { v -> listed.none { it.vault.location == v.location } } ?: return listed
        return listed + Listed(0, current)
    }

    private fun openedAt(location: String) = listed().firstOrNull { it.vault.location == location }?.vault?.openedAt

    private fun SharedPreferences.Editor.makeCurrent(vault: RememberedVault) {
        putString(KEY_VAULT, vault.location)
        putString(KEY_NAME, vault.displayName)
        putBoolean(KEY_READ_ONLY, vault.readOnly)
        val records = records()
        val order = (records.maxOfOrNull { it.order } ?: 0).coerceAtMost(Long.MAX_VALUE - 1) + 1
        writeList(records.filter { it.vault.location != vault.location } + Listed(order, vault))
    }

    private fun SharedPreferences.Editor.writeList(records: List<Listed>) {
        val lines = records.filter { '\n' !in it.vault.location }.mapTo(mutableSetOf()) { (order, v) ->
            "$order\n${v.openedAt?.epochSecond ?: ""}\n${if (v.readOnly) "r" else "w"}\n${v.location}\n${v.displayName}"
        }
        putStringSet(KEY_LIST, lines)
    }

    /** Returns the key file remembered for the vault at [vault], or null. */
    fun keyFile(vault: String): RememberedKeyFile? = value(KEY_KEY_FILES, OLD_KEY_FILE, vault) { text ->
        text.split('\n', limit = 2).takeIf { it.size == 2 }?.let { (location, name) -> RememberedKeyFile(location, shownName(name)) }
    }

    /**
     * Remembers [location], shown as [displayName], as the key file of the vault at [vault], as
     * the record "<vault>\n<location>\n<name>".
     */
    fun saveKeyFile(vault: String, location: String, displayName: String) =
        change { putRecord(KEY_KEY_FILES, OLD_KEY_FILE, vault, "$location\n$displayName") }

    /** Forgets the key file of [vault]. [clear] leaves it, so choosing the same vault keeps it. */
    fun clearKeyFile(vault: String) = change { removeRecord(KEY_KEY_FILES, OLD_KEY_FILE, vault) }

    override fun kdfBaseline(location: String) = value(KEY_BASELINES, OLD_BASELINE, location, ::decode)

    override fun saveKdfBaseline(location: String, kdf: KdfSettings) = change { putRecord(KEY_BASELINES, OLD_BASELINE, location, encode(kdf)) }

    override fun weakWarningDismissedFor(location: String) = value(KEY_ALL_DISMISSED, OLD_DISMISSED, location, ::decode)

    override fun saveWeakWarningDismissed(location: String, kdf: KdfSettings) =
        change { putRecord(KEY_ALL_DISMISSED, OLD_DISMISSED, location, encode(kdf)) }

    // Stored as the set of location hashes the offer was shown for: no URI on disk for this.
    override fun biometricOfferShown(location: String) = hasHash(KEY_OFFERS, location)

    override fun saveBiometricOfferShown(location: String) = setHash(KEY_OFFERS, location, true)

    override fun resetBiometricOffer(location: String) = setHash(KEY_OFFERS, location, false)

    // Stored as the set of location hashes whose stored key needs a key file, like the offers.
    override fun biometricNeedsKeyFile(location: String) = hasHash(KEY_NEEDS_KEY_FILE, location)

    override fun saveBiometricNeedsKeyFile(location: String, needed: Boolean) = setHash(KEY_NEEDS_KEY_FILE, location, needed)

    /**
     * Returns true when the last unlock of the vault at [location] used a key file. Stored as the
     * set of location hashes, like the offers; [clear] keeps it, so re-choosing the same vault
     * keeps it.
     */
    fun keyFileUnlock(location: String): Boolean = hasHash(KEY_KEY_FILE_UNLOCK, location)

    /** Records whether an unlock of the vault at [location] used a key file ([used]). */
    fun saveKeyFileUnlock(location: String, used: Boolean) = setHash(KEY_KEY_FILE_UNLOCK, location, used)

    private fun hasHash(key: String, location: String) = Sha256.ofLocation(location) in strings(key)

    private fun setHash(key: String, location: String, present: Boolean) = change {
        val hash = Sha256.ofLocation(location)
        putStringSet(key, if (present) strings(key) + hash else strings(key) - hash)
    }

    override fun newestSeen(location: String): Instant? = value(KEY_ALL_NEWEST, OLD_NEWEST, location, ::instant)

    override fun saveNewestSeen(location: String, time: Instant) = change { putRecord(KEY_ALL_NEWEST, OLD_NEWEST, location, "${time.epochSecond}") }

    // Seconds outside Instant's range read as no stored time, as any unreadable value does.
    private fun instant(seconds: String): Instant? =
        seconds.toLongOrNull()?.takeIf { it in Instant.MIN.epochSecond..Instant.MAX.epochSecond }?.let(Instant::ofEpochSecond)

    override fun backupKeep(): Int? = if (prefs.contains(KEY_KEEP)) prefs.getInt(KEY_KEEP, 0) else null

    override fun saveBackupKeep(count: Int) = change { putInt(KEY_KEEP, count) }

    override fun clear(location: String) = change {
        removeRecord(KEY_BASELINES, OLD_BASELINE, location)
        removeRecord(KEY_ALL_DISMISSED, OLD_DISMISSED, location)
        removeRecord(KEY_ALL_NEWEST, OLD_NEWEST, location)
        putStringSet(KEY_OFFERS, strings(KEY_OFFERS) - Sha256.ofLocation(location))
    }

    // The location a "<location>\n<value>" record is for; state written for one file never
    // applies to another.
    private fun ownerOf(record: String): String? = record.substringBefore('\n', "").ifEmpty { null }

    // The first of [location]'s records in [key], then in [old], that [read] can read.
    private fun <T : Any> value(key: String, old: String, location: String, read: (String) -> T?): T? =
        (strings(key).asSequence() + listOfNotNull(prefs.getString(old, null)))
            .filter { ownerOf(it) == location }
            .firstNotNullOfOrNull { read(it.substringAfter('\n')) }

    // A location with a line feed can't be told from its value, so nothing is stored for it.
    private fun SharedPreferences.Editor.putRecord(key: String, old: String, location: String, value: String) {
        if ('\n' in location) return
        putStringSet(key, strings(key).filterTo(mutableSetOf()) { ownerOf(it) != location } + "$location\n$value")
        removeOld(old, location)
    }

    private fun SharedPreferences.Editor.removeRecord(key: String, old: String, location: String) {
        putStringSet(key, strings(key).filterTo(mutableSetOf()) { ownerOf(it) != location })
        removeOld(old, location)
    }

    private fun SharedPreferences.Editor.removeOld(old: String, location: String) {
        if (prefs.getString(old, null)?.let(::ownerOf) == location) remove(old)
    }

    private fun encode(kdf: KdfSettings): String = when (kdf) {
        is KdfSettings.AesKdf -> "aes:${kdf.rounds}"
        is KdfSettings.Argon2 -> "argon2:${kdf.variant.name}:${kdf.iterations}:${kdf.memoryBytes}:${kdf.parallelism}:${kdf.version}"
    }

    private fun decode(text: String): KdfSettings? {
        val parts = text.split(':')
        return when (parts.firstOrNull()) {
            "aes" -> parts.getOrNull(1)?.toULongOrNull()?.let { KdfSettings.AesKdf(it) }
            "argon2" -> if (parts.size == 6) {
                val variant = Argon2Variant.entries.firstOrNull { it.name == parts[1] } ?: return null
                KdfSettings.Argon2(
                    variant = variant,
                    iterations = parts[2].toULongOrNull() ?: return null,
                    memoryBytes = parts[3].toULongOrNull() ?: return null,
                    parallelism = parts[4].toUIntOrNull() ?: return null,
                    version = parts[5].toUIntOrNull() ?: return null,
                )
            } else {
                null
            }
            else -> null
        }
    }

    companion object {
        const val FILE = "kashpass_vault"
        private const val KEY_VAULT = "vault_uri"
        private const val KEY_NAME = "vault_name"
        private const val KEY_READ_ONLY = "vault_read_only"
        private const val KEY_LIST = "vault_list"
        private const val KEY_BASELINES = "kdf_baselines"
        private const val KEY_ALL_DISMISSED = "weak_warnings_dismissed"
        private const val KEY_ALL_NEWEST = "newest_seen_times"
        private const val KEY_KEY_FILES = "key_files"
        private const val KEY_OFFERS = "biometric_offer_shown"
        private const val KEY_NEEDS_KEY_FILE = "biometric_needs_key_file"
        private const val KEY_KEY_FILE_UNLOCK = "key_file_unlock"
        private const val KEY_KEEP = "backup_keep"

        // Version 1.2's keys for its one vault's state; read and removed, never written.
        private const val OLD_BASELINE = "kdf_baseline"
        private const val OLD_DISMISSED = "weak_warning_dismissed"
        private const val OLD_NEWEST = "newest_seen"
        private const val OLD_KEY_FILE = "key_file"

        private val PER_VAULT = listOf(
            KEY_BASELINES to OLD_BASELINE, KEY_ALL_DISMISSED to OLD_DISMISSED, KEY_ALL_NEWEST to OLD_NEWEST, KEY_KEY_FILES to OLD_KEY_FILE,
        )
        private val HASH_SETS = listOf(KEY_OFFERS, KEY_NEEDS_KEY_FILE, KEY_KEY_FILE_UNLOCK)

        /** Every key this store reads. */
        val KEYS = setOf(KEY_VAULT, KEY_NAME, KEY_READ_ONLY, KEY_LIST, KEY_KEEP) + PER_VAULT.flatMap { it.toList() } + HASH_SETS
    }
}
