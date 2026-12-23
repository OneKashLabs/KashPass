package org.onekash.kashpass.vault.testing

import java.time.Instant
import org.onekash.kashpass.vault.index.VaultIndex
import org.onekash.kashpass.vault.index.VaultView

/** Returns the views the menu lists, in its order, at a time when no entry has expired. */
fun VaultIndex.views(): List<VaultView> = menu(Instant.EPOCH).mapNotNull { it.view }
