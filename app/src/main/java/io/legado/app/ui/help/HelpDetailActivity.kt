package io.legado.app.ui.help

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.textclassifier.TextClassifier
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.databinding.ActivityHelpDetailBinding
import io.legado.app.utils.sendToClip
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.glide.GlideImagesPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 帮助文档全屏阅读详情页。
 */
class HelpDetailActivity : BaseActivity<ActivityHelpDetailBinding>() {

    override val binding by viewBinding(ActivityHelpDetailBinding::inflate)

    private var rawMarkdown: String = ""

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        val docId = intent.getStringExtra(EXTRA_DOC_ID)
        val doc = HelpDocRegistry.findById(docId)
        val assetPath = doc?.assetPath ?: intent.getStringExtra(EXTRA_ASSET_PATH)
        val title = doc?.title ?: intent.getStringExtra(EXTRA_TITLE) ?: getString(R.string.help)

        binding.titleBar.title = title
        doc?.let {
            binding.titleBar.subtitle = getString(it.category.titleRes)
        }

        if (assetPath.isNullOrBlank()) {
            toastOnUi(R.string.help_detail_load_error)
            finish()
            return
        }

        loadMarkdown(assetPath)
    }

    private fun loadMarkdown(assetPath: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            binding.tvContent.setTextClassifier(TextClassifier.NO_OP)
        }
        binding.progressBar.isVisible = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val content = assets.open(assetPath).bufferedReader().use { it.readText() }
                    val markwon = Markwon.builder(this@HelpDetailActivity)
                        .usePlugin(GlideImagesPlugin.create(this@HelpDetailActivity))
                        .usePlugin(HtmlPlugin.create())
                        .usePlugin(TablePlugin.create(this@HelpDetailActivity))
                        .build()
                    val parsed = markwon.toMarkdown(content)
                    Triple(content, markwon, parsed)
                }
            }
            binding.progressBar.isVisible = false
            result.onSuccess { (content, markwon, parsed) ->
                rawMarkdown = content
                markwon.setParsedMarkdown(binding.tvContent, parsed)
            }.onFailure {
                toastOnUi(R.string.help_detail_load_error)
            }
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.help_detail, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_copy -> {
                if (rawMarkdown.isNotEmpty()) {
                    sendToClip(rawMarkdown)
                }
            }

            R.id.menu_scroll_top -> {
                binding.scrollView.smoothScrollTo(0, 0)
            }
        }
        return super.onCompatOptionsItemSelected(item)
    }

    companion object {
        private const val EXTRA_DOC_ID = "docId"
        private const val EXTRA_ASSET_PATH = "assetPath"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, docId: String) {
            val intent = Intent(context, HelpDetailActivity::class.java).apply {
                putExtra(EXTRA_DOC_ID, docId)
            }
            context.startActivity(intent)
        }
    }
}
