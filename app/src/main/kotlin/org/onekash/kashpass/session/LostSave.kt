package org.onekash.kashpass.session

/**
 * A change the last lock dropped: [change] says how sure that is, and [location] and [fileName]
 * name the vault it was made in, since the lock screen can show another one.
 */
data class LostSave(val change: LostChange, val location: String, val fileName: String)
