package io.legado.app.ui.book.agent

import android.os.Bundle
import androidx.fragment.app.DialogFragment
import io.legado.app.utils.startActivity

/** Upgrade bridge for an STT dialog restored from a previously saved fragment state. */
class AgentCallSettingsDialog : DialogFragment() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showsDialog = false
    }

    override fun onResume() {
        super.onResume()
        startActivity<AgentCallSettingsActivity>()
        dismissAllowingStateLoss()
    }
}
