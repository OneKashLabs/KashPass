package org.onekash.kashpass.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.vault.header.Argon2Variant
import org.onekash.kashpass.vault.header.KdfSettings
import org.onekash.kashpass.vault.testing.TestVaults
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsVaultStateStoreTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val argon = KdfSettings.Argon2(Argon2Variant.ARGON2ID, 2UL, 67_108_864UL, 2U, 0x13U)

    @Test
    fun `remembers the vault and its KDF state across instances`() {
        PrefsVaultStateStore(context).apply {
            saveVault(VAULT, "Passwords.kdbx")
            saveKdfBaseline(VAULT, argon)
            saveWeakWarningDismissed(VAULT, KdfSettings.AesKdf(6_000UL))
        }
        val again = PrefsVaultStateStore(context)
        assertEquals(RememberedVault(VAULT, "Passwords.kdbx"), again.vault())
        assertEquals(argon, again.kdfBaseline(VAULT))
        assertEquals(KdfSettings.AesKdf(6_000UL), again.weakWarningDismissedFor(VAULT))
    }

    @Test
    fun `state for another location is not returned`() {
        val store = PrefsVaultStateStore(context)
        store.saveKdfBaseline(VAULT, argon)
        assertNull(store.kdfBaseline("content://other"))
        assertNull(store.weakWarningDismissedFor("content://other"))
    }

    @Test
    fun `the biometric key-file mark is kept per location and survives clear, which keeps the stored key`() {
        val store = PrefsVaultStateStore(context)
        store.saveBiometricNeedsKeyFile(VAULT, true)
        assertEquals(true, PrefsVaultStateStore(context).biometricNeedsKeyFile(VAULT))
        assertFalse(store.biometricNeedsKeyFile("content://other"))
        store.clear(VAULT)
        assertEquals(true, store.biometricNeedsKeyFile(VAULT))
        store.saveBiometricNeedsKeyFile(VAULT, false)
        assertFalse(store.biometricNeedsKeyFile(VAULT))
    }

    @Test
    fun `the key-file unlock mark is kept per location, survives clear and can be removed`() {
        val store = PrefsVaultStateStore(context)
        store.saveKeyFileUnlock(VAULT, true)
        assertEquals(true, PrefsVaultStateStore(context).keyFileUnlock(VAULT))
        assertFalse(store.keyFileUnlock("content://other"))
        store.clear(VAULT)
        assertEquals(true, store.keyFileUnlock(VAULT))
        store.saveKeyFileUnlock(VAULT, false)
        assertFalse(store.keyFileUnlock(VAULT))
    }

    @Test
    fun `clear forgets the KDF state for that location`() {
        val store = PrefsVaultStateStore(context)
        store.saveKdfBaseline(VAULT, argon)
        store.saveWeakWarningDismissed(VAULT, argon)
        store.clear(VAULT)
        assertNull(store.kdfBaseline(VAULT))
        assertNull(store.weakWarningDismissedFor(VAULT))
    }

    @Test
    fun `the preferences file holds only the known non-secret keys`() {
        PrefsVaultStateStore(context).apply {
            saveVault(VAULT, "Passwords.kdbx", readOnly = true)
            saveKdfBaseline(VAULT, argon)
            saveWeakWarningDismissed(VAULT, argon)
            saveNewestSeen(VAULT, java.time.Instant.parse("2026-10-20T12:00:00Z"))
            saveBiometricOfferShown(VAULT)
            saveBackupKeep(5)
            saveKeyFile(VAULT, KEY_FILE, "vault.keyx")
            saveBiometricNeedsKeyFile(VAULT, true)
            saveKeyFileUnlock(VAULT, true)
        }
        val prefs = context.getSharedPreferences(PrefsVaultStateStore.FILE, Context.MODE_PRIVATE).all
        // The old single-vault state keys are read and removed, never written.
        assertEquals(PrefsVaultStateStore.KEYS - OLD_STATE_KEYS, prefs.keys)
        assertEquals(16, PrefsVaultStateStore.KEYS.size)
        for (value in prefs.values) assertFalse(value.toString().contains(TestVaults.PASSWORD))
    }

    private companion object {
        const val VAULT = "content://com.google.android.apps.docs.storage/document/acc%3D1%3Bdoc%3D9"
        const val KEY_FILE = "content://com.google.android.apps.docs.storage/document/acc%3D1%3Bdoc%3D12"
        const val B = "content://b/doc"
        const val C = "content://c/doc"
        val OLD_STATE_KEYS = setOf("kdf_baseline", "weak_warning_dismissed", "newest_seen", "key_file")
    }

    @Test
    fun `the newest change seen is remembered per location as a time only, and cleared with the rest`() {
        val time = java.time.Instant.parse("2026-10-20T12:34:56Z")
        PrefsVaultStateStore(context).saveNewestSeen(VAULT, time)
        val again = PrefsVaultStateStore(context)
        assertEquals(time, again.newestSeen(VAULT))
        assertEquals(null, again.newestSeen("content://other"))
        again.clear(VAULT)
        assertEquals(null, again.newestSeen(VAULT))
    }

    @Test
    fun `whether the fingerprint offer was shown is remembered per location and cleared with the rest`() {
        PrefsVaultStateStore(context).saveBiometricOfferShown(VAULT)
        val again = PrefsVaultStateStore(context)
        assertEquals(true, again.biometricOfferShown(VAULT))
        assertEquals(false, again.biometricOfferShown("content://other"))
        again.resetBiometricOffer(VAULT)
        assertEquals(false, again.biometricOfferShown(VAULT))
        again.saveBiometricOfferShown(VAULT)
        again.clear(VAULT)
        assertEquals(false, again.biometricOfferShown(VAULT))
    }

    @Test
    fun `the backup count is app-wide, unset reads null, it round-trips and clear keeps it`() {
        val store = PrefsVaultStateStore(context)
        assertEquals(null, store.backupKeep())
        store.saveBackupKeep(1)
        assertEquals(1, PrefsVaultStateStore(context).backupKeep())
        store.clear(VAULT)
        assertEquals(1, store.backupKeep())
    }

    @Test
    fun `the key file is remembered for its vault only, with its name, and clearing it forgets it`() {
        PrefsVaultStateStore(context).saveKeyFile(VAULT, KEY_FILE, "vault.keyx")
        val again = PrefsVaultStateStore(context)
        assertEquals(RememberedKeyFile(KEY_FILE, "vault.keyx"), again.keyFile(VAULT))
        assertNull(again.keyFile("content://other"))
        // Clearing the vault's KDF state when it is chosen again keeps its key file.
        again.clear(VAULT)
        assertEquals(RememberedKeyFile(KEY_FILE, "vault.keyx"), again.keyFile(VAULT))
        again.clearKeyFile(VAULT)
        assertNull(again.keyFile(VAULT))
    }

    @Test
    fun `a read-only vault is remembered as read-only, and a vault saved without the flag reads writable`() {
        PrefsVaultStateStore(context).saveVault(VAULT, "Passwords.kdbx", readOnly = true)
        assertEquals(RememberedVault(VAULT, "Passwords.kdbx", readOnly = true), PrefsVaultStateStore(context).vault())
        PrefsVaultStateStore(context).saveVault(VAULT, "Passwords.kdbx")
        assertEquals(RememberedVault(VAULT, "Passwords.kdbx", readOnly = false), PrefsVaultStateStore(context).vault())
        // A vault remembered before the flag existed has no read-only key.
        context.getSharedPreferences(PrefsVaultStateStore.FILE, Context.MODE_PRIVATE).edit().remove("vault_read_only").commit()
        assertEquals(RememberedVault(VAULT, "Passwords.kdbx", readOnly = false), PrefsVaultStateStore(context).vault())
    }

    @Test
    fun `a stored key file entry that can't be read is ignored`() {
        context.getSharedPreferences(PrefsVaultStateStore.FILE, Context.MODE_PRIVATE).edit().putString("key_file", "no separators").commit()
        assertNull(PrefsVaultStateStore(context).keyFile(VAULT))
    }

    private fun prefs() = context.getSharedPreferences(PrefsVaultStateStore.FILE, Context.MODE_PRIVATE)

    // What 1.2 writes for one vault with a key file and every state set.
    private fun writeAsVersion12() = prefs().edit()
        .putString("vault_uri", VAULT).putString("vault_name", "Passwords.kdbx").putBoolean("vault_read_only", true)
        .putString("kdf_baseline", "$VAULT\nargon2:ARGON2ID:2:67108864:2:19")
        .putString("weak_warning_dismissed", "$VAULT\naes:6000")
        .putString("newest_seen", "$VAULT\n1792501200")
        .putString("key_file", "$VAULT\n$KEY_FILE\nvault.keyx")
        .commit()

    private fun assertVersion12State(store: PrefsVaultStateStore) {
        assertEquals(argon, store.kdfBaseline(VAULT))
        assertEquals(KdfSettings.AesKdf(6_000UL), store.weakWarningDismissedFor(VAULT))
        assertEquals(java.time.Instant.ofEpochSecond(1_792_501_200), store.newestSeen(VAULT))
        assertEquals(RememberedKeyFile(KEY_FILE, "vault.keyx"), store.keyFile(VAULT))
    }

    @Test
    fun `state stored by version 1_2 reads as before, and stays when a second vault is added and written`() {
        writeAsVersion12()
        val old = RememberedVault(VAULT, "Passwords.kdbx", readOnly = true)
        PrefsVaultStateStore(context).apply {
            assertEquals(old, vault())
            assertEquals(listOf(old), vaults())
            assertVersion12State(this)
            saveVault(B, "Work.kdbx")
            saveKdfBaseline(B, KdfSettings.AesKdf(600_000UL))
            saveWeakWarningDismissed(B, argon)
            saveNewestSeen(B, java.time.Instant.ofEpochSecond(5))
            saveKeyFile(B, "content://b/key", "b.keyx")
        }
        val again = PrefsVaultStateStore(context)
        assertEquals(listOf(RememberedVault(B, "Work.kdbx"), old), again.vaults())
        assertVersion12State(again)
        assertEquals(KdfSettings.AesKdf(600_000UL), again.kdfBaseline(B))
        assertEquals(argon, again.weakWarningDismissedFor(B))
        assertEquals(java.time.Instant.ofEpochSecond(5), again.newestSeen(B))
        assertEquals(RememberedKeyFile("content://b/key", "b.keyx"), again.keyFile(B))
    }

    @Test
    fun `a write for the version 1_2 vault replaces its old entry, and clear removes it`() {
        writeAsVersion12()
        val store = PrefsVaultStateStore(context)
        store.saveKdfBaseline(VAULT, KdfSettings.AesKdf(700_000UL))
        assertEquals(KdfSettings.AesKdf(700_000UL), store.kdfBaseline(VAULT))
        assertFalse(prefs().contains("kdf_baseline"))
        assertTrue("the others keep their old entry", prefs().contains("newest_seen"))
        store.clear(VAULT)
        assertNull(store.kdfBaseline(VAULT))
        assertNull(store.weakWarningDismissedFor(VAULT))
        assertNull(store.newestSeen(VAULT))
        assertEquals(RememberedKeyFile(KEY_FILE, "vault.keyx"), store.keyFile(VAULT))
        store.clearKeyFile(VAULT)
        assertNull(store.keyFile(VAULT))
    }

    @Test
    fun `the vaults are listed current first, then by when each was last current`() {
        val store = PrefsVaultStateStore(context)
        assertEquals(emptyList<RememberedVault>(), store.vaults())
        store.saveVault(VAULT, "A")
        store.saveVault(B, "B", readOnly = true)
        store.saveVault(C, "C")
        assertEquals(listOf(C, B, VAULT), store.vaults().map { it.location })
        assertTrue(store.select(VAULT))
        assertEquals(listOf(VAULT, C, B), store.vaults().map { it.location })
        assertEquals(RememberedVault(VAULT, "A"), store.vault())
        assertTrue(store.select(B))
        assertEquals("the read-only mark goes with its vault", RememberedVault(B, "B", readOnly = true), store.vault())
        assertFalse(store.select("content://unknown"))
        assertEquals(listOf(B, VAULT, C), PrefsVaultStateStore(context).vaults().map { it.location })
        store.saveVault(C, "C renamed")
        assertEquals(listOf("C renamed", "B", "A"), store.vaults().map { it.displayName })
    }

    @Test
    fun `the time a vault was last opened is kept through a switch, and only for a listed vault`() {
        val time = java.time.Instant.ofEpochSecond(1_800_000_000)
        val store = PrefsVaultStateStore(context)
        store.saveVault(VAULT, "A")
        store.recordOpened(VAULT, time)
        store.recordOpened("content://unknown", time)
        store.saveVault(B, "B")
        store.saveVault(VAULT, "A")
        assertEquals(listOf(time, null), PrefsVaultStateStore(context).vaults().map { it.openedAt })
        assertEquals(time, store.vault()?.openedAt)
    }

    @Test
    fun `forget leaves no trace of the vault and touches no other`() {
        val store = PrefsVaultStateStore(context)
        for (v in listOf(VAULT, B)) {
            store.saveVault(v, "name")
            store.saveKeyFile(v, "$v/key", "k")
            store.saveKdfBaseline(v, argon)
            store.saveWeakWarningDismissed(v, argon)
            store.saveNewestSeen(v, java.time.Instant.ofEpochSecond(9))
            store.saveBiometricOfferShown(v)
            store.saveBiometricNeedsKeyFile(v, true)
            store.saveKeyFileUnlock(v, true)
            store.recordOpened(v, java.time.Instant.ofEpochSecond(9))
        }
        store.forget(VAULT)
        val hash = org.onekash.kashpass.vault.backup.Sha256.ofLocation(VAULT)
        assertTrue(prefs().all.values.none { VAULT in it.toString() || hash in it.toString() })
        assertEquals(listOf(B), store.vaults().map { it.location })
        assertEquals(RememberedKeyFile("$B/key", "k"), store.keyFile(B))
        assertEquals(argon, store.kdfBaseline(B))
        assertEquals(argon, store.weakWarningDismissedFor(B))
        assertEquals(java.time.Instant.ofEpochSecond(9), store.newestSeen(B))
        assertTrue(store.biometricOfferShown(B) && store.biometricNeedsKeyFile(B) && store.keyFileUnlock(B))
    }

    @Test
    fun `forget removes a version 1_2 vault's old entries, and never the current vault`() {
        writeAsVersion12()
        val store = PrefsVaultStateStore(context)
        store.forget(VAULT)
        assertEquals("the current vault stays", VAULT, store.vault()?.location)
        store.saveVault(B, "B")
        store.forget(VAULT)
        assertTrue(prefs().all.values.none { VAULT in it.toString() })
    }

    @Test
    fun `the locations in use are every listed vault and key file`() {
        val store = PrefsVaultStateStore(context)
        store.saveVault(VAULT, "A")
        store.saveKeyFile(VAULT, KEY_FILE, "k")
        store.saveKeyFile("content://unlisted", "content://stray", "k")
        store.saveVault(B, "B")
        assertEquals(setOf(VAULT, KEY_FILE, B), store.usedLocations())
    }

    @Test
    fun `unreadable records drop only themselves`() {
        prefs().edit().putString("vault_uri", VAULT).putString("vault_name", "A")
            .putStringSet("vault_list", setOf("", "x", "1\n\nw\n", "x\n\nw\n$C\nC", "4\nzz\nw\n$B\nB"))
            .putStringSet("kdf_baselines", setOf("$VAULT\nnonsense", "$VAULT\naes:600000", "")).commit()
        val store = PrefsVaultStateStore(context)
        assertEquals(listOf(RememberedVault(VAULT, "A"), RememberedVault(B, "B")), store.vaults())
        assertEquals("a valid record is found past an unreadable one", KdfSettings.AesKdf(600_000UL), store.kdfBaseline(VAULT))
    }

    @Test
    fun `writes for two vaults from two threads lose neither`() {
        val store = PrefsVaultStateStore(context)
        repeat(200) { round ->
            val threads = listOf(VAULT, B).map { v ->
                Thread { store.saveKdfBaseline(v, KdfSettings.AesKdf((1_000_000 + round).toULong())) }
            }
            threads.forEach { it.start() }
            threads.forEach { it.join() }
            for (v in listOf(VAULT, B)) assertEquals(KdfSettings.AesKdf((1_000_000 + round).toULong()), store.kdfBaseline(v))
        }
    }
}
