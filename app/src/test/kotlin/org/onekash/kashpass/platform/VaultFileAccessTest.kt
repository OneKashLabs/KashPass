package org.onekash.kashpass.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.onekash.kashpass.testing.FakeUriGrants
import org.onekash.kashpass.vault.backup.BackupKind
import org.onekash.kashpass.vault.header.KdfSettings
import org.onekash.kashpass.vault.storage.Confirmation
import org.onekash.kashpass.vault.storage.StoredKeyState
import org.onekash.kashpass.vault.testing.FakeBackupStore
import org.onekash.kashpass.vault.testing.FakeSaveMarkerStore
import org.onekash.kashpass.vault.testing.FakeUnlockKeyStore
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VaultFileAccessTest {

    @After
    fun resetProvider() = FakeDocumentsProvider.reset()

    @Test
    fun `the production display name comes from OpenableColumns and a failing provider gives null`() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        Robolectric.setupContentProvider(FakeDocumentsProvider::class.java, FakeDocumentsProvider.AUTHORITY)
        val name = VaultFileAccess.displayNameFrom(resolver)
        assertEquals("Passwords.kdbx", name(FakeDocumentsProvider.URI))
        FakeDocumentsProvider.failure = IllegalStateException("provider restarting")
        assertNull(name(FakeDocumentsProvider.URI))
        assertNull(name(Uri.parse("content://no.such.authority/doc")))
    }

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val resolver = context.contentResolver
    private val store = PrefsVaultStateStore(context)
    private val names = mutableMapOf(OLD to "Old.kdbx", NEW to "New.kdbx")
    private val ioThreads = Executors.newSingleThreadExecutor { Thread(it, "file-access-io") }
    private val ioThreadNames = mutableListOf<String>()
    private val backups = FakeBackupStore()
    private val markers = FakeSaveMarkerStore()
    private val keys = FakeUnlockKeyStore()

    private fun access(grants: UriGrants = ResolverUriGrants(resolver), store: PrefsVaultStateStore = this.store, nameOf: (Uri) -> String? = { names[it.toString()] }) =
        VaultFileAccess(grants, store, ioThreads.asCoroutineDispatcher(), keys, backups, markers, { NOW }, nameOf)

    private val access = access {
        ioThreadNames += Thread.currentThread().name
        names[it.toString()]
    }

    private fun choose(uri: Uri) = runBlocking { access.choose(uri) }

    @After
    fun stopIo() = ioThreads.shutdown()

    @Test
    fun `choosing does its provider calls on the injected dispatcher, not the caller's thread`() {
        choose(Uri.parse(OLD))
        // Coroutine debug mode appends " @coroutine#n" to the thread name.
        assertEquals(listOf("file-access-io"), ioThreadNames.map { it.substringBefore(" @") })
    }

    private fun persisted() = resolver.persistedUriPermissions.associate { it.uri.toString() to (it.isReadPermission to it.isWritePermission) }

    @Test
    fun `choosing a file takes a persistable read and write grant and remembers its name`() {
        assertEquals(ChooseResult.Chosen, choose(Uri.parse(OLD)))
        assertEquals(mapOf(OLD to (true to true)), persisted())
        assertEquals(RememberedVault(OLD, "Old.kdbx"), access.current())
    }

    @Test
    fun `re-choosing the same file keeps access and resets its baseline`() {
        choose(Uri.parse(OLD))
        store.saveKdfBaseline(OLD, KdfSettings.AesKdf(700_000UL))
        store.saveWeakWarningDismissed(OLD, KdfSettings.AesKdf(6_000UL))
        choose(Uri.parse(OLD))
        assertEquals(setOf(OLD), persisted().keys)
        assertNull(store.kdfBaseline(OLD))
        assertNull(store.weakWarningDismissedFor(OLD))
    }

    @Test
    fun `when taking the new grant fails, the old vault and its grant are unchanged`() {
        choose(Uri.parse(OLD))
        store.saveKdfBaseline(OLD, KdfSettings.AesKdf(600_000UL))
        val failing = access(FakeUriGrants(refuseAll = true))

        assertEquals(ChooseResult.Failed, runBlocking { failing.choose(Uri.parse(NEW)) })
        assertEquals(setOf(OLD), persisted().keys)
        assertEquals(RememberedVault(OLD, "Old.kdbx"), failing.current())
        assertEquals(KdfSettings.AesKdf(600_000UL), store.kdfBaseline(OLD))
    }

    @Test
    fun `when the write grant is refused, a read grant alone is taken and the vault is remembered read-only`() {
        val grants = FakeUriGrants(readOnly = setOf(OLD))
        val access = access(grants)
        assertEquals(ChooseResult.Chosen, runBlocking { access.choose(Uri.parse(OLD)) })
        assertEquals(listOf("take $OLD READ_WRITE", "take $OLD READ"), grants.calls)
        assertEquals(RememberedVault(OLD, "Old.kdbx", readOnly = true), access.current())
        // The read-only vault's grant is released with the flags it was taken with.
        runBlocking { access.choose(Uri.parse(NEW)) }
        assertEquals(RememberedVault(NEW, "New.kdbx", readOnly = false), access.current())
        assertEquals(RemoveResult.Removed, runBlocking { access.remove(OLD) })
        assertEquals("release $OLD READ", grants.calls.last())
    }

    @Test
    fun `a file whose provider refuses reading too is not chosen`() {
        val refusing = access(FakeUriGrants(refuseAll = true))
        assertEquals(ChooseResult.Failed, runBlocking { refusing.choose(Uri.parse(OLD)) })
        assertNull(refusing.current())
    }

    @Test
    fun `a file offered by another app takes a read and write grant, and declining it releases the grant`() {
        assertTrue(runBlocking { access.takeOffered(Uri.parse(NEW)) })
        assertEquals(mapOf(NEW to (true to true)), persisted())
        runBlocking { access.releaseOffered(Uri.parse(NEW)) }
        assertTrue(persisted().isEmpty())
        val refusing = access(FakeUriGrants(readOnly = setOf(NEW))) { null }
        assertFalse(runBlocking { refusing.takeOffered(Uri.parse(NEW)) })
    }

    @Test
    fun `declining an offered file keeps the grants of the remembered vault and its key file`() {
        choose(Uri.parse(OLD))
        ResolverUriGrants(resolver).take(Uri.parse(KEY), UriGrants.READ)
        store.saveKeyFile(OLD, KEY, "vault.keyx")
        runBlocking {
            access.releaseOffered(Uri.parse(OLD))
            access.releaseOffered(Uri.parse(KEY))
        }
        assertEquals(mapOf(OLD to (true to true), KEY to (true to false)), persisted())
    }

    @Test
    fun `the offered file's name comes from the provider, else its last path segment`() {
        assertEquals("New.kdbx", runBlocking { access.displayName(Uri.parse(NEW)) })
        names.remove(NEW)
        assertEquals("doc2", runBlocking { access.displayName(Uri.parse(NEW)) })
    }

    @Test
    fun `a file without a display name falls back to its last path segment`() {
        names.remove(NEW)
        choose(Uri.parse(NEW))
        assertEquals("doc2", access.current()?.displayName)
    }

    @Test
    fun `a new instance returns the remembered vault`() {
        choose(Uri.parse(OLD))
        val again = access(store = PrefsVaultStateStore(context)) { null }
        assertEquals(RememberedVault(OLD, "Old.kdbx"), again.current())
        assertEquals(setOf(OLD), persisted().keys)
    }


    @Test
    fun `at start every persisted grant but the vault's and its key file's is released`() = runBlocking<Unit> {
        val grants = FakeUriGrants()
        val access = access(grants)
        access.choose(Uri.parse(OLD))
        grants.take(Uri.parse(KEY), UriGrants.READ)
        store.saveKeyFile(OLD, KEY, "vault.keyx")
        // An offer and a key file left behind by a process that ended before releasing them.
        grants.take(Uri.parse(NEW), UriGrants.READ_WRITE)
        grants.take(Uri.parse(STRAY), UriGrants.READ)
        access.releaseUnusedGrants()
        assertEquals(mapOf(OLD to UriGrants.READ_WRITE, KEY to UriGrants.READ), grants.held())
        assertTrue("release $NEW READ_WRITE" in grants.calls)
        assertTrue("release $STRAY READ" in grants.calls)
    }

    @Test
    fun `at start with no vault remembered every persisted grant is released, on the real resolver too`() {
        val grants = ResolverUriGrants(resolver)
        grants.take(Uri.parse(NEW), UriGrants.READ_WRITE)
        grants.take(Uri.parse(STRAY), UriGrants.READ)
        assertEquals(setOf(NEW, STRAY), persisted().keys)
        access.releaseUnusedGrants()
        assertTrue(persisted().isEmpty())
    }

    private companion object {
        const val STRAY = "content://drive/document/stray4"
        const val OLD = "content://drive/document/doc1"
        const val NEW = "content://drive/document/doc2"
        const val KEY = "content://drive/document/key3"
        const val THIRD = "content://drive/document/doc5"
        const val FOURTH = "content://drive/document/doc6"
        val NOW: java.time.Instant = java.time.Instant.ofEpochSecond(1_800_000_000)
    }

    private fun listed() = access.vaults.value.map { it.location }

    private fun takeKeyFile(vault: String, key: String = KEY) {
        ResolverUriGrants(resolver).take(Uri.parse(key), UriGrants.READ)
        store.saveKeyFile(vault, key, "vault.keyx")
    }

    // A listed vault with every kind of state, a stored key and two backups.
    private fun fill(vault: String, key: String = KEY) {
        choose(Uri.parse(vault))
        takeKeyFile(vault, key)
        store.saveKdfBaseline(vault, KdfSettings.AesKdf(700_000UL))
        store.saveWeakWarningDismissed(vault, KdfSettings.AesKdf(6_000UL))
        store.saveNewestSeen(vault, NOW)
        store.saveBiometricOfferShown(vault)
        store.saveBiometricNeedsKeyFile(vault, true)
        store.saveKeyFileUnlock(vault, true)
        runBlocking {
            keys.seal(vault, ByteArray(32) { 1 }) { Confirmation.Confirmed }
            backups.add(vault, byteArrayOf(1), BackupKind.OPENED)
            backups.add(vault, byteArrayOf(2), BackupKind.SAVED)
        }
    }

    private fun assertFilled(vault: String, key: String = KEY) {
        assertEquals(RememberedKeyFile(key, "vault.keyx"), store.keyFile(vault))
        assertEquals(KdfSettings.AesKdf(700_000UL), store.kdfBaseline(vault))
        assertEquals(KdfSettings.AesKdf(6_000UL), store.weakWarningDismissedFor(vault))
        assertEquals(NOW, store.newestSeen(vault))
        assertTrue(store.biometricOfferShown(vault) && store.biometricNeedsKeyFile(vault) && store.keyFileUnlock(vault))
        assertEquals(StoredKeyState.STORED, keys.state(vault))
        assertEquals(2, runBlocking { backups.list(vault) }.size)
        assertTrue(vault in persisted() && key in persisted())
    }

    @Test
    fun `choosing another file adds it as the current vault and changes nothing of the others`() {
        assertEquals(emptyList<String>(), listed())
        fill(OLD)
        assertEquals(ChooseResult.Chosen, choose(Uri.parse(NEW)))
        assertEquals(listOf(NEW, OLD), listed())
        assertEquals(ChooseResult.Chosen, choose(Uri.parse(THIRD)))
        assertEquals(listOf(THIRD, NEW, OLD), listed())
        assertEquals(THIRD, access.current()?.location)
        assertFilled(OLD)
        assertNull("the new vault starts with no key file", store.keyFile(THIRD))
    }

    // A pick of THIRD whose provider answers only after [meanwhile].
    private fun slowPick(meanwhile: (VaultFileAccess) -> Unit) {
        fill(OLD)
        choose(Uri.parse(NEW))
        lateinit var slow: VaultFileAccess
        slow = access(nameOf = {
            if (it.toString() == THIRD) meanwhile(slow)
            "name"
        })
        assertEquals(ChooseResult.Superseded, runBlocking { slow.choose(Uri.parse(THIRD)) })
        assertFalse(THIRD in listed())
        assertFalse("no grant stays", THIRD in persisted())
    }

    @Test
    fun `a switch while a pick waits for its provider drops the pick`() {
        slowPick { assertTrue(it.switchTo(OLD)) }
        assertEquals(listOf(OLD, NEW), listed())
    }

    @Test
    fun `the provider is asked for a picked file's name before the lock`() {
        val asked = mutableListOf<Boolean>()
        val asking = access(nameOf = {
            asked += store.grantChanges.isLocked
            "name"
        })
        assertEquals(ChooseResult.Chosen, runBlocking { asking.choose(Uri.parse(OLD)) })
        assertEquals(listOf(false), asked)
    }

    @Test
    fun `a cancelled pick changes nothing`() {
        slowPick { it.cancelPick() }
        assertEquals(listOf(NEW, OLD), listed())
    }

    @Test
    fun `with three vaults another file is refused before a grant is taken, a listed one is chosen`() {
        fill(OLD)
        choose(Uri.parse(NEW))
        choose(Uri.parse(THIRD))
        val before = persisted()
        assertEquals(ChooseResult.Full, choose(Uri.parse(FOURTH)))
        assertEquals(before, persisted())
        assertEquals(listOf(THIRD, NEW, OLD), listed())

        assertEquals(ChooseResult.Chosen, choose(Uri.parse(OLD)))
        assertEquals(listOf(OLD, THIRD, NEW), listed())
        assertNull("picking accepts settings refused as a downgrade", store.kdfBaseline(OLD))
        assertNull(store.newestSeen(OLD))
        assertEquals("the stored key and key file stay", StoredKeyState.STORED, keys.state(OLD))
        assertEquals(RememberedKeyFile(KEY, "vault.keyx"), store.keyFile(OLD))
    }

    @Test
    fun `switching makes a listed vault current and keeps its baseline and all other state`() {
        fill(OLD)
        choose(Uri.parse(NEW))
        assertTrue(access.switchTo(OLD))
        assertEquals(listOf(OLD, NEW), listed())
        assertFilled(OLD)
        assertFalse(access.switchTo(FOURTH))
        assertEquals(OLD, access.current()?.location)
    }

    @Test
    fun `removing a vault deletes everything kept for it, not the file, and nothing of the others`() = runBlocking<Unit> {
        fill(OLD)
        fill(NEW, STRAY)
        markers.set(OLD, "a", "b")
        assertTrue(access.savePending(OLD))
        assertFalse(access.savePending(NEW))
        assertEquals(RemoveResult.Removed, access.remove(OLD))
        assertEquals(listOf(NEW), listed())
        assertEquals(emptyList<Any>(), backups.list(OLD))
        assertEquals(StoredKeyState.NONE, keys.state(OLD))
        assertNull(markers.get(OLD))
        assertNull(store.keyFile(OLD))
        assertNull(store.kdfBaseline(OLD))
        assertNull(store.weakWarningDismissedFor(OLD))
        assertNull(store.newestSeen(OLD))
        assertFalse(store.biometricOfferShown(OLD) || store.biometricNeedsKeyFile(OLD) || store.keyFileUnlock(OLD))
        assertEquals(setOf(NEW, STRAY), persisted().keys)
        assertFilled(NEW, STRAY)
        assertEquals("gone already", RemoveResult.Refused, access.remove(OLD))
    }

    @Test
    fun `the current vault is not removed`() = runBlocking<Unit> {
        fill(OLD)
        assertEquals(RemoveResult.Refused, access.remove(OLD))
        assertFilled(OLD)
    }

    @Test
    fun `a backup that can't be deleted keeps the vault with its key and state, and a second removal finishes`() = runBlocking<Unit> {
        fill(OLD)
        choose(Uri.parse(NEW))
        backups.failDeletes = true
        assertEquals(RemoveResult.Failed, access.remove(OLD))
        assertEquals(listOf(NEW, OLD), listed())
        assertFilled(OLD)
        backups.failDeletes = false
        assertEquals(RemoveResult.Removed, access.remove(OLD))
        assertEquals(listOf(NEW), listed())
    }

    @Test
    fun `the list entry goes after the backups, the key and the marker, so a removal cut short can be repeated`() = runBlocking<Unit> {
        fill(OLD)
        choose(Uri.parse(NEW))
        val listedAt = mutableListOf<Boolean>()
        val watching = object : org.onekash.kashpass.vault.backup.SaveMarkerStore by markers {
            override fun clear(location: String) {
                assertEquals(emptyList<Any>(), runBlocking { backups.list(OLD) })
                assertEquals(StoredKeyState.NONE, keys.state(OLD))
                listedAt += OLD in listed()
                markers.clear(location)
            }
        }
        VaultFileAccess(ResolverUriGrants(resolver), store, Dispatchers.IO, keys, backups, watching) { null }.remove(OLD)
        assertEquals(listOf(true), listedAt)
    }

    @Test
    fun `while a vault is being removed it can't be switched to, and choosing it waits and adds it anew`() = runBlocking<Unit> {
        fill(OLD)
        choose(Uri.parse(NEW))
        backups.deleteAllGate = CompletableDeferred()
        val removal = async(start = CoroutineStart.UNDISPATCHED) { access.remove(OLD) }
        while ("deleteAll" !in backups.started) kotlinx.coroutines.delay(1)
        assertFalse(access.switchTo(OLD))
        val choice = async(start = CoroutineStart.UNDISPATCHED) { access.choose(Uri.parse(OLD)) }
        kotlinx.coroutines.delay(20)
        assertEquals("the choice waits", NEW, access.current()?.location)
        backups.deleteAllGate!!.complete(Unit)
        assertEquals(RemoveResult.Removed, removal.await())
        assertEquals(ChooseResult.Chosen, choice.await())
        assertEquals(listOf(OLD, NEW), listed())
        assertEquals(true to true, persisted()[OLD])
        assertNull(store.keyFile(OLD))
    }

    @Test
    fun `a key file two vaults share keeps its grant until the last of them goes`() = runBlocking<Unit> {
        fill(OLD)
        fill(NEW)
        choose(Uri.parse(THIRD))
        access.remove(OLD)
        assertEquals(true to false, persisted()[KEY])
        access.remove(NEW)
        assertEquals(setOf(THIRD), persisted().keys)
    }

    @Test
    fun `a removed vault that is another's key file keeps reading and loses writing`() = runBlocking<Unit> {
        choose(Uri.parse(OLD))
        choose(Uri.parse(NEW))
        store.saveKeyFile(NEW, OLD, "Old.kdbx")
        assertEquals(RemoveResult.Removed, access.remove(OLD))
        assertEquals(mapOf(OLD to (true to false), NEW to (true to true)), persisted())
        // The vault whose key file was a listed vault too leaves that vault's grant.
        choose(Uri.parse(OLD))
        assertEquals(RemoveResult.Removed, access.remove(NEW))
        assertEquals(mapOf(OLD to (true to true)), persisted())
    }

    @Test
    fun `at start and after an offer every listed vault and key file keeps its grant`() = runBlocking<Unit> {
        fill(OLD)
        fill(NEW, STRAY)
        ResolverUriGrants(resolver).take(Uri.parse(FOURTH), UriGrants.READ_WRITE)
        for (uri in listOf(OLD, KEY, NEW, STRAY)) access.releaseOffered(Uri.parse(uri))
        access.releaseUnusedGrants()
        assertEquals(setOf(OLD, KEY, NEW, STRAY), persisted().keys)
    }

    @Test
    fun `a location with a line feed is refused with no grant taken`() = runBlocking<Unit> {
        val odd = Uri.parse("content://drive/a\nb")
        assertEquals(ChooseResult.Failed, access.choose(odd))
        assertFalse(access.takeOffered(odd))
        assertTrue(persisted().isEmpty())
    }

    @Test
    fun `an unlock records when the vault was last opened`() {
        choose(Uri.parse(OLD))
        access.recordOpened(OLD)
        assertEquals(listOf(NOW), access.vaults.value.map { it.openedAt })
    }

    @Test
    fun `a removal is written to disk before the grants go`() = runBlocking<Unit> {
        fill(OLD)
        choose(Uri.parse(NEW))
        val events = mutableListOf<String>()
        // Records how each change is written: apply returns before the file is, commit after.
        var diskFull = false
        fun <T : Any> recording(real: T, type: Class<T>): T = type.cast(
            java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
                if (method.name == "apply" || method.name == "commit") events += method.name
                val result = method.invoke(real, *(args ?: emptyArray()))
                when {
                    method.name == "edit" -> recording(result as android.content.SharedPreferences.Editor, android.content.SharedPreferences.Editor::class.java)
                    result === real -> proxy
                    method.name == "commit" && diskFull -> false
                    else -> result
                }
            },
        )!!
        val watched = object : android.content.ContextWrapper(context) {
            override fun getApplicationContext() = this
            override fun getSharedPreferences(name: String, mode: Int) =
                recording(super.getSharedPreferences(name, mode), android.content.SharedPreferences::class.java)
        }
        val real = ResolverUriGrants(resolver)
        val grants = object : UriGrants by real {
            override fun release(uri: Uri, flags: Int) {
                events += "release"
                real.release(uri, flags)
            }
        }
        assertEquals(RemoveResult.Removed, access(grants, PrefsVaultStateStore(watched)).remove(OLD))
        assertEquals("$events", "commit", events[events.indexOf("release") - 1])
        // With a list that didn't reach the disk the grants stay for a restart to use or release.
        choose(Uri.parse(THIRD))
        events.clear()
        diskFull = true
        access(grants, PrefsVaultStateStore(watched)).remove(NEW)
        assertFalse("$events", "release" in events)
    }

    @Test
    fun `a provider that doesn't answer in time gives no name, one that does gives its name`() = runBlocking<Unit> {
        val gate = java.util.concurrent.CountDownLatch(1)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
        val names = VaultFileAccess.answeredInTime(scope, java.time.Duration.ofMillis(200)) {
            if (it.toString() == OLD) gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
            "Name.kdbx"
        }
        try {
            assertNull(names(Uri.parse(OLD)))
            assertEquals("Name.kdbx", names(Uri.parse(NEW)))
        } finally {
            gate.countDown()
        }
    }

    @Test
    fun `a name keeps no control, direction or invisible characters and at most 255, also one already stored`() = runBlocking<Unit> {
        val cases = mapOf(
            "Pass\u200Bwords\u202E.kdbx" to "Passwords.kdbx",
            "a\n\n\u2028b\t.kdbx" to "ab.kdbx",
            "كلمات المرور.kdbx" to "كلمات المرور.kdbx",
            "W".repeat(12_000) to "W".repeat(255),
            // A character outside the basic plane is not cut in half.
            "ab" + "\uD83D\uDD11".repeat(200) to "ab" + "\uD83D\uDD11".repeat(126),
            "\u200B\n" to "doc2",
        )
        for ((given, shown) in cases) {
            names[NEW] = given
            choose(Uri.parse(NEW))
            assertEquals(if (shown == "doc2") Uri.parse(NEW).lastPathSegment else shown, access.current()?.displayName)
            store.saveVault(OLD, given)
            store.saveKeyFile(OLD, KEY, given)
            assertEquals(shown.takeIf { it != "doc2" }.orEmpty(), store.vault()?.displayName)
            assertEquals(shown.takeIf { it != "doc2" }.orEmpty(), store.keyFile(OLD)?.displayName)
        }
    }
}
