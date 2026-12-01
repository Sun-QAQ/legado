package io.legado.app.ui.book.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.InsetDrawable
import android.text.InputFilter
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.databinding.DialogHermesConnectionBinding
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.filletBackground
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private suspend fun Fragment.loadHermesConnections(): List<HermesConnection>? {
    val appContext = requireContext().applicationContext
    return try {
        withContext(Dispatchers.IO) { HermesConnectionStore.readAll(appContext) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        toastOnUi(getString(R.string.agent_hermes_connections_load_failed))
        null
    }
}

internal fun Fragment.showHermesConnections(onUpdate: (String, HermesConnection) -> Unit = { _, _ -> }) {
    viewLifecycleOwner.lifecycleScope.launch {
        val connections = loadHermesConnections() ?: return@launch
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.agent_hermes_connection)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.agent_hermes_add_connection) { _, _ ->
                showHermesConnectionEditor(null, onUpdate)
            }
        if (connections.isEmpty()) {
            dialog.setMessage(R.string.agent_hermes_no_connections)
        } else {
            val adapter = object : ArrayAdapter<HermesConnection>(
                requireContext(), android.R.layout.simple_list_item_2, android.R.id.text1, connections
            ) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val row = super.getView(position, convertView, parent)
                    val connection = connections[position]
                    row.findViewById<TextView>(android.R.id.text1).text = connection.name
                    row.findViewById<TextView>(android.R.id.text2).text =
                        getString(R.string.agent_hermes_connection_detail, connection.protocol.label, connection.url)
                    return row
                }
            }
            dialog.setAdapter(adapter) { _, position ->
                showHermesConnectionEditor(connections[position], onUpdate)
            }
        }
        dialog.create().showRoundedHermesDialog()
    }
}

private fun Fragment.showHermesConnectionEditor(
    existing: HermesConnection?,
    onUpdate: (String, HermesConnection) -> Unit
) {
    val owner = viewLifecycleOwner
    val appContext = requireContext().applicationContext
    val form = DialogHermesConnectionBinding.inflate(layoutInflater)
    form.hermesName.filters = arrayOf(InputFilter.LengthFilter(HermesConnection.MAX_NAME_LENGTH))
    form.hermesName.setText(existing?.name)
    form.hermesAddress.setText(existing?.url?.toString())
    form.hermesKey.setText(existing?.token)
    form.hermesProtocol.check(if (existing?.protocol == HermesProtocol.RESPONSES) R.id.hermes_responses else R.id.hermes_runs)
    form.hermesWebAccess.isChecked = existing?.webKey != null
    form.hermesCopyWebKey.isVisible = existing?.webKey != null
    form.hermesWebAccess.setOnCheckedChangeListener { _, checked ->
        form.hermesCopyWebKey.isVisible = checked && existing?.webKey != null
    }
    form.hermesCopyWebKey.setOnClickListener {
        val key = existing?.webKey ?: return@setOnClickListener
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Hermes", key)
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            clip.description.extras = android.os.PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)
        toastOnUi(R.string.agent_hermes_web_key_copied)
    }
    val dialog = AlertDialog.Builder(requireContext())
        .setTitle(if (existing == null) R.string.agent_hermes_add_connection else R.string.agent_hermes_edit_connection)
        .setView(form.root)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(if (existing == null) R.string.agent_hermes_test_save else R.string.action_save, null)
        .apply { if (existing != null) setNeutralButton(R.string.delete, null) }
        .create()
    var saveJob: kotlinx.coroutines.Job? = null
    dialog.setOnDismissListener {
        saveJob?.cancel()
        if (isAdded && view != null) showHermesConnections(onUpdate)
    }
    dialog.showRoundedHermesDialog()
    val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    val deleteButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
    if (existing != null) {
        deleteButton.setOnClickListener {
            alert(R.string.delete) {
                setMessage(getString(R.string.agent_hermes_delete_confirm, existing.name))
                noButton()
                yesButton {
                    button.isEnabled = false
                    deleteButton.isEnabled = false
                    saveJob = owner.lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { HermesConnectionStore.delete(appContext, existing.id) }
                            dialog.dismiss()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            toastOnUi(e.localizedMessage.orEmpty())
                            button.isEnabled = true
                            deleteButton.isEnabled = true
                        }
                    }
                }
            }
        }
    }
    button.setOnClickListener {
        val protocol = if (form.hermesProtocol.checkedRadioButtonId == R.id.hermes_responses) {
            HermesProtocol.RESPONSES
        } else {
            HermesProtocol.RUNS
        }
        val address = form.hermesAddress.text.toString()
        val key = form.hermesKey.text.toString().trim()
        val name = form.hermesName.text.toString().trim()
        if (name.isEmpty()) {
            form.hermesName.error = getString(R.string.agent_hermes_name_required)
            form.hermesName.requestFocus()
            return@setOnClickListener
        }
        val allowWeb = form.hermesWebAccess.isChecked
        button.isEnabled = false
        deleteButton?.isEnabled = false
        form.hermesConnectionStatus.isVisible = false
        saveJob = owner.lifecycleScope.launch {
            try {
                val connection = HermesConnection.create(address, key, protocol, existing, allowWeb, name)
                if (existing == null || connection.credentialId != existing.credentialId || protocol != existing.protocol) {
                    form.hermesConnectionStatus.isVisible = true
                    form.hermesConnectionStatus.setText(R.string.agent_hermes_testing)
                    check(HermesClient(connection).supports(protocol)) {
                        getString(R.string.agent_hermes_unsupported, protocol.label)
                    }
                }
                withContext(Dispatchers.IO) {
                    HermesConnectionStore.save(appContext, connection, previousId = existing?.id)
                }
                if (existing != null) onUpdate(existing.id, connection)
                toastOnUi(R.string.agent_hermes_saved)
                dialog.dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                form.hermesConnectionStatus.isVisible = true
                form.hermesConnectionStatus.text = e.localizedMessage
                button.isEnabled = true
                deleteButton?.isEnabled = true
            }
        }
    }
}

private fun AlertDialog.showRoundedHermesDialog() {
    show()
    window?.apply {
        val padding = Rect()
        decorView.background?.getPadding(padding)
        setBackgroundDrawable(
            InsetDrawable(context.filletBackground, padding.left, padding.top, padding.right, padding.bottom)
        )
    }
}
