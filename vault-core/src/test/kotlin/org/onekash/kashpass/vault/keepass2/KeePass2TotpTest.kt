package org.onekash.kashpass.vault.keepass2

import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.onekash.kashpass.vault.doc.ContainerRig
import org.onekash.kashpass.vault.doc.FieldText
import org.onekash.kashpass.vault.doc.GroupView
import org.onekash.kashpass.vault.doc.Uuids
import org.onekash.kashpass.vault.doc.VaultXmlCodec
import org.onekash.kashpass.vault.doc.open
import org.onekash.kashpass.vault.fixtures.Fixtures
import org.onekash.kashpass.vault.fixtures.TestFiles
import org.onekash.kashpass.vault.fixtures.VaultFile
import org.onekash.kashpass.vault.otp.OtpKey
import org.onekash.kashpass.vault.otp.OtpReading

/**
 * KashPass shows a one-time code for an entry exactly when KeePass 2's `{TIMEOTP}` gives one
 * (`keepass2-read.sh --totp`, which runs KeePassLib's own code generator on the secret the pinned
 * KeePass 2 source's own GetOtpSecret reads), and the same code, compared by HMAC under a per-run
 * key at several times including both sides of a period boundary. A code KashPass makes from an
 * `otp` link alone has no KeePass 2 counterpart and counts as no code here. The fixtures are the
 * one-time code fixture as written by KeePass 2 and as saved by KashPass after setting up codes.
 * Runs with -Pkashpass.keepass2 only.
 */
@EnabledIfSystemProperty(named = KeePass2Run.PROPERTY, matches = "true")
class KeePass2TotpTest {

    private val times = listOf(59L, 1_111_111_109L, 1_766_000_009L, 1_766_000_010L, 1_766_000_039L, 1_766_000_040L, 2_000_000_000L)

    @Test
    fun `every entry gives the code KeePass 2 gives, or none where it gives none`() {
        val fixture = Fixtures.file(Fixtures.named(Fixtures.TOTP))
        val ids = CompanionRig.open(fixture).document.let { document ->
            val titles = HashMap<String, String>()
            fun walk(group: GroupView) {
                for (entry in group.entries()) titles[entry.fields().last { it.key == "Title" }.value.let(::text)] = Uuids.format(entry.uuid!!)
                for (child in group.groups()) walk(child)
            }
            walk(document.rootGroup)
            titles
        }
        val saved = CompanionRig.run(
            fixture,
            listOf(
                CompanionOp.SetOtp(ids.getValue("Base32 default"), "otpauth://totp/?secret=MZXW6YTBOI&digits=7&period=45&algorithm=SHA512"),
                CompanionOp.SetOtp(ids.getValue("Otp link only"), "otpauth://totp/?secret=jbswy3dpehpk3pxp===="),
                CompanionOp.SetOtp(ids.getValue("No one-time code"), "otpauth://totp/?secret=JBSWY3DPEHPK3PXP"),
            ),
            Instant.parse("2026-12-20T12:00:00Z"),
            "kashpass-set-up.kdbx",
        )
        val files = listOf(fixture, saved)
        val key = KeePass2Run.newKey()
        val keepass = KeePass2Run.keepass2Totp(files, key, times)
        val problems = mutableListOf<String>()
        for (f in files) {
            val ours = kashPass(f, key)
            val theirs = keepass.getValue(f.name)
            if (ours.keys != theirs.keys) problems += "${f.name}: entries or times differ: ${ours.keys.symmetricDifference(theirs.keys).take(5)}"
            for ((k, mac) in ours) if (theirs[k] != mac) problems += "${f.name} ${k.first} at ${k.second}: KashPass ${mac ?: "no code"}, KeePass 2 ${theirs[k] ?: "no code"}"
            assertTrue(ours.values.count { it != null } >= 10 * times.size, "${f.name}: too few codes to compare")
        }
        if (problems.isNotEmpty()) fail("${problems.size} differences:\n" + problems.take(30).joinToString("\n"))
        assertEquals(emptyList(), problems)
    }

    // KashPass's code per entry UUID (upper-case hex) and time, as an HMAC, or null.
    private fun kashPass(f: VaultFile, key: ByteArray): Map<Pair<String, Long>, String?> {
        val document = VaultXmlCodec.open(f.bytes, TestFiles.credentials(f), ContainerRig.LIMITS)
        val out = HashMap<Pair<String, Long>, String?>()
        fun walk(group: GroupView) {
            for (entry in group.entries()) {
                val uuid = entry.uuid ?: Uuids.ZERO
                val hex = "%016X%016X".format(uuid.mostSignificantBits, uuid.leastSignificantBits)
                val fields = LinkedHashMap<String, FieldText>()
                for (field in entry.fields()) fields[field.key] = field.value
                val code = (OtpKey.read(fields) as? OtpReading.Code)?.takeIf { it.keyField != OtpKey.OTP }
                for (t in times) out[hex to t] = code?.let { KeePass2Report.mac(key, it.spec.code(t).toByteArray(Charsets.UTF_8)) }
            }
            for (child in group.groups()) walk(child)
        }
        walk(document.rootGroup)
        return out
    }

    private fun text(value: FieldText) = when (value) {
        is FieldText.Plain -> value.text
        is FieldText.Protected -> value.value.reveal()
    }

    private fun <T> Set<T>.symmetricDifference(other: Set<T>) = (this - other) + (other - this)
}
