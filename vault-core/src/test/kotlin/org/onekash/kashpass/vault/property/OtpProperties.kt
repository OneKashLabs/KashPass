package org.onekash.kashpass.vault.property

import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.element
import io.kotest.property.checkAll
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.onekash.kashpass.vault.doc.FieldText
import org.onekash.kashpass.vault.doc.ProtectedText
import org.onekash.kashpass.vault.fuzz.ContentTargets
import org.onekash.kashpass.vault.fuzz.FuzzSeeds
import org.onekash.kashpass.vault.otp.OtpAlgorithm
import org.onekash.kashpass.vault.otp.OtpInput
import org.onekash.kashpass.vault.otp.OtpKey
import org.onekash.kashpass.vault.otp.OtpReading
import org.onekash.kashpass.vault.testing.Generators
import org.onekash.kashpass.vault.testing.PropertyRuns

/** One-time codes for random keys, settings and links, against the JDK's HMAC and Base64. */
class OtpProperties {

    private class Case(val key: ByteArray, val digits: Int, val period: Long, val algorithm: OtpAlgorithm, val time: Long, val seed: Int) {
        override fun toString() = "Case(${key.size} bytes, $digits, $period, $algorithm, at $time, seed $seed)"
    }

    private val cases: Arb<Case> = arbitrary { rs ->
        val r = rs.random
        Case(
            r.nextBytes(if (r.nextInt(4) == 0) r.nextInt(1, 200) else r.nextInt(1, 40)), r.nextInt(6, 9), listOf(1L, 30L, 60L, 86_400L, r.nextLong(1, 86_401)).random(r),
            OtpAlgorithm.entries.random(r), listOf(0L, 59L, r.nextLong(0, 1L shl 33), r.nextLong(0, 1L shl 33)).random(r), r.nextInt(),
        )
    }

    // RFC 6238 over the JDK's HMAC.
    private fun expected(c: Case): String {
        val name = "Hmac" + c.algorithm.name
        val hash = Mac.getInstance(name).apply { init(SecretKeySpec(c.key, name)) }.doFinal(ByteBuffer.allocate(8).putLong(c.time / c.period).array())
        val number = ByteBuffer.wrap(hash).getInt(hash.last().toInt() and 0xF) and Int.MAX_VALUE
        return BigDecimal(number).remainder(BigDecimal.TEN.pow(c.digits)).toPlainString().padStart(c.digits, '0')
    }

    private fun base32(key: ByteArray): String =
        key.joinToString("") { (it.toInt() and 0xFF).toString(2).padStart(8, '0') }.chunked(5).joinToString("") { "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[it.padEnd(5, '0').toInt(2)].toString() }

    private fun anyCase(text: String, r: Random) = text.map { if (r.nextBoolean()) it.lowercaseChar() else it }.joinToString("")

    private fun code(reading: OtpReading?, time: Long): String = (reading as OtpReading.Code).spec.code(time)

    @Test
    fun `a key stored in any encoding gives the code the JDK's HMAC gives`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(1_000), cases) { c ->
            val r = Random(c.seed)
            val encoded = base32(c.key)
            val secrets = listOf(
                OtpKey.SECRET_HEX to anyCase(c.key.toHexString(), r),
                OtpKey.SECRET_BASE32 to anyCase(encoded, r).let { if (r.nextBoolean()) it.padEnd((it.length + 7) / 8 * 8, '=') else it },
                OtpKey.SECRET_BASE64 to Base64.getMimeEncoder(4 * r.nextInt(1, 20), "\r\n".toByteArray()).encodeToString(c.key),
            )
            val settings = mapOf(
                OtpKey.LENGTH to "${c.digits}", OtpKey.PERIOD to "${c.period}",
                OtpKey.ALGORITHM to mapOf(OtpAlgorithm.SHA1 to "HMAC-SHA-1", OtpAlgorithm.SHA256 to "HMAC-SHA-256", OtpAlgorithm.SHA512 to "HMAC-SHA-512").getValue(c.algorithm),
            ).mapValues { FieldText.Plain(it.value) }
            for ((field, text) in secrets) {
                assertEquals(expected(c), code(OtpKey.read(settings + (field to FieldText.Protected(ProtectedText.of(text)))), c.time), field)
            }
        }
    }

    @Test
    fun `a typed key with spaces, hyphens and either case makes the same codes`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(500), cases) { c ->
            val r = Random(c.seed)
            val typed = anyCase(base32(c.key), r).chunked(r.nextInt(1, 9)).joinToString(listOf(" ", "-", " - ", "").random(r))
            val input = OtpInput.parse(typed)
            assertTrue(input is OtpInput.Valid, "$input")
            val setup = input.setup.with(c.digits, c.period, c.algorithm)
            assertEquals(expected(c), setup.spec().code(c.time))
        }
    }

    @Test
    fun `a setup link reads back its label, issuer, key and settings, in the editor and in an entry`() = runBlocking<Unit> {
        checkAll(PropertyRuns.config(1_000), cases, Generators.safeText, Generators.safeText) { c, issuerText, accountText ->
            val r = Random(c.seed)
            val issuer = issuerText.replace(":", "").trim()
            val account = accountText.replace(":", "").trim()
            fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
            val parameters = listOf(
                "secret=${base32(c.key)}", "digits=${c.digits}", "period=${c.period}", "algorithm=${anyCase(c.algorithm.name, r)}", "issuer=${encode(issuer)}",
            ).shuffled(r).map { if (r.nextBoolean()) it.substringBefore('=').uppercase() + "=" + it.substringAfter('=') else it }
            val link = "otpauth://totp/${encode(issuer)}:${encode(account)}?" + parameters.joinToString("&")
            val input = OtpInput.parse(link)
            assertTrue(input is OtpInput.Valid && input.fromLink, "$input")
            assertEquals(issuer.ifEmpty { null } to account.ifEmpty { null }, input.issuer to input.account)
            assertEquals(expected(c), input.setup.spec().code(c.time))
            assertEquals(expected(c), code(OtpKey.read(mapOf(OtpKey.OTP to FieldText.Plain(link))), c.time))
            assertEquals(expected(c), code(OtpKey.read(ContentTargets.savedFields(input.setup)), c.time))
        }
    }

    @Test
    fun `a damaged link, key or field keeps the rules of the one-time code checks`() = runBlocking<Unit> {
        val seeds = FuzzSeeds.otps.map { String(it) }
        checkAll(PropertyRuns.config(3_000), Arb.element(seeds), Generators.anyText, arbitrary { it.random.nextInt() }) { seed, text, n ->
            val r = Random(n)
            val from = r.nextInt(seed.length + 1)
            ContentTargets.otp(seed.take(from) + text.take(r.nextInt(4)) + seed.drop(from + r.nextInt(3)))
            ContentTargets.otp(text)
        }
    }
}
