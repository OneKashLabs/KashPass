package org.onekash.kashpass.vault.keepass2

import java.time.Instant
import java.time.format.DateTimeFormatter
import org.onekash.kashpass.vault.xml.XmlElement
import org.onekash.kashpass.vault.xml.XmlText

/**
 * The written expectation of the export diff: applies [CompanionOp]s to KeePass 2's hashed export
 * of the input as KeePass 2's own UI steps change its model, so that the result equals KeePass 2's
 * export of the file KashPass saved. Values are hashed under the run key, as the exporter hashes
 * them. A history trim by HistoryMaxSize is not predicted: KeePass 2 sizes history by plaintext
 * lengths the export hashes, so a test leaves that entry's history out of the comparison. A new
 * entry or recycle bin gets ExpiryTime = the time of the action, as KashPass writes it; KeePass 2
 * writes the time it started instead, a listed difference
 * ([CompanionComparison.NEW_OBJECT_EXPIRY]).
 */
internal class ExpectedChange(private val key: ByteArray, private val now: Instant) {

    private val time = DateTimeFormatter.ISO_INSTANT.format(now)

    /** Returns the hex HMAC-SHA-256 the exporter writes for [value]. */
    fun hash(value: String): String = KeePass2Report.mac(key, value.encodeToByteArray())

    /** Returns a copy of [input] with [ops] applied in order. */
    fun apply(input: KeePassXml, ops: List<CompanionOp>): KeePassXml {
        val xml = input.copy()
        val kdbx41 = KeePassXml.isKdbx41(input)
        for (op in ops) {
            when (op) {
                CompanionOp.NoEdit -> Unit
                is CompanionOp.Edit -> edit(xml, op)
                is CompanionOp.Add -> add(xml, op)
                is CompanionOp.Delete -> delete(xml, op.entry, kdbx41)
                is CompanionOp.DeleteCustomData -> error("KashPass offers no custom data editing")
                is CompanionOp.SetOtp -> setOtp(xml, op)
                is CompanionOp.SetTags -> entryDialog(xml, op.entry) { it.child("Tags")!!.setText(hash(tagText(op.tags))) }
                is CompanionOp.AddGroup -> addGroup(xml, op)
                is CompanionOp.Move -> move(xml, op, kdbx41)
                is CompanionOp.RemoveOtp -> entryDialog(xml, op.entry) { entry -> OTP_FIELDS.forEach { removeString(entry, it) }; removeOlderOtp(entry) }
            }
            renumberPool(xml)
        }
        return xml
    }

    // The entry dialog with one standard field set ([entryDialog]).
    private fun edit(xml: KeePassXml, op: CompanionOp.Edit) = entryDialog(xml, op.entry) { entry ->
        val string = entry.children("String").firstOrNull { it.child("Key")?.text() == op.field }
            ?: XmlElement("String").also { s ->
                s.append(leaf("Key", op.field))
                s.append(XmlElement("Value").also { if (op.field == "Password") it.setAttribute("ProtectInMemory", "True") })
                entry.append(s)
            }
        string.child("Value")!!.setText(hash(op.value))
    }

    // A one-time code set up from a label-less totp link: TimeOtp-Secret-Base32 protected with
    // the link's secret as written, the settings fields only when not 6, 30 and HMAC-SHA-1, every
    // other key field removed.
    private fun setOtp(xml: KeePassXml, op: CompanionOp.SetOtp) = entryDialog(xml, op.entry) { entry ->
        val query = op.link.substringAfter('?').split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        OTP_FIELDS.forEach { removeString(entry, it) }
        removeOlderOtp(entry)
        setString(entry, "TimeOtp-Secret-Base32", query.getValue("secret"), protect = true)
        query["digits"]?.takeIf { it != "6" }?.let { setString(entry, "TimeOtp-Length", it, protect = false) }
        query["period"]?.takeIf { it != "30" }?.let { setString(entry, "TimeOtp-Period", it, protect = false) }
        query["algorithm"]?.uppercase()?.takeIf { it != "SHA1" }?.let { setString(entry, "TimeOtp-Algorithm", "HMAC-SHA-" + it.removePrefix("SHA"), protect = false) }
    }

    private fun removeString(entry: XmlElement, key: String) {
        entry.children("String").filter { it.child("Key")?.text() == key }.forEach { entry.remove(it) }
    }

    private fun removeOlderOtp(entry: XmlElement) {
        for (key in listOf("TOTP Seed", "TOTP Settings", "TimeOtp-Secret", "TimeOtp-Secret-Hex", "TimeOtp-Secret-Base64")) removeString(entry, key)
        // The export holds an HMAC, not the text, so the input's otp text comes from [otpTexts].
        val otp = entry.children("String").firstOrNull { it.child("Key")?.text() == "otp" } ?: return
        val text = otpTexts[otp.child("Value")?.text()?.trim()] ?: return
        val t = text.trim()
        if (t.startsWith("otpauth://", ignoreCase = true) || t.startsWith("key=", ignoreCase = true) || t.contains("&key=", ignoreCase = true)) entry.remove(otp)
    }

    private fun setString(entry: XmlElement, key: String, value: String, protect: Boolean) {
        removeString(entry, key)
        entry.append(XmlElement("String").also { s ->
            s.append(leaf("Key", key))
            s.append(leaf("Value", hash(value)).also { if (protect) it.setAttribute("ProtectInMemory", "True") })
        })
    }

    /** The inputs' otp field texts by their HMAC, so [removeOlderOtp] can test them. */
    private val otpTexts = HashMap<String, String>()

    /** Lets [removeOlderOtp] recognize [texts] as otp field values. */
    fun knowOtpTexts(texts: Collection<String>) {
        for (t in texts) otpTexts[hash(t)] = t
    }

    // KeePass 2's entry dialog save around [change], when it changes the entry: a copy without
    // History appended to the history, LastModificationTime and LastAccessTime now and one more
    // use, then the history trimmed by item count, oldest LastModificationTime first.
    private fun entryDialog(xml: KeePassXml, uuid: String, change: (XmlElement) -> Unit) {
        val entry = xml.entries()[uuid] ?: error("no entry $uuid")
        val snapshot = KeePassXml.copyOf(entry)
        snapshot.child("History")?.let { snapshot.remove(it) }
        change(entry)
        // A dialog closed with nothing changed leaves the entry as it was: no history, no times.
        val after = KeePassXml.copyOf(entry).also { e -> e.child("History")?.let { e.remove(it) } }
        if (KeePassXml(after).flat() == KeePassXml(snapshot).flat()) return
        val history = entry.child("History") ?: XmlElement("History").also { entry.append(it) }
        clearText(history)
        history.append(snapshot)
        val times = entry.child("Times")!!
        times.child("LastModificationTime")!!.setText(time)
        times.child("LastAccessTime")!!.setText(time)
        bump(times)
        val max = xml.meta().child("HistoryMaxItems")?.text()?.trim()?.toIntOrNull() ?: 10
        if (max >= 0) {
            while (KeePassXml.history(entry).size > max) {
                val oldest = KeePassXml.history(entry).minBy { Instant.parse(it.child("Times")!!.child("LastModificationTime")!!.text().trim()) }
                history.remove(oldest)
            }
        }
    }

    // KeePass 2's Add Entry: icon from the group (a key for a folder icon, an email icon for an
    // email box), its custom icon, the vault's default user name, every time now, usage count 1;
    // appended after the group's last entry.
    private fun add(xml: KeePassXml, op: CompanionOp.Add) {
        val group = op.group?.let { xml.groups()[it] ?: error("no group $it") } ?: xml.rootGroup()
        val entry = XmlElement("Entry")
        entry.append(leaf("UUID", op.uuid))
        val icon = group.child("IconID")!!.text().trim().toInt()
        entry.append(leaf("IconID", (if (icon in setOf(48, 49, 50)) 0 else if (icon == 25) 19 else icon).toString()))
        group.child("CustomIconUUID")?.let { entry.append(leaf("CustomIconUUID", it.text().trim())) }
        entry.append(leaf("ForegroundColor", ""))
        entry.append(leaf("BackgroundColor", ""))
        entry.append(leaf("OverrideURL", hash("")))
        entry.append(leaf("Tags", hash(tagText(op.tags))))
        entry.append(newTimes(usage = 1))
        val userName = xml.meta().child("DefaultUserName")!!.text().trim()
        for ((k, v) in listOf("Notes" to hash(op.notes), "Password" to hash(op.password), "Title" to hash(op.title), "URL" to hash(op.url), "UserName" to userName)) {
            val value = leaf("Value", v).also { if (k == "Password") it.setAttribute("ProtectInMemory", "True") }
            entry.append(XmlElement("String").also { it.append(leaf("Key", k)); it.append(value) })
        }
        entry.append(XmlElement("AutoType").also { it.append(leaf("Enabled", "True")); it.append(leaf("DataTransferObfuscation", "0")) })
        entry.append(leaf("History", hash("")))
        insertEntry(group, entry)
    }

    // KeePass 2's delete: to the bin when it is on and the entry is outside it (creating the bin
    // when there is none), else permanently with one DeletedObject.
    private fun delete(xml: KeePassXml, uuid: String, kdbx41: Boolean) {
        val entry = xml.entries()[uuid] ?: error("no entry $uuid")
        val parent = entry.parent!!
        val meta = xml.meta()
        val enabled = meta.child("RecycleBinEnabled")?.text()?.trim().equals("True", ignoreCase = true)
        var bin = xml.bin()
        val inBin = bin != null && KeePassXml.inside(parent, bin)
        if (!enabled || inBin) {
            parent.remove(entry)
            val root = xml.root.child("Root")!!
            val deleted = root.child("DeletedObjects") ?: XmlElement("DeletedObjects").also { root.append(it) }
            clearText(deleted)
            deleted.append(XmlElement("DeletedObject").also { it.append(leaf("UUID", uuid)); it.append(leaf("DeletionTime", time)) })
            return
        }
        if (bin == null) bin = newBin(xml)
        parent.remove(entry)
        insertEntry(bin, entry)
        val times = entry.child("Times")!!
        times.child("LocationChanged")!!.setText(time)
        if (kdbx41) setPreviousParent(entry, KeePassXml.uuid(parent))
        // The entry, then its new parent groups: LastAccessTime now and one more use.
        for (e in generateSequence(entry) { it.parent }.filter { it.name == "Entry" || it.name == "Group" }) {
            val t = e.child("Times")!!
            t.child("LastAccessTime")!!.setText(time)
            bump(t)
        }
    }

    // KeePass 2's tags box as it is saved: split, trimmed, no duplicates, sorted. The parity tests
    // use tags that sort the same with and without case and numbers.
    private fun tagText(text: String) = text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted().joinToString(";")

    // KeePass 2's Add Group on the top level, its dialog closed with OK: a folder icon, every time
    // now, one use, inherited settings; the top level expanded.
    private fun addGroup(xml: KeePassXml, op: CompanionOp.AddGroup) {
        val group = XmlElement("Group")
        group.append(leaf("UUID", op.uuid))
        group.append(leaf("Name", hash(op.name)))
        group.append(leaf("Notes", hash("")))
        group.append(leaf("IconID", "48"))
        group.append(newTimes(usage = 1))
        group.append(leaf("IsExpanded", "True"))
        group.append(leaf("DefaultAutoTypeSequence", hash("")))
        group.append(leaf("EnableAutoType", "Null"))
        group.append(leaf("EnableSearching", "Null"))
        group.append(leaf("LastTopVisibleEntry", KeePassXml.ZERO_UUID))
        xml.rootGroup().append(group)
        xml.rootGroup().child("IsExpanded")!!.setText("True")
    }

    // KeePass 2's move of an entry to another group: only its place, LocationChanged and, in a 4.1
    // save, PreviousParentGroup change.
    private fun move(xml: KeePassXml, op: CompanionOp.Move, kdbx41: Boolean) {
        val entry = xml.entries()[op.entry] ?: error("no entry ${op.entry}")
        val group = op.group?.let { xml.groups()[it] ?: error("no group $it") } ?: xml.rootGroup()
        val parent = entry.parent!!
        if (parent === group) return
        parent.remove(entry)
        insertEntry(group, entry)
        entry.child("Times")!!.child("LocationChanged")!!.setText(time)
        if (kdbx41) setPreviousParent(entry, KeePassXml.uuid(parent))
    }

    private fun newBin(xml: KeePassXml): XmlElement {
        val bin = XmlElement("Group")
        bin.append(leaf("UUID", BIN_PLACEHOLDER))
        bin.append(leaf("Name", hash("Recycle Bin")))
        bin.append(leaf("Notes", hash("")))
        bin.append(leaf("IconID", "43"))
        bin.append(newTimes(usage = 0))
        bin.append(leaf("IsExpanded", "True"))
        bin.append(leaf("DefaultAutoTypeSequence", hash("")))
        bin.append(leaf("EnableAutoType", "False"))
        bin.append(leaf("EnableSearching", "False"))
        bin.append(leaf("LastTopVisibleEntry", KeePassXml.ZERO_UUID))
        xml.rootGroup().append(bin)
        xml.meta().child("RecycleBinUUID")!!.setText(BIN_PLACEHOLDER)
        return bin
    }

    // KeePass 2 writes PreviousParentGroup right before Times.
    private fun setPreviousParent(entry: XmlElement, uuid: String) {
        entry.child("PreviousParentGroup")?.let { it.setText(uuid); return }
        entry.insert(entry.children.indexOf(entry.child("Times")!!), leaf("PreviousParentGroup", uuid))
    }

    // KeePass 2 writes the attachment pool from the tree on every save: each entry's own
    // attachments, then its history's, groups' entries before their child groups; unreferenced
    // items are dropped and the rest numbered from 0.
    private fun renumberPool(xml: KeePassXml) {
        val binaries = xml.meta().child("Binaries") ?: return
        val pool = binaries.children("Binary").associateBy { it.attribute("ID") }
        val order = LinkedHashSet<String>()
        fun refs(e: XmlElement) = e.children("Binary").mapNotNull { it.child("Value")?.attribute("Ref") }
        fun walk(g: XmlElement) {
            for (e in g.children("Entry")) {
                order += refs(e)
                KeePassXml.history(e).forEach { order += refs(it) }
            }
            g.children("Group").forEach(::walk)
        }
        walk(xml.rootGroup())
        val newId = order.withIndex().associate { (i, old) -> old to i.toString() }
        for (b in binaries.children("Binary")) binaries.remove(b)
        clearText(binaries)
        for (old in order) {
            val item = pool[old] ?: error("no pool item $old")
            item.setAttribute("ID", newId.getValue(old))
            binaries.append(item)
        }
        if (order.isEmpty()) binaries.setText(hash(""))
        fun rewrite(e: XmlElement) {
            if (e.name == "Value" && e.parent?.name == "Binary" && e.parent?.parent?.name == "Entry") {
                e.attribute("Ref")?.let { e.setAttribute("Ref", newId.getValue(it)) }
            }
            e.elements().forEach(::rewrite)
        }
        rewrite(xml.root.child("Root")!!)
    }

    // The Times of a new object: every time now, not expiring.
    private fun newTimes(usage: Int): XmlElement {
        val times = XmlElement("Times")
        for (n in listOf("CreationTime", "LastModificationTime", "LastAccessTime", "ExpiryTime")) times.append(leaf(n, time))
        times.append(leaf("Expires", "False"))
        times.append(leaf("UsageCount", usage.toString()))
        times.append(leaf("LocationChanged", time))
        return times
    }

    private fun bump(times: XmlElement) {
        val usage = times.child("UsageCount")!!
        usage.setText(((usage.text().trim().toLongOrNull() ?: 0L) + 1).toString())
    }

    // A group's entries come after its own fields and before its child groups.
    private fun insertEntry(group: XmlElement, entry: XmlElement) {
        clearText(group)
        val kids = group.children
        val lastEntry = kids.indexOfLast { it is XmlElement && it.name == "Entry" }
        val firstGroup = kids.indexOfFirst { it is XmlElement && it.name == "Group" }
        group.insert(if (lastEntry >= 0) lastEntry + 1 else if (firstGroup >= 0) firstGroup else kids.size, entry)
    }

    // An element written empty arrives as a leaf holding the hash of the empty text; drop that text
    // before it gains children.
    private fun clearText(e: XmlElement) {
        e.children.filterIsInstance<XmlText>().forEach { e.remove(it) }
    }

    private fun leaf(name: String, text: String) = XmlElement(name).also { it.setText(text) }


    companion object {
        /** Every TimeOtp field a one-time code removal deletes. */
        val OTP_FIELDS = listOf("TimeOtp-Secret-Base32", "TimeOtp-Length", "TimeOtp-Period", "TimeOtp-Algorithm")

        /**
         * The UUID ExpectedChange gives a recycle bin it creates; compare with a
         * [KeePassXml.Normal] input, which maps new UUIDs.
         */
        const val BIN_PLACEHOLDER = "QklOQklOQklOQklOQklOQg=="
    }
}
