package org.onekash.kashpass.vault.index

import java.time.Instant

/**
 * One row of the vault browser.
 *
 * [title] is null for an entry without a title; the app shows its own "(untitled)" label.
 * [groupName] is the entry's direct group, null for entries in the root group.
 * [expiry] follows [EntryDetails.expiry], so the list can mark expired entries.
 * [hasCode] is true when the entry's one-time code fields give a code ([EntryDetails.oneTimeCode]).
 */
data class EntryRow(
    val id: String,
    val title: String?,
    val userName: String,
    val groupName: String?,
    val inRecycleBin: Boolean,
    val expiry: Instant? = null,
    val hasCode: Boolean = false,
)

/** Returns true when [expiry] is at or before [now]; a null [expiry] never expires. */
fun isExpired(expiry: Instant?, now: Instant): Boolean = expiry != null && !expiry.isAfter(now)

/** What the list shows while nothing is searched for, chosen in the menu. */
sealed interface VaultView {

    /** Every entry outside the recycle bin. */
    data object All : VaultView

    /** Entries outside the recycle bin that give a one-time code ([EntryRow.hasCode]). */
    data object OneTimeCodes : VaultView

    /** Entries outside the recycle bin that have expired ([isExpired]). */
    data object Expired : VaultView

    /** Entries held directly by one group; [label] reads "Parent / Name" when names repeat. */
    data class Group(val id: String, val label: String) : VaultView

    /** Entries in the recycle bin, which no other view and no search shows. */
    data object RecycleBin : VaultView
}

/**
 * One line of the menu of views. [groupName] is a group's own name, null for the other views;
 * [view] is null for a group that holds entries only in its subgroups, which can't be chosen.
 * [depth] is 0 for a top-level group and grows by one per level. [count] is the number of rows
 * [view] lists.
 */
data class MenuItem(val view: VaultView?, val groupName: String?, val depth: Int, val count: Int)
