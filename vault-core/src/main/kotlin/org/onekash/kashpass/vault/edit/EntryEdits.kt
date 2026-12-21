package org.onekash.kashpass.vault.edit

import java.time.Instant
import java.util.UUID
import org.onekash.kashpass.vault.doc.BinaryPool
import org.onekash.kashpass.vault.doc.DocumentIds
import org.onekash.kashpass.vault.doc.EntryParts
import org.onekash.kashpass.vault.doc.FieldText
import org.onekash.kashpass.vault.doc.GroupView
import org.onekash.kashpass.vault.doc.KdbxTime
import org.onekash.kashpass.vault.doc.ProtectedText
import org.onekash.kashpass.vault.doc.Uuids
import org.onekash.kashpass.vault.doc.VaultDocument
import org.onekash.kashpass.vault.otp.OtpChange
import org.onekash.kashpass.vault.otp.OtpKey
import org.onekash.kashpass.vault.otp.OtpLink
import org.onekash.kashpass.vault.otp.OtpReading
import org.onekash.kashpass.vault.otp.OtpSpec
import org.onekash.kashpass.vault.xml.XmlChars
import org.onekash.kashpass.vault.xml.XmlElement
import org.onekash.kashpass.vault.xml.XmlText

/**
 * Edits and adds entries on a copy of the document; the input document is never changed. Entries
 * are named by the ids the index shows. [EditEntryTest] and [AddEntryTest] pin each rule, and
 * [EntryEditsOtpTest] the one-time code rules.
 */
object EntryEdits {

    private val STANDARD = listOf("Title", "UserName", "Password", "URL", "Notes")

    // Key fields that a new key replaces: those other apps read before `TimeOtp-Secret-Base32`,
    // and the other `TimeOtp-Secret` encodings.
    private val OLDER_KEYS = listOf(OtpKey.OTP, "TOTP Seed", "TOTP Settings", OtpKey.SECRET, OtpKey.SECRET_HEX, OtpKey.SECRET_BASE64)

    // Every field [OtpChange.Remove] deletes.
    private val OTP_KEYS = OLDER_KEYS + OtpKey.SECRET_BASE32 + OtpKey.SETTINGS

    // Standard icon numbers of the KDBX `IconID` element.
    private const val ICON_KEY = 0
    private const val ICON_EMAIL = 19
    private const val ICON_EMAIL_BOX = 25
    private val FOLDER_ICONS = setOf(48, 49, 50)

    /** Returns the entry's standard fields as a draft, or null when [entryId] is unknown. */
    fun draftOf(document: VaultDocument, entryId: String): EntryDraft? {
        val entry = DocumentIds.entries(document)[entryId] ?: return null
        val values = current(document, entry)
        return EntryDraft(
            title = values["Title"].plain(),
            userName = values["UserName"].plain(),
            password = values["Password"].protected(),
            url = values["URL"].plain(),
            notes = values["Notes"].plain(),
        )
    }

    /** Returns the entry's one-time code ([OtpCurrent]); null when [entryId] is unknown. */
    fun otpOf(document: VaultDocument, entryId: String): OtpCurrent? {
        val entry = DocumentIds.entries(document)[entryId] ?: return null
        val values = current(document, entry)
        val spec = (OtpKey.read(values) as? OtpReading.Code)?.spec
        val replaces = OLDER_KEYS.filter { removable(it, values[it]) && values[it].plain().isNotEmpty() }
        return OtpCurrent(spec, replaces, OTP_KEYS.any { removable(it, values[it]) })
    }

    /**
     * Returns the standard fields stored protected once [entryId] is saved: those the
     * entry already protects, and those the vault's memory protection settings protect, the same
     * rule [edit] writes and cleans by. For a new entry ([entryId] null), the vault's settings
     * alone. The editor turns off keyboard learning for them; masking and search do not use it
     * ([org.onekash.kashpass.vault.index.VaultIndex] treats the password alone as protected).
     */
    fun protectedKeys(document: VaultDocument, entryId: String?): Set<String> {
        val entry = entryId?.let { DocumentIds.entries(document)[it] }
        val stored = entry?.let { current(document, it) }.orEmpty()
        return STANDARD.filter { writtenProtected(document, stored[it] is FieldText.Protected, it) }.toSet()
    }

    // The one rule [setField] writes by and [protectedKeys] reports: a field the entry stores
    // protected, or one the vault's memory protection settings protect.
    private fun writtenProtected(document: VaultDocument, storedProtected: Boolean, key: String) =
        storedProtected || document.meta.protects(key)

    /**
     * Returns a draft for a new entry: the vault's default user name and [password], a generated
     * password.
     */
    fun newDraft(document: VaultDocument, password: ProtectedText) =
        EntryDraft("", document.meta.defaultUserName, password, "", "")

    /**
     * Saves [draft] into the entry: when a field differs (whitespace counts), the entry's previous
     * version is appended to the end of its history (its last `History` block) with every History
     * of its own left out and everything else kept; the changed fields are set, each in the last
     * `Value` of the last `String` with its key ([EntryParts]), keeping each one's protection or
     * taking the vault's setting for a field it didn't have; LastModificationTime and
     * LastAccessTime become [now] and UsageCount goes up by one, and parent groups keep their
     * times; then the history is trimmed ([HistoryTrim]); an attachment no entry references after
     * the trim stays in the list until a save drops it ([BinaryPool.rebuild]). Characters XML 1.0
     * forbids are removed from the changed fields written in clear and kept in those written
     * protected ([protectedKeys]); a field the draft leaves as it is keeps its value. The password
     * is written in clear, cleaned, only when both the entry and Meta store it in clear.
     *
     * [EntryDraft.otp] Set writes `TimeOtp-Secret-Base32` protected and `TimeOtp-Length`,
     * `TimeOtp-Period` and `TimeOtp-Algorithm` in clear, each only when it differs from 6, 30 and
     * HMAC-SHA-1, and removes the settings fields it does not write and the older key fields
     * other apps read first: `TimeOtp-Secret`, `-Hex`, `-Base64`, `TOTP Seed`, `TOTP Settings`
     * and an `otp` field holding an otpauth link or a KeeOtp value (`key=`). Remove deletes all
     * of these and `TimeOtp-Secret-Base32`. Counter-based `HmacOtp-*` fields stay. A change to
     * these fields alone is a change like any other.
     */
    fun edit(document: VaultDocument, entryId: String, draft: EntryDraft, now: Instant): EditResult {
        if (DocumentIds.entries(document)[entryId] == null) return EditResult.EntryNotFound
        val copy = document.copy()
        val entry = DocumentIds.entries(copy).getValue(entryId)
        // Compare as entered: a protected value can hold characters XML 1.0 forbids in text
        // (it is stored as Base64), and a value the user did not edit keeps them.
        val entered = wanted(draft)
        val wanted = wanted(sanitized(draft, protectedKeys(document, entryId)))
        val current = current(copy, entry)
        val changed = STANDARD.filter { !same(current[it], entered.getValue(it)) }
        val otp = otpChanges(current, draft.otp)
        if (changed.isEmpty() && otp.isEmpty()) return EditResult.Unchanged
        snapshot(copy, entry)
        for (key in changed) setField(copy, entry, key, wanted.getValue(key))
        for ((key, value) in otp) {
            if (value == null) removeField(copy, entry, key) else setField(copy, entry, key, value, protect = key == OtpKey.SECRET_BASE32)
        }
        touch(entry, now)
        HistoryTrim.maintain(copy, entry)
        return EditResult.Changed(copy)
    }

    /**
     * Adds an entry built from [draft] to the group [groupId] (the top level when null): a new
     * [uuid], every time [now], not expiring, a usage count of 1, all five standard fields
     * protected by the vault's memory protection settings, the one-time code fields a
     * [OtpChange.Set] writes ([edit]), the icon taken from the group (a key
     * for a folder icon, an email icon for an email box), written in the KDBX element order.
     * Characters XML 1.0 forbids are removed from the fields written in clear, as [edit] does.
     * Refuses the recycle bin.
     */
    fun add(document: VaultDocument, groupId: String?, draft: EntryDraft, now: Instant, uuid: UUID = UUID.randomUUID()): Added {
        val copy = document.copy()
        val groups = DocumentIds.groups(copy)
        val group = if (groupId == null) copy.rootGroup.element else requireNotNull(groups[groupId]) { "unknown group" }
        require(!inRecycleBin(copy, group)) { "entries are never added to the recycle bin" }
        val view = GroupView(group, copy)
        val wanted = wanted(sanitized(draft, protectedKeys(document, null)))
        val time = KdbxTime.format(now)
        val entry = XmlElement("Entry")
        entry.append(leaf("UUID", Uuids.format(uuid)))
        entry.append(leaf("IconID", entryIcon(view.iconId).toString()))
        view.customIconUuid?.takeIf { it != Uuids.ZERO }?.let { entry.append(leaf("CustomIconUUID", Uuids.format(it))) }
        for (name in listOf("ForegroundColor", "BackgroundColor", "OverrideURL", "Tags")) entry.append(XmlElement(name))
        val times = XmlElement("Times")
        for (name in listOf("CreationTime", "LastModificationTime", "LastAccessTime", "ExpiryTime")) times.append(leaf(name, time))
        times.append(leaf("Expires", "False"))
        times.append(leaf("UsageCount", "1"))
        times.append(leaf("LocationChanged", time))
        entry.append(times)
        // Fields are written sorted by key, the order KeePass 2 writes these keys in.
        val strings = STANDARD.map { Triple(it, wanted.getValue(it), writtenProtected(copy, false, it)) } +
            otpChanges(emptyMap(), draft.otp).mapNotNull { (key, value) -> value?.let { Triple(key, it, key == OtpKey.SECRET_BASE32) } }
        for ((key, value, protect) in strings.sortedBy { it.first }) entry.append(stringElement(copy, key, value, protect))
        val autoType = XmlElement("AutoType")
        autoType.append(leaf("Enabled", "True"))
        autoType.append(leaf("DataTransferObfuscation", "0"))
        entry.append(autoType)
        entry.append(XmlElement("History"))
        // A group's entries go after its own fields and before its child groups.
        val lastEntry = group.children.indexOfLast { it is XmlElement && it.name == "Entry" }
        val firstGroup = group.children.indexOfFirst { it is XmlElement && it.name == "Group" }
        val at = when {
            lastEntry >= 0 -> lastEntry + 1
            firstGroup >= 0 -> firstGroup
            else -> group.children.size
        }
        group.insert(at, entry)
        val id = DocumentIds.entries(copy).entries.first { it.value === entry }.key
        return Added(copy, id)
    }

    /**
     * Returns the groups a new entry can go into, depth first: the top level first, never the
     * recycle bin or a group inside it. Labels are paths below the top level ("Work / Email").
     */
    fun groups(document: VaultDocument): List<GroupChoice> {
        val root = document.rootGroup.element
        val ids = DocumentIds.groups(document)
        val out = mutableListOf<GroupChoice>()
        for ((id, element) in ids) {
            if (inRecycleBin(document, element)) continue
            val path = generateSequence(element) { it.parent }.takeWhile { it !== root && it.name == "Group" }
                .map { GroupView(it, document).name }.toList().asReversed()
            out += GroupChoice(id, if (element === root) GroupView(root, document).name else path.joinToString(" / "), element === root)
        }
        return out
    }

    /** True when [group] is the recycle bin or inside it (only while the bin is enabled). */
    internal fun inRecycleBin(document: VaultDocument, group: XmlElement): Boolean {
        val meta = document.meta
        val bin = meta.recycleBinUuid?.takeIf { meta.recycleBinEnabled } ?: return false
        return generateSequence(group) { it.parent }.takeWhile { it.name == "Group" }.any { GroupView(it, document).uuid == bin }
    }

    private fun entryIcon(groupIcon: Int) = when (groupIcon) {
        in FOLDER_ICONS -> ICON_KEY
        ICON_EMAIL_BOX -> ICON_EMAIL
        else -> groupIcon
    }

    // Removes characters XML 1.0 forbids from every field not in [kept].
    private fun sanitized(draft: EntryDraft, kept: Set<String>): EntryDraft {
        fun clean(text: String): String {
            if (XmlChars.allValid(text)) return text
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                if (XmlChars.isChar(cp)) out.appendCodePoint(cp)
                i += Character.charCount(cp)
            }
            return out.toString()
        }
        fun field(key: String, text: String) = if (key in kept) text else clean(text)
        val password = if ("Password" in kept) {
            draft.password
        } else {
            draft.password.reveal().let { if (XmlChars.allValid(it)) draft.password else ProtectedText.of(clean(it)) }
        }
        return EntryDraft(field("Title", draft.title), field("UserName", draft.userName), password, field("URL", draft.url), field("Notes", draft.notes))
    }

    private fun wanted(draft: EntryDraft): Map<String, FieldText> = mapOf(
        "Title" to FieldText.Plain(draft.title),
        "UserName" to FieldText.Plain(draft.userName),
        "Password" to FieldText.Protected(draft.password),
        "URL" to FieldText.Plain(draft.url),
        "Notes" to FieldText.Plain(draft.notes),
    )

    // A repeated key takes its last value.
    private fun current(document: VaultDocument, entry: XmlElement): Map<String, FieldText> {
        val out = HashMap<String, FieldText>()
        for (field in org.onekash.kashpass.vault.doc.EntryView(entry, document).fields()) out[field.key] = field.value
        return out
    }

    // An absent field equals an empty one.
    private fun same(current: FieldText?, wanted: FieldText): Boolean {
        val a = current?.let(::reveal).orEmpty()
        val b = reveal(wanted)
        return a == b
    }

    private fun reveal(value: FieldText) = when (value) {
        is FieldText.Plain -> value.text
        is FieldText.Protected -> value.value.reveal()
    }

    private fun FieldText?.plain() = this?.let(::reveal).orEmpty()

    private fun FieldText?.protected(): ProtectedText = when (this) {
        null -> ProtectedText.of("")
        is FieldText.Protected -> value
        is FieldText.Plain -> ProtectedText.of(text)
    }

    // Appends a copy of [entry] without any History to the end of its history: the last History
    // block, since every block is read into one list (EntryParts.history).
    private fun snapshot(document: VaultDocument, entry: XmlElement) {
        val copy = entry.deepCopy()
        fun pair(from: XmlElement, to: XmlElement) {
            document.protectedValues[from]?.let { document.protectedValues[to] = it }
            from.elements().zip(to.elements()).forEach { (a, b) -> pair(a, b) }
        }
        pair(entry, copy)
        for (block in copy.children("History")) HistoryTrim.removeSubtree(document, copy, block)
        val history = entry.children("History").lastOrNull() ?: XmlElement("History").also { entry.append(it) }
        history.append(copy)
    }

    // The one-time code field changes [change] makes to an entry holding [current]: a key mapped to
    // the value to write, or to null to remove every String with that key. Empty when the entry
    // already holds the result.
    private fun otpChanges(current: Map<String, FieldText>, change: OtpChange): Map<String, FieldText?> {
        val target: Map<String, FieldText?> = when (change) {
            OtpChange.Keep -> return emptyMap()
            OtpChange.Remove -> OTP_KEYS.associateWith { null }
            is OtpChange.Set -> {
                val s = change.setup
                OLDER_KEYS.associateWith<String, FieldText?> { null } + mapOf(
                    OtpKey.SECRET_BASE32 to FieldText.Protected(s.secret),
                    OtpKey.LENGTH to s.digits.takeIf { it != OtpSpec.DEFAULT_DIGITS }?.let { FieldText.Plain(it.toString()) },
                    OtpKey.PERIOD to s.period.takeIf { it != OtpSpec.DEFAULT_PERIOD }?.let { FieldText.Plain(it.toString()) },
                    OtpKey.ALGORITHM to s.algorithm.takeIf { it != OtpSpec.DEFAULT_ALGORITHM }?.let { FieldText.Plain(it.fieldName) },
                )
            }
        }
        return target.filter { (key, value) ->
            val stored = current[key]
            if (value == null) {
                removable(key, stored)
            } else {
                stored == null || reveal(stored) != reveal(value) || (stored is FieldText.Protected) != (value is FieldText.Protected)
            }
        }
    }

    // True when [key] holding [value] is a one-time code field an edit removes; an `otp` field
    // only when it holds an otpauth link or a KeeOtp value.
    private fun removable(key: String, value: FieldText?): Boolean {
        if (value == null) return false
        if (key != OtpKey.OTP) return true
        val text = reveal(value).trim()
        return OtpLink.looksLikeLink(text) || text.startsWith("key=", ignoreCase = true) || text.contains("&key=", ignoreCase = true)
    }

    // Removes every String with [key] and the protected values inside them.
    private fun removeField(document: VaultDocument, entry: XmlElement, key: String) {
        for (string in entry.children("String").filter { EntryParts.key(it)?.text() == key }) HistoryTrim.removeSubtree(document, entry, string)
    }

    private fun setField(document: VaultDocument, entry: XmlElement, key: String, value: FieldText, protect: Boolean? = null) {
        // The last String with the key, and its last Value, take effect (EntryParts).
        val existing = entry.children("String").lastOrNull { EntryParts.key(it)?.text() == key }
        if (existing == null) {
            // A field the entry didn't have, at the end of its fields.
            val element = stringElement(document, key, value, protect ?: writtenProtected(document, false, key))
            val lastString = entry.children.indexOfLast { it is XmlElement && it.name == "String" }
            val firstAfter = entry.children.indexOfFirst { it is XmlElement && it.name in setOf("Binary", "AutoType", "CustomData", "History") }
            val at = when {
                lastString >= 0 -> lastString + 1
                firstAfter >= 0 -> firstAfter
                else -> entry.children.size
            }
            entry.insert(at, element)
            return
        }
        val valueElement = EntryParts.value(existing) ?: XmlElement("Value").also { existing.append(it) }
        write(document, valueElement, value, protect ?: writtenProtected(document, valueElement.attribute("Protected") == "True", key))
    }

    private fun stringElement(document: VaultDocument, key: String, value: FieldText, protect: Boolean): XmlElement {
        val string = XmlElement("String")
        string.append(leaf("Key", key))
        val valueElement = XmlElement("Value")
        string.append(valueElement)
        write(document, valueElement, value, protect)
        return string
    }

    // A protected value's text is written by the codec from the protected value; the tree holds
    // none. A value written in clear loses Protected="True", which would make readers decode its
    // text as Base64 inner-stream ciphertext ([EntryEditsOtpTest]).
    private fun write(document: VaultDocument, element: XmlElement, value: FieldText, protect: Boolean) {
        if (protect) {
            if (element.attribute("Protected") != "True") element.setAttribute("Protected", "True")
            element.setText("")
            document.protectedValues[element] = when (value) {
                is FieldText.Protected -> value.value
                is FieldText.Plain -> ProtectedText.of(value.text)
            }
        } else {
            document.protectedValues.remove(element)
            element.removeAttribute("Protected")
            element.setText(reveal(value))
        }
    }

    private fun touch(entry: XmlElement, now: Instant) {
        val times = entry.child("Times") ?: XmlElement("Times").also { entry.append(it) }
        val time = KdbxTime.format(now)
        setLeaf(times, "LastModificationTime", time)
        setLeaf(times, "LastAccessTime", time)
        val count = times.child("UsageCount")?.text()?.trim()?.toULongOrNull() ?: 0UL
        setLeaf(times, "UsageCount", (count + 1UL).toString())
    }

    private fun setLeaf(parent: XmlElement, name: String, value: String) {
        val element = parent.child(name) ?: XmlElement(name).also { parent.append(it) }
        element.setText(value)
    }

    private fun leaf(name: String, value: String) = XmlElement(name).apply { if (value.isNotEmpty()) append(XmlText(value)) }
}
