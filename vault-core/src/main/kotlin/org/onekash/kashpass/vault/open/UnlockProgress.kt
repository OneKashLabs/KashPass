package org.onekash.kashpass.vault.open

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Receives key-derivation progress for an unlock run in a coroutine that holds this element.
 * Every [VaultOpening] call that derives a key calls [report] with a whole percent on the
 * derivation's thread, only when it rises, and 100 when the key is derived. Each
 * attempt reports its own run from 0 to 100: a key-file-only vault whose first attempt is a wrong
 * key derives again with an empty password, and that second run starts at 0. [report] must not
 * throw. [VaultOpenerTest] pins the runs.
 */
class UnlockProgress(val report: (Int) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<UnlockProgress>
}
