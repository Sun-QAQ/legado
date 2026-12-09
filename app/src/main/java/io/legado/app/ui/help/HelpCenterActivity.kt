package io.legado.app.ui.help

import android.os.Bundle
import android.view.ViewGroup
import androidx.appcompat.widget.SearchView
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.databinding.ActivityHelpCenterBinding
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.utils.applyTint
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 统一帮助中心：按分类展示全部内置帮助与说明文档，支持标题/关键词/正文全文搜索。
 */
class HelpCenterActivity : BaseActivity<ActivityHelpCenterBinding>(),
    SearchView.OnQueryTextListener {

    override val binding by viewBinding(ActivityHelpCenterBinding::inflate)

    private val searchView: SearchView by lazy {
        binding.titleBar.findViewById(R.id.search_view)
    }

    private val adapter by lazy {
        HelpCenterAdapter { doc ->
            HelpDetailActivity.start(this, doc.id)
        }
    }

    @Volatile
    private var docContentCache: Map<String, String> = emptyMap()
    private var currentQuery: String = ""

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initRecyclerView()
        initSearchView()
        refreshList("")
        preloadDocContents()
    }

    private fun initRecyclerView() {
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
    }

    private fun initSearchView() {
        searchView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            marginEnd = resources.getDimensionPixelSize(R.dimen.activity_horizontal_margin)
        }
        searchView.applyTint(primaryTextColor)
        searchView.queryHint = getString(R.string.help_center_search_hint)
        searchView.setOnQueryTextListener(this)
    }

    private fun preloadDocContents() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                buildMap(HelpDocRegistry.docs.size) {
                    HelpDocRegistry.docs.forEach { doc ->
                        runCatching {
                            assets.open(doc.assetPath).bufferedReader().use { it.readText() }
                        }.onSuccess { text ->
                            put(doc.id, text)
                        }
                    }
                }
            }
            docContentCache = loaded
            if (currentQuery.isNotBlank()) {
                refreshList(currentQuery)
            }
        }
    }

    private fun refreshList(query: String) {
        currentQuery = query
        val entries = HelpDocRegistry.filterAndGroup(query) { doc ->
            docContentCache[doc.id]
        }
        adapter.submitList(entries)
        binding.tvEmpty.isVisible = entries.isEmpty()
        binding.recyclerView.isVisible = entries.isNotEmpty()
    }

    override fun onQueryTextSubmit(query: String?): Boolean {
        refreshList(query.orEmpty())
        searchView.clearFocus()
        return true
    }

    override fun onQueryTextChange(newText: String?): Boolean {
        refreshList(newText.orEmpty())
        return true
    }
}
