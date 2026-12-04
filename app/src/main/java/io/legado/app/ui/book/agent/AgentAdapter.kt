package io.legado.app.ui.book.agent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.DiffUtil
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import io.legado.app.R
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.data.entities.SearchBook
import io.legado.app.databinding.ItemAgentMessageBinding
import io.legado.app.databinding.ItemAgentAttachmentBinding
import io.legado.app.databinding.ItemAgentReplyBinding
import io.legado.app.databinding.ItemAgentSourceRepositoryBinding
import io.legado.app.databinding.ItemSearchBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.ThemePalette
import io.legado.app.utils.visible
import io.legado.app.utils.dpToPx
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.AsyncDrawable
import io.noties.markwon.image.glide.GlideImagesPlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class AgentAdapter(
    private val context: Context,
    private val callBack: CallBack
) : RecyclerView.Adapter<ItemViewHolder>() {

    private val palette = ThemePalette(context)
    private val items = arrayListOf<AgentMessage>()
    private val expandedVoices = hashSetOf<String>()
    private var playingVoiceId: String? = null
    private var renderScope: CoroutineScope? = null
    private val renderJobs = mutableMapOf<TextView, Job>()
    private val pendingTexts = mutableMapOf<TextView, String>()
    private val markdownMutex = Mutex()
    private val imageRequestManager = Glide.with(context)
    private val imageAnimationListener = object : RequestListener<Drawable> {
        override fun onLoadFailed(
            e: GlideException?,
            model: Any,
            target: Target<Drawable>,
            isFirstResource: Boolean
        ): Boolean = false

        override fun onResourceReady(
            resource: Drawable,
            model: Any,
            target: Target<Drawable>,
            dataSource: DataSource,
            isFirstResource: Boolean
        ): Boolean {
            startAgentImageAnimation(resource)
            return false
        }
    }
    private val markwon = Markwon.builder(context)
        .usePlugin(
            GlideImagesPlugin.create(object : GlideImagesPlugin.GlideStore {
                override fun load(drawable: AsyncDrawable): RequestBuilder<Drawable> {
                    return imageRequestManager
                        .load(drawable.destination)
                        .addListener(imageAnimationListener)
                }

                override fun cancel(target: Target<*>) {
                    imageRequestManager.clear(target)
                }
            })
        )
        .usePlugin(HtmlPlugin.create())
        .usePlugin(TablePlugin.create(context))
        .build()

    fun setItems(newItems: List<AgentMessage>) {
        val visibleItems = newItems.filterNot { it.placeholder }
        if (items == visibleItems) return
        // getChangePayload 在 dispatchUpdatesTo 时才调用；不能引用随后会被覆盖的 items。
        val diff = DiffUtil.calculateDiff(AgentMessageDiff(items.toList(), visibleItems), false)
        if (expandedVoices.isNotEmpty()) {
            expandedVoices.retainAll(visibleItems.mapNotNull { it.takeIf { message -> message.voice != null }?.id }.toSet())
        }
        items.clear()
        items.addAll(visibleItems)
        diff.dispatchUpdatesTo(this)
    }

    fun addItem(item: AgentMessage) {
        if (item.placeholder) return
        items.add(item)
        notifyItemInserted(items.size - 1)
    }

    /**
     * 流式输出：仅更新最后一条（回复）消息的文本，避免整体刷新导致滚动跳动
     */
    fun updateLastText(text: String) {
        if (items.isEmpty()) return
        val last = items.last()
        if (!last.streaming || last.text == text) return
        items[items.size - 1] = last.copy(text = text)
        notifyItemChanged(items.size - 1, AgentMessagePayload.TEXT)
    }

    internal fun setPlayingVoice(id: String?) {
        val previous = playingVoiceId
        if (id == previous) return
        playingVoiceId = id
        for (messageId in listOfNotNull(previous, id)) {
            val index = items.indexOfFirst { it.id == messageId }
            if (index >= 0) notifyItemChanged(index, AgentMessagePayload.VOICE)
        }
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        renderScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        renderScope?.cancel()
        renderScope = null
        renderJobs.clear()
        pendingTexts.clear()
        super.onDetachedFromRecyclerView(recyclerView)
    }

    override fun onViewRecycled(holder: ItemViewHolder) {
        if (holder.binding is ItemAgentReplyBinding) {
            holder.binding.replyIndicator.visibility = View.GONE
            renderJobs.remove(holder.binding.tvMessage)?.cancel()
            pendingTexts.remove(holder.binding.tvMessage)
            holder.binding.tvMessage.text = ""
        }
        super.onViewRecycled(holder)
    }

    fun clear() {
        items.clear()
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int {
        return if (items[position].isUser) TYPE_USER else TYPE_REPLY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val holder = when (viewType) {
            TYPE_USER -> ItemViewHolder(
                ItemAgentMessageBinding.inflate(inflater, parent, false)
            )

            TYPE_REPLY -> ItemViewHolder(
                ItemAgentReplyBinding.inflate(inflater, parent, false)
            )
            else -> throw IllegalArgumentException("Unknown view type: $viewType")
        }
        holder.itemView.setOnLongClickListener { showMessageActions(holder, it) }
        holder.itemView.findViewById<View>(R.id.tv_message).setOnLongClickListener { showMessageActions(holder, it) }
        if (holder.binding is ItemAgentReplyBinding) {
            val binding = holder.binding
            listOf(binding.voicePlayback, binding.llBookResult,
                binding.tvResultTitle, binding.llSourceRepositoryResult, binding.tvSourceRepositoryTitle,
                binding.llGeneratedImages).forEach { view ->
                view.setOnLongClickListener { showMessageActions(holder, it) }
            }
        }
        return holder
    }

    private fun showMessageActions(holder: ItemViewHolder, anchor: View): Boolean {
        val position = holder.bindingAdapterPosition
        val message = items.getOrNull(position) ?: return false
        if (message.streaming || message.placeholder) return false
        callBack.onMessageLongClick(message, anchor)
        return true
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: ItemViewHolder, position: Int, payloads: MutableList<Any>) {
        val item = items[position]
        if (!item.isUser && payloads.isNotEmpty()) {
            val binding = ItemAgentReplyBinding.bind(holder.itemView)
            if (payloads.all { it == AgentMessagePayload.TEXT }) {
                if (item.voice != null) bindVoice(holder, binding, item)
                bindReplyText(binding, item)
                return
            }
            if (payloads.all { it == AgentMessagePayload.VOICE }) {
                bindVoice(holder, binding, item)
                return
            }
        }
        onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: ItemViewHolder, position: Int) {
        val item = items[position]
        val binding = holder.itemView
        if (item.isUser) {
            val viewBinding = ItemAgentMessageBinding.bind(binding)
            viewBinding.tvMessage.text = item.text
            viewBinding.tvMessage.backgroundTintList = ColorStateList.valueOf(palette.accentContainerPressed)
            viewBinding.tvMessage.setTextColor(palette.text)
            viewBinding.llAttachments.removeAllViews()
            viewBinding.llAttachments.visibility = if (item.attachments.isEmpty()) View.GONE else View.VISIBLE
            item.attachments.forEach { attachment ->
                val attachmentBinding = ItemAgentAttachmentBinding.inflate(
                    LayoutInflater.from(context), viewBinding.llAttachments, false
                )
                attachmentBinding.tvName.text = attachment.name
                attachmentBinding.root.setOnLongClickListener { showMessageActions(holder, it) }
                attachmentBinding.btnRemove.visibility = View.GONE
                if (attachment.mimeType.startsWith("image/")) {
                    imageRequestManager.load(File(attachment.path))
                        .error(R.drawable.image_loading_error).into(attachmentBinding.ivPreview)
                    attachmentBinding.root.setOnClickListener { callBack.openGeneratedImage(attachment.path) }
                }
                viewBinding.llAttachments.addView(attachmentBinding.root)
            }
        } else {
            val viewBinding = ItemAgentReplyBinding.bind(binding)
            bindVoice(holder, viewBinding, item)
            bindReplyText(viewBinding, item)
            viewBinding.btnLoadMore.visibility =
                if (item.canLoadMore) View.VISIBLE else View.GONE
            viewBinding.btnLoadMore.backgroundTintList =
                ColorStateList.valueOf(context.accentColor)
            viewBinding.btnLoadMore.setOnClickListener {
                callBack.onLoadMore()
            }
            bindGeneratedImages(viewBinding, item)
            if (item.books.isEmpty()) {
                viewBinding.llBookResult.visibility = android.view.View.GONE
            } else {
                viewBinding.llBookResult.visible()
                viewBinding.tvResultCount.text =
                    context.getString(
                        R.string.select_count,
                        item.books.size,
                        item.books.size
                    )
                val bookAdapter = BookListAdapter(context, callBack) { showMessageActions(holder, it) }
                bookAdapter.setItems(item.books)
                viewBinding.rvBooks.layoutManager = WrapContentLinearLayoutManager(context)
                viewBinding.rvBooks.adapter = bookAdapter
            }
            if (item.repositorySources.isEmpty()) {
                viewBinding.llSourceRepositoryResult.visibility = View.GONE
            } else {
                viewBinding.llSourceRepositoryResult.visible()
                viewBinding.tvSourceRepositoryCount.text = context.getString(
                    R.string.agent_source_repository_count,
                    item.repositorySources.size
                )
                val sourceAdapter = SourceListAdapter(context, callBack) { showMessageActions(holder, it) }
                sourceAdapter.setItems(item.repositorySources)
                viewBinding.rvSourceRepository.layoutManager =
                    WrapContentLinearLayoutManager(context)
                viewBinding.rvSourceRepository.adapter = sourceAdapter
            }
        }
    }

    private fun bindVoice(holder: ItemViewHolder, binding: ItemAgentReplyBinding, item: AgentMessage) {
        val voice = item.voice
        val id = item.id
        binding.voiceBubble.isVisible = voice != null && !item.streaming
        if (voice == null || id == null || item.streaming) return
        val playable = voice.parts > 0
        val playing = playable && playingVoiceId == id
        val expanded = id in expandedVoices
        val label = when {
            !playable -> context.getString(R.string.agent_voice_unavailable)
            else -> {
                val seconds = (voice.durationMs / 1000 + if (voice.durationMs % 1000 == 0L) 0 else 1).coerceAtLeast(1)
                if (seconds < 60) context.getString(R.string.agent_voice_seconds, seconds)
                else DateUtils.formatElapsedTime(seconds)
            }
        }
        binding.voiceIcon.setImageResource(when {
            !playable -> R.drawable.ic_volume_up
            playing -> R.drawable.ic_pause_24dp
            else -> R.drawable.ic_play_24dp
        })
        binding.voiceIcon.imageTintList = ColorStateList.valueOf(palette.text)
        binding.voiceBubble.backgroundTintList = ColorStateList.valueOf(palette.accentContainerPressed)
        val widthDp = 88 + (voice.durationMs.coerceIn(0L, 40_000L) * 3 / 1000).toInt()
        binding.voicePlayback.minimumWidth = widthDp.dpToPx()
        binding.voiceDuration.setTextColor(palette.text)
        binding.voiceDuration.text = label
        binding.voicePlayback.contentDescription = if (playable) {
            context.getString(if (playing) R.string.agent_voice_pause else R.string.agent_voice_play, label)
        } else label
        binding.voicePlayback.setOnClickListener(if (playable) View.OnClickListener {
            callBack.onVoiceClick(item)
        } else null)
        binding.voicePlayback.isClickable = playable
        binding.voiceTranscript.isVisible = voice.transcript.isNotBlank()
        binding.voiceTranscript.setTextColor(palette.text)
        binding.voiceTranscript.isSelected = expanded
        binding.voiceTranscript.contentDescription = context.getString(
            if (expanded) R.string.agent_voice_hide_transcript else R.string.agent_voice_show_transcript
        )
        binding.voiceTranscript.setOnClickListener {
            val current = items.getOrNull(holder.bindingAdapterPosition) ?: return@setOnClickListener
            if (current.id != id) return@setOnClickListener
            if (!expandedVoices.add(id)) expandedVoices.remove(id)
            bindVoice(holder, binding, current)
            bindReplyText(binding, current)
        }
    }

    private fun bindReplyText(binding: ItemAgentReplyBinding, item: AgentMessage) {
        binding.replyIndicator.isVisible = item.streaming && (item.awaitingText || item.voice != null)
        val text = if (item.voice == null) item.text else {
            item.voice.transcript.takeIf { !item.streaming && item.id in expandedVoices }.orEmpty()
        }
        val textView = binding.tvMessage
        textView.isVisible = text.isNotBlank()
        if (text.isBlank()) {
            renderJobs.remove(textView)?.cancel()
            pendingTexts.remove(textView)
            textView.text = ""
            return
        }
        pendingTexts[textView] = text
        if (renderJobs[textView]?.isActive == true) return
        val scope = renderScope ?: return
        renderJobs[textView] = scope.launch {
            try {
                while (true) {
                    val text = pendingTexts[textView] ?: break
                    // 后台串行解析，期间到达的新 token 合并为下一次快照。
                    // 不反复取消正在解析的长回复，避免始终来不及显示。
                    val markdown = markdownMutex.withLock {
                        withContext(Dispatchers.Default) { markwon.toMarkdown(text) }
                    }
                    val latest = pendingTexts[textView] ?: break
                    if (latest.startsWith(text)) markwon.setParsedMarkdown(textView, markdown)
                    if (latest == text) break
                }
            } finally {
                if (renderJobs[textView] === coroutineContext[Job]) renderJobs.remove(textView)
            }
        }
    }

    class BookListAdapter(
        private val context: Context,
        private val callBack: CallBack,
        private val onMessageLongClick: ((View) -> Boolean)? = null
    ) : RecyclerView.Adapter<ItemViewHolder>() {

        private val items = arrayListOf<SearchBook>()

        fun setItems(newItems: List<SearchBook>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemViewHolder {
            return ItemViewHolder(
                ItemSearchBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            )
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: ItemViewHolder, position: Int) {
            val item = items[position]
            val binding = ItemSearchBinding.bind(holder.itemView)
            binding.root.setOnLongClickListener { onMessageLongClick?.invoke(it) ?: false }
            binding.tvName.text = item.name
            binding.tvAuthor.text = context.getString(R.string.author_show, item.author)
            binding.tvLasted.text =
                context.getString(R.string.lasted_show, item.latestChapterTitle)
            binding.tvIntroduce.text = item.trimIntro(context)
            binding.ivCover.load(
                item.coverUrl,
                item.name,
                item.author,
                AppConfig.loadCoverOnlyWifi,
                item.origin
            )
            binding.root.setOnClickListener {
                items.getOrNull(position)?.let {
                    callBack.openBook(it)
                }
            }
        }

    }

    private fun bindGeneratedImages(binding: ItemAgentReplyBinding, item: AgentMessage) {
        binding.llGeneratedImages.removeAllViews()
        binding.llGeneratedImages.visibility =
            if (item.generatedImages.isEmpty()) View.GONE else View.VISIBLE
        item.generatedImages.forEach { generated ->
            val imageView = AppCompatImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    280.dpToPx()
                ).apply { bottomMargin = 6.dpToPx() }
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                contentDescription = generated.prompt
                setOnClickListener { callBack.openGeneratedImage(generated.path) }
                setOnLongClickListener { binding.root.performLongClick() }
            }
            imageRequestManager.load(File(generated.path))
                .error(R.drawable.image_loading_error)
                .into(imageView)
            binding.llGeneratedImages.addView(imageView)
        }
    }

    class SourceListAdapter(
        private val context: Context,
        private val callBack: CallBack,
        private val onMessageLongClick: ((View) -> Boolean)? = null
    ) : RecyclerView.Adapter<ItemViewHolder>() {

        private val items = arrayListOf<SourceRepositoryItem>()

        fun setItems(newItems: List<SourceRepositoryItem>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemViewHolder {
            return ItemViewHolder(
                ItemAgentSourceRepositoryBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: ItemViewHolder, position: Int) {
            val item = items[position]
            val binding = ItemAgentSourceRepositoryBinding.bind(holder.itemView)
            binding.root.setOnLongClickListener { onMessageLongClick?.invoke(it) ?: false }
            binding.tvName.text = item.name
            binding.tvSourceUrl.text = item.sourceUrl.ifBlank {
                context.getString(R.string.agent_source_repository_no_url)
            }
            binding.tvMeta.text = buildList {
                item.version.takeIf { it.isNotBlank() }?.let(::add)
                item.capabilities.takeIf { it.isNotEmpty() }?.joinToString("/")?.let(::add)
                add(context.getString(R.string.agent_source_downloads, item.downloads))
            }.joinToString(" · ")
            val authorText = listOf(item.author, item.updatedAt)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            binding.tvAuthor.text = authorText
            binding.tvAuthor.visibility = if (authorText.isBlank()) View.GONE else View.VISIBLE
            binding.btnImport.backgroundTintList = ColorStateList.valueOf(context.accentColor)
            binding.btnImport.setOnClickListener {
                items.getOrNull(holder.bindingAdapterPosition)?.let(callBack::importBookSource)
            }
        }
    }

    interface CallBack {
        fun openBook(book: SearchBook)
        fun onLoadMore()
        fun importBookSource(source: SourceRepositoryItem)
        fun openGeneratedImage(path: String)
        fun onVoiceClick(message: AgentMessage) = Unit
        fun onMessageLongClick(message: AgentMessage, anchor: View) = Unit
    }

    /**
     * 嵌套 RecyclerView 使用 wrap_content 时正确测量子项高度
     */
    private class WrapContentLinearLayoutManager(context: Context) :
        LinearLayoutManager(context) {

        override fun onMeasure(
            recycler: RecyclerView.Recycler,
            state: RecyclerView.State,
            widthSpec: Int,
            heightSpec: Int
        ) {
            if (heightSpec == ViewGroup.LayoutParams.WRAP_CONTENT ||
                View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.UNSPECIFIED
            ) {
                val totalHeight = getTotalHeight(recycler, state.itemCount)
                super.onMeasure(
                    recycler,
                    state,
                    widthSpec,
                    View.MeasureSpec.makeMeasureSpec(totalHeight, View.MeasureSpec.EXACTLY)
                )
            } else {
                super.onMeasure(recycler, state, widthSpec, heightSpec)
            }
        }

        private fun getTotalHeight(recycler: RecyclerView.Recycler, count: Int): Int {
            var totalHeight = paddingTop + paddingBottom
            for (i in 0 until count) {
                val viewHolder = runCatching { recycler.getViewForPosition(i) }.getOrNull()
                    ?: continue
                measureChildWithMargins(
                    viewHolder,
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                totalHeight += getDecoratedMeasuredHeight(viewHolder)
                runCatching { recycler.recycleView(viewHolder) }
            }
            return totalHeight
        }

    }

    companion object {
        private const val TYPE_USER = 0
        private const val TYPE_REPLY = 1
    }

}

internal fun startAgentImageAnimation(resource: Any): Boolean {
    val animation = resource as? Animatable ?: return false
    animation.start()
    return true
}
