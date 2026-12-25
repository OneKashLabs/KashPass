package org.onekash.kashpass.ui.save

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.mapNotNull
import org.onekash.kashpass.session.SessionHolder

/**
 * Holds how a copy into a new file ended until a screen shows it. A copy runs in this view model's
 * scope, so it and its report outlive a rotation and a lock. LockFlowTest and SaveProblemHostTest
 * pin it.
 */
class CopyReports(private val sessions: SessionHolder) : ViewModel() {

    private class Message(val token: Any, val text: String)

    /** The file of a copy that wasn't saved, until the user answers [EmptyFileDialog]. */
    val leftFile = MutableStateFlow<String?>(null)

    private val message = MutableStateFlow<Message?>(null)

    /** Each message once; one about a vault that has locked since is dropped. */
    val messages: Flow<String> = message.mapNotNull { said ->
        message.value = null
        said?.text?.takeIf { said.token === sessions.current.value?.token }
    }

    /** Says [text] while the vault open now stays open; with none open it is dropped. */
    fun say(text: String) {
        message.value = sessions.current.value?.let { Message(it.token, text) }
    }
}
