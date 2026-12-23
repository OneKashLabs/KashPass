package org.onekash.kashpass.vault.keepass2

import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.onekash.kashpass.vault.doc.DocumentIds
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.edit.EntryEdits
import org.onekash.kashpass.vault.edit.EntryGroups
import org.onekash.kashpass.vault.edit.EntryTags
import org.onekash.kashpass.vault.edit.GroupChoice
import org.onekash.kashpass.vault.edit.Place
import org.onekash.kashpass.vault.fixtures.Fixtures
import org.onekash.kashpass.vault.fixtures.VaultFile
import org.onekash.kashpass.vault.index.EntryHistory
import org.onekash.kashpass.vault.xml.XmlElement

/**
 * What the editor and the entry sheet read of a vault equals KeePass 2's reading of the same file:
 * every entry's group, the groups to choose from, every entry's tags and the vault's tags, and the
 * passwords an entry had with the time each was replaced. The files are every fixture, KashPass's
 * saves of them with each organizing change ([KeePass2Files.organizedSave]), and vaults KeePass 2
 * itself tagged, grouped, moved and edited. KeePass 2's side is its hashed XML export; tags are
 * compared without their order, which the export's one hash per entry also covers. Writes
 * organize-read.md to [KeePass2Files.reportDir]. Runs with -Pkashpass.keepass2 only.
 */
@EnabledIfSystemProperty(named = KeePass2Run.PROPERTY, matches = "true")
class KeePass2OrganizeReadTest {

    private val key = KeePass2Run.newKey()
    private val seen = sortedMapOf<String, Int>()
    private fun hash(text: String) = KeePass2Report.mac(key, text.encodeToByteArray())
    private fun saw(what: String, n: Int = 1) = seen.merge(what, n, Int::plus)

    @Test
    fun `groups, tags and previous passwords read as KeePass 2 reads them`() {
        val fixtures = Fixtures.kdbx4Opening.map { Fixtures.file(it) }
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val saves = fixtures.map { KeePass2Files.organizedSave(it, now) }
        val files = fixtures + saves
        val exports = KeePass2Run.keepass2XmlOpened(files, key)
        val problems = files.flatMap { check(it, exports.getValue(it.name)) }.toMutableList()

        val inputs = ReplayInputs.all.map { it.file }
        val cases = inputs.map { KeePass2Run.ReplayCase("read-${it.name}", it, OPS) }
        val replayed = KeePass2Run.keepass2Replay(cases, key)
        for (c in cases) replayed.getValue(c.name).let { problems += check(VaultFile(c.name, it.file.readBytes()), it.xml) }

        KeePass2Files.writeReport(
            "organize-read.md",
            "# Groups, tags and previous passwords: KashPass and KeePass 2\n\n${files.size + cases.size} files. Compared: $seen\n\n" +
                if (problems.isEmpty()) "No problems.\n" else "Problems (${problems.size}):\n\n" + KeePass2Files.bullets(problems) + "\n",
        )
        if (problems.isNotEmpty()) fail("${problems.size} problems:\n" + problems.take(20).joinToString("\n"))
        for (what in listOf("in a group", "at the top level", "in the bin", "two or more tags", "previous passwords", "repeated old password")) {
            assertTrue((seen[what] ?: 0) > 0, "no file shows: $what ($seen)")
        }
    }

    private fun check(file: VaultFile, theirs: KeePassXml): List<String> {
        val document = CompanionRig.open(file).document
        val problems = mutableListOf<String>()
        fun same(what: String, ours: Any?, keePass: Any?) {
            if (ours != keePass) problems += "${file.name}: $what: KashPass $ours, KeePass 2 $keePass"
        }
        val bin = theirs.bin()
        fun binned(e: XmlElement) = bin != null && KeePassXml.inside(e, bin)

        val groupUuids = DocumentIds.groups(document).mapValues { (_, g) -> g.child("UUID")!!.text() }
        val choices = EntryEdits.groups(document)
        same("groups", choices.map { groupUuids.getValue(it.id) to pathOf(document, it) }, theirs.groups().values.filterNot(::binned).map { KeePassXml.uuid(it) to path(it, theirs.rootGroup()) })
        same("top level", choices.filter { it.isTopLevel }.map { groupUuids[it.id] }, listOf(KeePassXml.uuid(theirs.rootGroup())))
        saw("groups", choices.size)

        val ids = DocumentIds.entries(document).entries.associate { (id, e) -> e.child("UUID")!!.text() to id }
        same("entries", ids.keys, theirs.entries().keys)
        val inUse = sortedSetOf<String>()
        for ((uuid, entry) in theirs.entries()) {
            val id = ids[uuid] ?: continue
            val place = EntryGroups.placeOf(document, id)
            val expected = when {
                binned(entry) -> "bin"
                entry.parent === theirs.rootGroup() -> "top"
                else -> KeePassXml.uuid(entry.parent!!)
            }
            same("$uuid is in", when (place) { Place.InRecycleBin -> "bin"; is Place.InGroup -> place.id?.let(groupUuids::get) ?: "top"; null -> "nowhere" }, expected)
            saw(when (expected) { "bin" -> "in the bin"; "top" -> "at the top level"; else -> "in a group" })

            val tags = EntryEdits.draftOf(document, id)!!.tags!!
            val theirTags = entry.child("Tags")?.text()?.trim() ?: hash("")
            if (orders(tags).none { hash(it.joinToString(";")) == theirTags }) problems += "${file.name}: $uuid: KeePass 2 reads other tags than ${tags.size} of KashPass's"
            if (tags.size > 1) saw("two or more tags")
            if (!binned(entry)) inUse += tags

            val ours = EntryHistory.previousPasswords(document, id).map { hash(it.password.reveal()) to it.until }
            val versions = KeePassXml.history(entry).sortedBy { modified(it) } + entry
            same("$uuid previous passwords", ours, previous(versions))
            if (ours.isNotEmpty()) saw("previous passwords", ours.size)
            if (versions.map(::password).let { it.size > it.toSet().size } && ours.isNotEmpty()) saw("repeated old password")
        }
        // Each entry's tags match KeePass 2's by now, so their union is what KeePass 2 has.
        same("the vault's tags", EntryTags.of(document).toSet(), inUse.toSet())
        return problems
    }

    // Each password but the current and the empty one, with the time of the version after its
    // last use, the latest first.
    private fun previous(versions: List<XmlElement>): List<Pair<String, Instant>> {
        val last = LinkedHashMap<String, Int>()
        versions.dropLast(1).forEachIndexed { i, v -> last[password(v)] = i }
        return last.filterKeys { it != password(versions.last()) && it != hash("") }.entries.sortedByDescending { it.value }.map { (p, i) -> p to modified(versions[i + 1]) }
    }

    private fun password(e: XmlElement) = KeePassXml.field(e, "Password") ?: hash("")

    private fun modified(e: XmlElement): Instant = Instant.parse(e.child("Times")!!.child("LastModificationTime")!!.text().trim())

    // The names from below the top level down to [group], as KeePass 2 has them, hashed.
    private fun path(group: XmlElement, root: XmlElement): List<String> =
        generateSequence(group) { it.parent }.takeWhile { it !== root && it.name == "Group" }.map { it.child("Name")!!.text().trim() }.toList().asReversed()

    // The same names as the editor shows them: [choice]'s label joins them, and its depth is
    // their number.
    private fun pathOf(document: VaultDocument, choice: GroupChoice): List<String> {
        val groups = DocumentIds.groups(document)
        val names = generateSequence(groups.getValue(choice.id)) { it.parent }.takeWhile { it.name == "Group" }
            .map { it.child("Name")!!.text() }.toList().dropLast(1).asReversed()
        if (!choice.isTopLevel) assertEquals(names.joinToString(" / ") to names.size, choice.label to choice.depth)
        return names.map(::hash)
    }

    private fun orders(tags: List<String>): List<List<String>> =
        if (tags.size < 2) listOf(tags) else tags.indices.flatMap { i -> orders(tags - tags[i]).map { listOf(tags[i]) + it } }

    private companion object {
        // What a person does in KeePass 2, with tags typed untidily and a password used twice.
        val OPS = listOf(
            CompanionOp.Edit(ReplayInputs.OTHER, "Password", "one"),
            CompanionOp.Edit(ReplayInputs.OTHER, "Password", "two"),
            CompanionOp.Edit(ReplayInputs.OTHER, "Password", "one"),
            CompanionOp.Edit(ReplayInputs.OTHER, "Password", "three"),
            CompanionOp.SetTags(ReplayInputs.OTHER, "zeta;  Alpha,,alpha ;tag 10,tag 2"),
            CompanionOp.AddGroup(CompanionOp.ADDED_GROUP, "Grüße / two"),
            CompanionOp.Move(ReplayInputs.OTHER, CompanionOp.ADDED_GROUP),
            CompanionOp.Move(ReplayInputs.MAIN, ReplayInputs.MAILBOX),
        )
    }
}
