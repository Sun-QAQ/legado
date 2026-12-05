package io.legado.app.ui.book.agent

import android.app.Dialog
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.utils.applyTint
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class BookQuestionModelDialog : DialogFragment() {
    private val viewModel by viewModels<AgentViewModel>({ requireParentFragment() })

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = AlertDialog.Builder(requireContext())
        val models = AgentModelAdapter(builder.context, select = { source, model ->
            viewModel.selectModel(source, model)
            dismiss()
        })
        val list = RecyclerView(builder.context).apply {
            id = R.id.model_list
            layoutManager = LinearLayoutManager(context)
            adapter = models
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appDb.aiSourceDao.observeAll()
                    .catch { AppLog.put("获取问书 AI 模型失败", it) }
                    .collect { sources ->
                        val enabled = sources.filter { it.enabled }
                        val firstLoad = models.itemCount == 0
                        models.update(enabled, viewModel.restoreSupplier(enabled))
                        if (firstLoad) list.scrollToPosition(models.currentGroupPosition())
                    }
            }
        }
        return builder.setTitle(R.string.book_question_model)
            .setView(list)
            .setNegativeButton(R.string.cancel, null)
            .create().also { dialog -> dialog.setOnShowListener { dialog.applyTint() } }
    }
}
