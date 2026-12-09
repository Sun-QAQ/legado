<template>
  <section
    class="ai-chat"
    :class="{ 'history-collapsed': !historySidebarOpen }"
    aria-label="AI 对话"
    :aria-busy="loading"
  >
    <aside
      v-if="historySidebarOpen"
      class="chat-sidebar"
      aria-label="对话历史侧栏"
    >
      <div class="sidebar-head">
        <el-button
          class="new-chat-btn"
          :icon="Plus"
          :disabled="locked"
          @click="newChat"
        >
          新对话
        </el-button>
      </div>
      <div class="sidebar-section">
        <span>历史对话</span>
        <el-button
          class="ghost-icon-btn"
          :icon="Refresh"
          aria-label="刷新对话历史"
          title="刷新对话历史"
          :loading="historyLoading"
          :disabled="loading || commandBusy || (isHermes && state.waiting)"
          @click="loadHistory(false)"
        />
      </div>
      <div class="sidebar-list">
        <p v-if="historyLoading && !history.length" class="sidebar-empty">
          正在加载历史…
        </p>
        <p v-else-if="!history.length" class="sidebar-empty">还没有对话记录</p>
        <div
          v-for="item in history"
          :key="item.id"
          class="history-row"
          :class="{
            selected: item.id === state.conversationId,
            'menu-open': openMenuId === item.id,
          }"
        >
          <button
            class="history-item"
            :disabled="commandBusy"
            @click="selectHistory(item.id)"
          >
            <strong :title="item.title">{{ item.title }}</strong>
            <small class="history-time">{{
              formatHistoryTime(item.updatedAt)
            }}</small>
          </button>
          <el-dropdown
            trigger="click"
            placement="bottom-end"
            @command="(cmd: string) => onHistoryCommand(cmd, item)"
            @visible-change="
              (visible: boolean) => onMenuVisibleChange(item.id, visible)
            "
          >
            <button
              type="button"
              class="history-more"
              :aria-label="`更多操作：${item.title}`"
              title="更多操作"
              :disabled="commandBusy"
              @click.stop
            >
              <el-icon><MoreFilled /></el-icon>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="rename" :icon="EditPen">
                  重命名
                </el-dropdown-item>
                <el-dropdown-item
                  command="delete"
                  :icon="Delete"
                  class="history-delete-item"
                >
                  删除
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>
    </aside>

    <div class="chat-main-area">
      <header class="chat-header">
        <div class="chat-header-left">
          <el-button
            class="ghost-icon-btn desktop-history-toggle"
            :icon="historySidebarOpen ? Fold : Expand"
            :aria-label="historySidebarOpen ? '收起对话历史' : '展开对话历史'"
            :title="historySidebarOpen ? '收起对话历史' : '展开对话历史'"
            @click="toggleHistorySidebar"
          />
          <el-button
            class="ghost-icon-btn mobile-history-toggle"
            :icon="Clock"
            aria-label="对话历史"
            title="对话历史"
            :disabled="loading || commandBusy || (isHermes && state.waiting)"
            @click="openHistoryDrawer"
          />
          <el-button
            v-if="!historySidebarOpen"
            class="ghost-icon-btn desktop-new-chat"
            :icon="Plus"
            aria-label="新对话"
            title="新对话"
            :disabled="locked"
            @click="newChat"
          />
          <el-button
            class="ghost-icon-btn mobile-new-chat"
            :icon="Plus"
            aria-label="新对话"
            title="新对话"
            :disabled="locked"
            @click="newChat"
          />
          <span class="chat-title" :title="activeTitle">{{ activeTitle }}</span>
        </div>
        <div class="chat-header-right">
          <el-select
            class="agent-select"
            size="small"
            :model-value="state.agent || 'local'"
            aria-label="切换 Agent"
            :disabled="locked"
            @change="selectAgent"
          >
            <el-option value="local" label="Local Agent" />
            <el-option value="hermes" label="Cloud Hermes" />
          </el-select>
          <el-select
            v-if="!isHermes"
            class="persona-select"
            size="small"
            :model-value="state.personaId"
            aria-label="AI 角色"
            :disabled="locked"
            @change="selectPersona"
          >
            <el-option value="0" label="默认角色" />
            <el-option
              v-for="persona in config.personas"
              :key="persona.id"
              :value="persona.id"
              :label="persona.name"
            />
          </el-select>
        </div>
      </header>

      <div v-if="error" class="chat-error" role="alert">
        <span>{{ error }}</span>
        <el-button size="small" @click="initialize">重新连接</el-button>
      </div>

      <div class="chat-stage" :class="{ 'is-empty': !state.messages.length }">
        <div
          v-if="state.messages.length"
          ref="conversation"
          class="conversation-stack"
          @scroll="onScroll"
        >
          <div
            class="message-list"
            aria-live="polite"
            aria-relevant="additions text"
          >
            <article
              v-for="(message, index) in state.messages"
              :key="message.id || index"
              class="chat-message"
              :class="{ 'from-user': message.isUser }"
              :aria-label="message.isUser ? '我的消息' : 'AI 回复'"
            >
              <span v-if="!message.isUser" class="assistant-avatar">
                <el-icon><ChatDotRound /></el-icon>
              </span>
              <div class="message-body">
                <div
                  v-if="message.attachments?.length"
                  class="attachment-list sent-attachments"
                >
                  <div
                    v-for="(file, fileIndex) in message.attachments"
                    :key="fileIndex"
                    class="attachment-card"
                  >
                    <img
                      v-if="file.imagePath"
                      :src="API.getProxyCoverUrl(file.imagePath)"
                      :alt="file.name"
                      loading="lazy"
                    />
                    <el-icon v-else><Document /></el-icon>
                    <span :title="file.name">
                      {{ file.name }}
                      <small>{{ formatSize(file.size) }}</small>
                    </span>
                  </div>
                </div>
                <details
                  v-if="message.steps.length"
                  class="tool-steps"
                  :open="message.streaming || state.waiting"
                >
                  <summary>处理过程 · {{ message.steps.length }} 步</summary>
                  <p
                    v-for="step in message.steps"
                    :key="step.id"
                    :class="{ 'step-failed': step.state === 'FAILED' }"
                  >
                    <span>{{
                      step.state === 'RUNNING'
                        ? '◌'
                        : step.state === 'FAILED'
                          ? '!'
                          : '✓'
                    }}</span>
                    {{ step.title }}
                    <small v-if="step.summary">{{ step.summary }}</small>
                  </p>
                </details>
                <template
                  v-for="(part, partIndex) in chatMessageParts(message.text)"
                  :key="partIndex"
                >
                  <pre
                    v-if="part.code"
                    class="message-code"
                  ><code>{{ part.text }}</code></pre>
                  <div v-else-if="part.imageUrl" class="message-image">
                    <img
                      v-if="!failedImages.has(part.imageUrl)"
                      :src="API.getProxyCoverUrl(part.imageUrl)"
                      :alt="part.text || 'AI 回复图片'"
                      loading="lazy"
                      @error="failedImages.add(part.imageUrl)"
                    />
                    <a
                      v-else
                      :href="part.imageUrl"
                      target="_blank"
                      rel="noopener noreferrer"
                    >
                      {{ part.text || '图片' }}（图片加载失败，查看原图）
                    </a>
                  </div>
                  <div v-else class="message-text">{{ part.text }}</div>
                </template>
                <span
                  v-if="message.streaming && !message.text"
                  class="reply-status"
                >
                  正在思考…
                </span>
                <span
                  v-if="message.streaming"
                  class="streaming-dot"
                  aria-label="正在生成"
                />
                <ul v-if="message.books.length" class="chat-books">
                  <li
                    v-for="(book, bookIndex) in message.books"
                    :key="bookIndex"
                  >
                    <strong>{{ book.name }}</strong>
                    <span>{{ book.author }} · {{ book.originName }}</span>
                  </li>
                </ul>
                <img
                  v-for="(image, imageIndex) in message.images"
                  :key="imageIndex"
                  class="generated-image"
                  :src="API.getProxyCoverUrl(image.path)"
                  :alt="image.prompt"
                  loading="lazy"
                />
                <el-button
                  v-if="message.canLoadMore"
                  size="small"
                  :disabled="locked"
                  @click="runAction('more')"
                >
                  继续搜索
                </el-button>
              </div>
            </article>
          </div>
        </div>

        <div v-else class="chat-welcome">
          <div class="welcome-mark">
            <el-icon><ChatDotRound /></el-icon>
          </div>
          <h1>今天想聊点什么？</h1>
          <p>
            {{
              loading
                ? '正在读取 App 中的 AI 配置…'
                : !canSendToAgent
                  ? '请先在 App 中配置并启用 AI 供应商和默认模型。'
                  : '聊聊书里的世界，搜索书源，或让 AI 整理你的阅读想法。'
            }}
          </p>
        </div>

        <div
          class="chat-dock"
          :class="{ 'is-pinned': state.messages.length > 0 }"
        >
          <form
            class="chat-composer"
            @submit.prevent="send"
            @dragover.prevent
            @drop.prevent="onDrop"
          >
            <input
              ref="fileInput"
              class="attachment-input"
              type="file"
              multiple
              :accept="attachmentAccept"
              aria-label="选择要上传的图片或文本文件"
              @change="onFilesSelected"
            />
            <div
              v-if="attachments.length"
              class="attachment-list"
              aria-label="待发送附件"
            >
              <div
                v-for="file in attachments"
                :key="file.id"
                class="attachment-card"
              >
                <img v-if="file.image" :src="file.dataUrl" :alt="file.name" />
                <el-icon v-else><Document /></el-icon>
                <span :title="file.name">
                  {{ file.name }}
                  <small>{{ formatSize(file.size) }}</small>
                </span>
                <el-button
                  :icon="Close"
                  circle
                  size="small"
                  :aria-label="`移除附件 ${file.name}`"
                  :disabled="commandBusy || attachmentBusy"
                  @click="removeAttachment(file.id)"
                />
              </div>
            </div>
            <textarea
              ref="input"
              v-model="draft"
              aria-label="消息内容"
              placeholder="输入消息，Enter 发送，Shift + Enter 换行"
              rows="3"
              maxlength="32000"
              :disabled="loading || commandBusy || attachmentBusy"
              @keydown="onInputKeydown"
              @paste="onPaste"
            />
            <div class="composer-actions">
              <div class="composer-tools">
                <el-button
                  v-if="!isHermes"
                  class="upload-button"
                  size="small"
                  :icon="Paperclip"
                  aria-label="上传文件"
                  title="上传图片或文本文件（最多4个，图片5MB，文本256KB，总大小10MB）"
                  :disabled="locked || attachments.length >= 4"
                  @click="fileInput?.click()"
                >
                  上传文件
                </el-button>
                <el-select
                  v-if="!isHermes"
                  class="model-select"
                  size="small"
                  :model-value="selectedModelKey"
                  filterable
                  aria-label="AI 供应商与模型"
                  :disabled="locked"
                  placeholder="默认模型"
                  @change="selectSupplier"
                >
                  <el-option
                    v-for="option in modelOptions"
                    :key="option.value"
                    :value="option.value"
                    :label="option.label"
                  />
                </el-select>
                <span v-else-if="state.hermesProtocol" class="protocol-badge">
                  {{ state.hermesProtocol }}
                </span>
              </div>
              <div class="composer-submit">
                <span class="composer-hint">{{
                  attachmentBusy
                    ? '正在读取附件…'
                    : state.hermesStopping
                      ? '正在停止…'
                      : state.waiting
                        ? '正在生成回复'
                        : 'Enter 发送'
                }}</span>
                <el-button
                  v-if="state.waiting"
                  :icon="Close"
                  circle
                  size="small"
                  :aria-label="stopLabel"
                  :title="stopLabel"
                  :disabled="commandBusy || state.hermesStopping"
                  @click="runAction('cancel')"
                />
                <el-button
                  v-else-if="state.hermesPending"
                  size="small"
                  :disabled="locked"
                  @click="runAction('resumeHermes')"
                >
                  恢复回复
                </el-button>
                <el-button
                  v-else
                  :icon="Top"
                  type="primary"
                  circle
                  size="small"
                  native-type="submit"
                  aria-label="发送消息"
                  title="发送消息"
                  :disabled="
                    loading ||
                    commandBusy ||
                    attachmentBusy ||
                    !canSendToAgent ||
                    (!draft.trim() && !attachments.length) ||
                    !!error
                  "
                />
              </div>
            </div>
          </form>

          <div
            v-if="!state.messages.length"
            class="quick-prompts"
            aria-label="快捷提问示例"
          >
            <button
              v-for="prompt in quickPrompts"
              :key="prompt"
              type="button"
              class="quick-prompt"
              :disabled="loading || commandBusy || attachmentBusy"
              @click="applyQuickPrompt(prompt)"
            >
              {{ prompt }}
            </button>
          </div>

          <p v-if="state.hermesNotice" class="hermes-notice" role="status">
            {{ state.hermesNotice }}
          </p>
        </div>
      </div>
    </div>

    <el-drawer
      v-model="historyVisible"
      title="对话历史"
      direction="ltr"
      :size="'min(320px, 88vw)'"
    >
      <div class="drawer-actions">
        <el-button
          class="new-chat-btn"
          :icon="Plus"
          :disabled="locked"
          @click="newChatFromDrawer"
        >
          新对话
        </el-button>
      </div>
      <p v-if="historyLoading" class="muted">正在加载…</p>
      <p v-else-if="!history.length" class="muted">还没有对话记录</p>
      <div
        v-for="item in history"
        :key="item.id"
        class="history-row"
        :class="{
          selected: item.id === state.conversationId,
          'menu-open': openMenuId === item.id,
        }"
      >
        <button
          class="history-item"
          :disabled="commandBusy"
          @click="selectHistory(item.id)"
        >
          <strong :title="item.title">{{ item.title }}</strong>
          <small class="history-time">{{
            formatHistoryTime(item.updatedAt)
          }}</small>
        </button>
        <el-dropdown
          trigger="click"
          placement="bottom-end"
          @command="(cmd: string) => onHistoryCommand(cmd, item)"
          @visible-change="
            (visible: boolean) => onMenuVisibleChange(item.id, visible)
          "
        >
          <button
            type="button"
            class="history-more"
            :aria-label="`更多操作：${item.title}`"
            title="更多操作"
            :disabled="commandBusy"
            @click.stop
          >
            <el-icon><MoreFilled /></el-icon>
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="rename" :icon="EditPen">
                重命名
              </el-dropdown-item>
              <el-dropdown-item
                command="delete"
                :icon="Delete"
                class="history-delete-item"
              >
                删除
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </el-drawer>
  </section>
</template>
<script setup lang="ts">
import { mergeChatState } from '@/utils/chatState'
import {
  ChatDotRound,
  Clock,
  Close,
  Delete,
  Document,
  EditPen,
  Expand,
  Fold,
  MoreFilled,
  Paperclip,
  Plus,
  Refresh,
  Top,
} from '@element-plus/icons-vue'
import API from '@api'
import {
  chatAction,
  getChatConfig,
  getChatHistory,
  getChatState,
  setHermesWebAccess,
  type ChatConfig,
  type ChatHistory,
  type ChatState,
} from '@/api/aiChat'
import { isCancel } from 'axios'
import { chatMessageParts } from '@/utils/chatMessageParts'

const state = ref<ChatState>({
  conversationId: null,
  waiting: false,
  supplierId: '0',
  personaId: '0',
  messages: [],
})
const config = ref<ChatConfig>({
  suppliers: [],
  personas: [],
  supplierId: '0',
  personaId: '0',
})
const draft = ref('')
const loading = ref(true)
const commandBusy = ref(false)
const error = ref('')
const failedImages = ref(new Set<string>())
const history = ref<ChatHistory[]>([])
const historyVisible = ref(false)
const historyLoading = ref(false)
const openMenuId = ref<string | null>(null)
const historySidebarOpen = ref(
  localStorage.getItem('web-ai-history-sidebar') !== 'closed',
)
const conversation = ref<HTMLDivElement>()
const input = ref<HTMLTextAreaElement>()
const fileInput = ref<HTMLInputElement>()

const quickPrompts = [
  '帮我推荐几本近期值得看的小说',
  '整理一下我书架里正在读的书',
  '帮我搜索一本好看的科幻作品',
]

interface DraftAttachment {
  id: number
  name: string
  size: number
  image: boolean
  dataUrl: string
}
const attachments = ref<DraftAttachment[]>([])
const attachmentBusy = ref(false)
let attachmentId = 0
const textExtensions = [
  'txt',
  'md',
  'csv',
  'json',
  'log',
  'xml',
  'html',
  'htm',
  'yaml',
  'yml',
  'js',
  'ts',
  'py',
  'kt',
  'java',
  'css',
  'sql',
]
const imageExtensions = ['png', 'jpg', 'jpeg', 'gif', 'webp']
const attachmentAccept = [...imageExtensions, ...textExtensions]
  .map(ext => '.' + ext)
  .join(',')
const formatSize = (size: number) =>
  size >= 1024 * 1024
    ? `${(size / (1024 * 1024)).toFixed(1)} MB`
    : `${Math.max(1, Math.ceil(size / 1024))} KB`
const formatHistoryTime = (timestamp: number) => {
  const date = new Date(timestamp)
  if (Number.isNaN(date.getTime())) return ''
  const now = new Date()
  const sameDay =
    date.getFullYear() === now.getFullYear() &&
    date.getMonth() === now.getMonth() &&
    date.getDate() === now.getDate()
  if (sameDay) {
    return date.toLocaleTimeString('zh-CN', {
      hour: '2-digit',
      minute: '2-digit',
    })
  }
  return date.toLocaleDateString('zh-CN', {
    month: 'numeric',
    day: 'numeric',
  })
}
const toggleHistorySidebar = () => {
  historySidebarOpen.value = !historySidebarOpen.value
  localStorage.setItem(
    'web-ai-history-sidebar',
    historySidebarOpen.value ? 'open' : 'closed',
  )
}
const applyQuickPrompt = (prompt: string) => {
  draft.value = prompt
  nextTick(() => input.value?.focus())
}
const readFile = (file: File): Promise<string> =>
  new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result))
    reader.onerror = () => reject(new Error(`无法读取 ${file.name}`))
    reader.readAsDataURL(file)
  })
const addFiles = async (files: File[]) => {
  if (locked.value || isHermes.value || attachmentBusy.value) return
  attachmentBusy.value = true
  try {
    for (const file of files) {
      const ext = file.name.split('.').pop()?.toLowerCase() || ''
      const image = imageExtensions.includes(ext)
      if (!image && !textExtensions.includes(ext)) {
        ElMessage.warning(
          '支持 PNG、JPEG、GIF、WebP 图片及 TXT、Markdown、CSV、JSON 等文本文件',
        )
        continue
      }
      if (!file.size || file.size > (image ? 5 * 1024 * 1024 : 256 * 1024)) {
        ElMessage.warning(
          `${file.name}：${image ? '图片不能超过 5 MB' : '文本文件不能超过 256 KB'}，且文件不能为空`,
        )
        continue
      }
      if (
        attachments.value.length >= 4 ||
        attachments.value.reduce((sum, item) => sum + item.size, 0) +
          file.size >
          10 * 1024 * 1024
      ) {
        ElMessage.warning('最多 4 个附件，总大小不能超过 10 MB')
        break
      }
      const dataUrl = await readFile(file)
      if (lifetime.signal.aborted) return
      attachments.value.push({
        id: ++attachmentId,
        name: file.name,
        size: file.size,
        image,
        dataUrl,
      })
    }
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '附件读取失败')
  } finally {
    attachmentBusy.value = false
  }
}
const onFilesSelected = (event: Event) => {
  const el = event.target as HTMLInputElement
  const files = Array.from(el.files || [])
  el.value = ''
  addFiles(files)
}
const onDrop = (event: DragEvent) =>
  addFiles(Array.from(event.dataTransfer?.files || []))
const onPaste = (event: ClipboardEvent) => {
  const files = Array.from(event.clipboardData?.files || [])
  if (files.length) {
    event.preventDefault()
    addFiles(files)
  }
}
const removeAttachment = (id: number) => {
  attachments.value = attachments.value.filter(file => file.id !== id)
}
const locked = computed(
  () =>
    loading.value ||
    commandBusy.value ||
    attachmentBusy.value ||
    state.value.waiting,
)
const selectedModel = computed(
  () =>
    state.value.model ||
    config.value.suppliers.find(item => item.id === state.value.supplierId)
      ?.model,
)
const isHermes = computed(() => state.value.agent === 'hermes')
const canSendToAgent = computed(() => isHermes.value || !!selectedModel.value)
const stopLabel = computed(() =>
  state.value.hermesProtocol === 'Responses' ? '停止接收' : '停止生成',
)
const activeTitle = computed(() => {
  if (state.value.conversationTitle?.trim())
    return state.value.conversationTitle.trim()
  const current = history.value.find(
    item => item.id === state.value.conversationId,
  )
  if (current?.title) return current.title
  const firstUser = state.value.messages.find(
    item => item.isUser && item.text.trim(),
  )
  if (firstUser) return firstUser.text.trim().slice(0, 32)
  return '新对话'
})
const selectedModelKey = computed(() =>
  state.value.supplierId === '0' || !selectedModel.value
    ? undefined
    : JSON.stringify([state.value.supplierId, selectedModel.value]),
)
const modelOptions = computed(() =>
  config.value.suppliers.flatMap(source =>
    [...new Set([source.model, ...(source.models || [])])]
      .filter(Boolean)
      .map(model => ({
        value: JSON.stringify([source.id, model]),
        label: `${source.name} · ${model}`,
      })),
  ),
)
const lifetime = new AbortController()
let polling: AbortController | undefined
let timer: ReturnType<typeof setTimeout> | undefined
let titleRefreshTimer: ReturnType<typeof setTimeout> | undefined
let revision = 0
let followReply = true

const clearTitleRefresh = () => {
  clearTimeout(titleRefreshTimer)
  titleRefreshTimer = undefined
}
const scheduleTitleRefresh = (conversationId: string | null) => {
  clearTitleRefresh()
  if (!conversationId || isHermes.value || lifetime.signal.aborted) return
  titleRefreshTimer = setTimeout(async () => {
    if (
      lifetime.signal.aborted ||
      state.value.conversationId !== conversationId ||
      state.value.waiting
    )
      return
    try {
      const value = await getChatState(lifetime.signal, state.value.revision)
      if (!lifetime.signal.aborted) await applyState(value)
      await loadHistory(true)
    } catch {
      /* 静默忽略后台标题刷新失败。 */
    }
  }, 3500)
}
watch(
  () => state.value.waiting,
  (waiting, wasWaiting) => {
    if (wasWaiting && !waiting) {
      void loadHistory(true)
      if (state.value.messages.length <= 2)
        scheduleTitleRefresh(state.value.conversationId)
    }
  },
)
watch(
  () => state.value.conversationTitle,
  (title, previous) => {
    if (title && title !== previous) void loadHistory(true)
  },
)

const onScroll = () => {
  const el = conversation.value
  if (el) followReply = el.scrollHeight - el.scrollTop - el.clientHeight < 100
}
const applyState = async (value: ChatState) => {
  const merged = mergeChatState(state.value, value)
  if (!merged) return false
  state.value = merged
  await nextTick()
  if (followReply && conversation.value)
    conversation.value.scrollTop = conversation.value.scrollHeight
  return true
}
const stopPolling = () => {
  clearTimeout(timer)
  polling?.abort()
  polling = undefined
  revision++
}
const loadHistory = async (silent = false) => {
  if (isHermes.value && state.value.waiting) return
  historyLoading.value = true
  try {
    history.value = await getChatHistory(lifetime.signal)
  } catch (e) {
    if (!silent && !isCancel(e))
      ElMessage.error(e instanceof Error ? e.message : '读取历史失败')
  } finally {
    historyLoading.value = false
  }
}
const schedulePoll = () => {
  clearTimeout(timer)
  if (!state.value.waiting || lifetime.signal.aborted || error.value) return
  const currentRevision = revision
  timer = setTimeout(async () => {
    polling = new AbortController()
    try {
      const value = await getChatState(polling.signal, state.value.revision)
      if (revision !== currentRevision || lifetime.signal.aborted) return
      if (!(await applyState(value))) {
        const full = await getChatState(polling.signal)
        if (revision !== currentRevision || lifetime.signal.aborted) return
        await applyState(full)
      }
      schedulePoll()
    } catch (e) {
      if (
        !isCancel(e) &&
        !lifetime.signal.aborted &&
        revision === currentRevision
      )
        error.value = '对话连接中断，请重新连接以继续查看回复。'
    }
  }, 600)
}
const initialize = async () => {
  stopPolling()
  loading.value = true
  error.value = ''
  try {
    config.value = await getChatConfig(lifetime.signal)
    const failed = config.value.suppliers.filter(source => source.modelError)
    if (failed.length)
      ElMessage.warning(
        failed.map(source => `${source.name}：${source.modelError}`).join('；'),
      )
    await applyState(await getChatState(lifetime.signal))
    schedulePoll()
    void loadHistory(true)
  } catch (e) {
    if (!isCancel(e))
      error.value = e instanceof Error ? e.message : '读取 AI 配置失败'
  } finally {
    loading.value = false
  }
}
const runAction = async (
  action: string,
  data: Record<string, unknown> = {},
) => {
  if (commandBusy.value) return false
  stopPolling()
  commandBusy.value = true
  try {
    await applyState(await chatAction(action, data, lifetime.signal))
    error.value = ''
    return true
  } catch (e) {
    if (!isCancel(e))
      ElMessage.error(e instanceof Error ? e.message : '对话操作失败')
    return false
  } finally {
    commandBusy.value = false
    schedulePoll()
  }
}
const send = async () => {
  if (
    locked.value ||
    attachmentBusy.value ||
    !canSendToAgent.value ||
    state.value.hermesPending ||
    error.value ||
    (!draft.value.trim() && !attachments.value.length)
  )
    return
  const text = draft.value.trim()
  const files = attachments.value.slice()
  draft.value = ''
  followReply = true
  if (
    await runAction('send', {
      text,
      attachments: files.map(({ name, dataUrl }) => ({ name, dataUrl })),
    })
  ) {
    attachments.value = []
    void loadHistory(true)
  } else draft.value = text
  await nextTick()
  input.value?.focus()
}
const onInputKeydown = (event: KeyboardEvent) => {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    send()
  }
}
const selectSupplier = (value: string) => {
  const [id, model] = JSON.parse(value) as [string, string]
  return runAction('supplier', { id, model })
}
const selectPersona = (id: string) => runAction('persona', { id })
const selectAgent = async (backend: 'local' | 'hermes') => {
  if (backend === 'hermes' && !config.value.hermesAuthorized) {
    const result = await ElMessageBox.prompt(
      '在 Android 的「Hermes 连接」中启用网页访问，复制网页访问码后粘贴到这里。',
      '授权 Cloud Hermes',
      {
        inputType: 'password',
        inputValidator: value => !!value?.trim() || '请输入网页访问码',
      },
    ).catch(() => null)
    if (!result) return
    setHermesWebAccess(result.value.trim())
    await initialize()
    if (!config.value.hermesAuthorized) {
      setHermesWebAccess('')
      ElMessage.error('网页访问码无效，或 Android 端尚未启用网页访问。')
      return
    }
    if (isHermes.value) {
      draft.value = ''
      attachments.value = []
      return
    }
  }
  if (await runAction('agent', { backend })) {
    draft.value = ''
    attachments.value = []
    followReply = true
    void loadHistory(true)
  }
}
const newChat = async () => {
  if (await runAction('new')) {
    draft.value = ''
    attachments.value = []
    followReply = true
    void loadHistory(true)
    input.value?.focus()
  }
}
const newChatFromDrawer = async () => {
  historyVisible.value = false
  await newChat()
}
const openHistoryDrawer = async () => {
  historyVisible.value = true
  await loadHistory(false)
}
const selectHistory = async (id: string) => {
  followReply = true
  if (await runAction('open', { id })) {
    historyVisible.value = false
    draft.value = ''
    attachments.value = []
  }
}
const onMenuVisibleChange = (id: string, visible: boolean) => {
  if (visible) openMenuId.value = id
  else if (openMenuId.value === id) openMenuId.value = null
}
const renameHistoryItem = async (item: ChatHistory) => {
  const result = await ElMessageBox.prompt('输入新的对话标题', '重命名对话', {
    inputValue: item.title,
    confirmButtonText: '保存',
    cancelButtonText: '取消',
    inputValidator: value => {
      const trimmed = value?.trim()
      if (!trimmed) return '标题不能为空'
      if (trimmed.length > 80) return '标题不能超过 80 个字符'
      return true
    },
  }).catch(() => null)
  if (!result) return
  const nextTitle = result.value.trim()
  if (nextTitle === item.title) return
  if (await runAction('rename', { id: item.id, title: nextTitle })) {
    history.value = history.value.map(entry =>
      entry.id === item.id ? { ...entry, title: nextTitle } : entry,
    )
    void loadHistory(true)
    ElMessage.success('已重命名')
  }
}
const deleteHistoryItem = async (item: ChatHistory) => {
  const confirmed = await ElMessageBox.confirm(
    `确定删除对话「${item.title}」吗？删除后无法恢复。`,
    '删除对话',
    {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    },
  )
    .then(() => true)
    .catch(() => false)
  if (!confirmed) return
  const deletingCurrent = item.id === state.value.conversationId
  if (await runAction('delete', { id: item.id })) {
    history.value = history.value.filter(entry => entry.id !== item.id)
    if (deletingCurrent) {
      draft.value = ''
      attachments.value = []
    }
    void loadHistory(true)
    ElMessage.success('已删除对话')
  }
}
const onHistoryCommand = (command: string, item: ChatHistory) => {
  if (command === 'rename') void renameHistoryItem(item)
  else if (command === 'delete') void deleteHistoryItem(item)
}
onMounted(initialize)
onBeforeUnmount(() => {
  lifetime.abort()
  stopPolling()
  clearTitleRefresh()
})
</script>
<style scoped>
.ai-chat {
  height: 100%;
  display: flex;
  min-width: 0;
  background: var(--web-surface);
}

/* Left Session Sidebar */
.chat-sidebar {
  width: 248px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--web-bg);
  border-right: 1px solid var(--web-line);
}
.sidebar-head {
  padding: 12px 12px 8px;
}
.new-chat-btn {
  width: 100%;
  justify-content: flex-start;
  background: var(--web-surface);
}
.sidebar-section {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 10px 4px 14px;
  font-size: 11px;
  font-weight: 500;
  letter-spacing: 0.02em;
  color: var(--web-muted);
}
.sidebar-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 4px 8px 12px;
}
.sidebar-empty {
  margin: 0;
  padding: 16px 8px;
  font-size: 12px;
  color: var(--web-muted);
}

/* Main Chat Column */
.chat-main-area {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.chat-header {
  height: 46px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 18px;
  border-bottom: 1px solid var(--web-line);
  background: var(--web-surface);
}
.chat-header-left {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex: 1;
}
.chat-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--web-text);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  margin-left: 4px;
}
.chat-header-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.agent-select {
  width: 132px;
}
.persona-select {
  width: 124px;
}
.ghost-icon-btn.el-button {
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-base, 4px);
  background: transparent;
  color: var(--web-muted);
}
.ghost-icon-btn.el-button:hover {
  background: var(--web-hover);
  color: var(--web-text);
}
.mobile-history-toggle,
.mobile-new-chat {
  display: none;
}
.chat-header :deep(.el-select__input:focus-visible),
.composer-tools :deep(.el-select__input:focus-visible) {
  outline: none;
}

/* Stage: Empty centered vs Active scrollable + fixed bottom dock */
.chat-stage {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.chat-stage.is-empty {
  justify-content: center;
  padding: 24px 20px clamp(24px, 10vh, 96px);
  overflow-y: auto;
}
.chat-welcome {
  width: min(100%, 740px);
  margin: 0 auto 20px;
  text-align: center;
}
.welcome-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 38px;
  height: 38px;
  margin-bottom: 12px;
  border-radius: var(--radius-base, 4px);
  border: 1px solid var(--web-line);
  background: var(--web-bg);
  color: var(--web-text);
  font-size: 18px;
}
.chat-welcome h1 {
  font-size: clamp(22px, 2.8vw, 28px);
  font-weight: 600;
  line-height: 1.25;
  letter-spacing: -0.01em;
  margin: 0 0 8px;
}
.chat-welcome p {
  font-size: 14px;
  color: var(--web-muted);
  margin: 0;
}

.conversation-stack {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 24px 24px 12px;
}
.message-list {
  width: min(100%, 760px);
  margin: 0 auto;
  padding-bottom: 16px;
}

/* Fixed Bottom Composer Dock */
.chat-dock {
  width: 100%;
  flex-shrink: 0;
  padding: 0 24px;
}
.chat-dock.is-pinned {
  padding: 12px 24px 16px;
  border-top: 1px solid var(--web-line);
  background: var(--web-surface);
}
.chat-composer {
  width: min(100%, 760px);
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  resize: vertical;
  overflow: hidden;
  min-height: 118px;
  max-height: min(55vh, 420px);
  border: 1px solid var(--web-line);
  background: var(--web-surface);
  border-radius: var(--radius-base, 4px);
  padding: 12px 14px 10px;
  box-sizing: border-box;
  transition: border-color var(--transition-fast, 150ms ease);
}
.chat-composer:focus-within {
  border-color: var(--web-primary);
}
.chat-composer textarea {
  box-sizing: border-box;
  display: block;
  width: 100%;
  flex: 1;
  border: 0;
  outline: none;
  resize: none;
  min-height: 54px;
  font: inherit;
  font-size: 14px;
  line-height: 1.6;
  background: transparent;
  color: var(--web-text);
}
.chat-composer textarea::placeholder {
  color: var(--web-placeholder);
}
.composer-actions {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  padding-top: 8px;
  border-top: 1px solid var(--web-line);
}
.composer-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1;
  flex-wrap: wrap;
}
.model-select {
  width: min(260px, 100%);
}
.protocol-badge {
  font-size: 11px;
  font-weight: 500;
  color: var(--web-muted);
  background: var(--web-bg);
  border: 1px solid var(--web-line);
  border-radius: var(--radius-sm, 3px);
  padding: 2px 6px;
}
.composer-submit {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.composer-hint {
  font-size: 12px;
  color: var(--web-muted);
}
.attachment-input {
  display: none;
}
.upload-button {
  flex-shrink: 0;
}

.quick-prompts {
  width: min(100%, 760px);
  margin: 14px auto 0;
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
}
.quick-prompt {
  border: 1px solid var(--web-line);
  border-radius: var(--radius-base, 4px);
  background: var(--web-bg);
  color: var(--web-text);
  padding: 6px 12px;
  font-size: 12px;
  cursor: pointer;
  transition: background-color var(--transition-fast, 150ms ease);
}
.quick-prompt:hover:not(:disabled) {
  background: var(--web-hover);
}
.quick-prompt:active:not(:disabled) {
  background: var(--web-active);
}
.quick-prompt:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.hermes-notice {
  width: min(100%, 760px);
  margin: 8px auto 0;
  font-size: 12px;
  color: var(--web-muted);
}

/* Attachments */
.attachment-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  max-height: 160px;
  overflow-y: auto;
  margin-bottom: 10px;
}
.attachment-card {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  min-width: 0;
  max-width: 100%;
  border: 1px solid var(--web-line);
  background: var(--web-bg);
  border-radius: var(--radius-base, 4px);
  box-sizing: border-box;
}
.attachment-card img {
  width: 40px;
  height: 40px;
  object-fit: cover;
  border-radius: var(--radius-sm, 3px);
}
.attachment-card > .el-icon {
  font-size: 18px;
  color: var(--web-muted);
}
.attachment-card > span {
  min-width: 0;
  max-width: 160px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: 12px;
}
.attachment-card small {
  display: block;
  color: var(--web-muted);
  font-size: 11px;
}
.attachment-card .el-button {
  flex-shrink: 0;
  margin: 0;
}
.sent-attachments {
  max-height: none;
}

/* Messages */
.chat-message {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 20px;
}
.assistant-avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-base, 4px);
  border: 1px solid var(--web-line);
  color: var(--web-text);
  background: var(--web-bg);
  flex-shrink: 0;
}
.message-body {
  min-width: 0;
  max-width: 100%;
  flex: 1;
  font-size: 14px;
  line-height: 1.7;
  overflow-wrap: anywhere;
}
.message-image {
  margin: 10px 0;
}
.message-image img {
  display: block;
  max-width: min(100%, 480px);
  max-height: 480px;
  object-fit: contain;
  border-radius: var(--radius-base, 4px);
  border: 1px solid var(--web-line);
}
.message-image a {
  color: var(--web-primary);
  overflow-wrap: anywhere;
  text-decoration: underline;
  text-underline-offset: 2px;
}
.message-text {
  white-space: pre-wrap;
}
.from-user {
  justify-content: flex-end;
}
.from-user .message-body {
  flex: 0 1 auto;
  padding: 10px 14px;
  max-width: 82%;
  border-radius: var(--radius-base, 4px);
  border: 1px solid var(--web-line);
  background: var(--web-bg);
}
.message-code {
  overflow-x: auto;
  padding: 12px 14px;
  border: 1px solid var(--web-line);
  border-radius: var(--radius-base, 4px);
  background: var(--web-bg);
  font-family: var(--font-mono);
  font-size: 13px;
  line-height: 1.6;
  white-space: pre;
}
.streaming-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  margin-left: 4px;
  border-radius: var(--radius-pill, 999px);
  background: var(--web-primary);
}
.reply-status,
.tool-steps {
  color: var(--web-muted);
  font-size: 12px;
}
.tool-steps {
  padding: 8px 12px;
  margin-bottom: 8px;
  border-radius: var(--radius-base, 4px);
  background: var(--web-bg);
  border: 1px solid var(--web-line);
}
.tool-steps summary {
  cursor: pointer;
  font-weight: 500;
}
.tool-steps p {
  margin: 6px 0;
}
.tool-steps p > span {
  margin-right: 8px;
}
.tool-steps small {
  display: block;
  padding-left: 18px;
}
.step-failed {
  color: var(--el-color-danger);
}
.chat-books {
  list-style: none;
  padding: 0;
}
.chat-books li {
  border: 1px solid var(--web-line);
  border-radius: var(--radius-base, 4px);
  padding: 10px 12px;
  margin: 6px 0;
  background: var(--web-bg);
}
.chat-books span {
  display: block;
  font-size: 12px;
  color: var(--web-muted);
}
.generated-image {
  display: block;
  max-width: 100%;
  max-height: 520px;
  border-radius: var(--radius-base, 4px);
  border: 1px solid var(--web-line);
  margin: 10px 0;
}
.chat-error {
  margin: 10px 18px 0;
  padding: 8px 12px;
  border-radius: var(--radius-base, 4px);
  border: 1px solid var(--el-color-danger);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  background: var(--el-color-danger-light-9);
  color: var(--el-color-danger);
  font-size: 13px;
}

/* History List Items (Sidebar & Drawer) */
.drawer-actions {
  margin-bottom: 12px;
}
.history-row {
  position: relative;
  display: flex;
  align-items: center;
  border-radius: var(--radius-base, 4px);
  margin-bottom: 2px;
  transition: background-color var(--transition-fast, 150ms ease);
}
.history-row:hover,
.history-row.selected,
.history-row.menu-open {
  background: var(--web-hover);
}
.history-item {
  width: 100%;
  min-width: 0;
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  text-align: left;
  border: 0;
  background: transparent;
  border-radius: var(--radius-base, 4px);
  padding: 7px 8px;
  color: var(--web-text);
  cursor: pointer;
}
.history-item strong {
  min-width: 0;
  flex: 1;
  font-size: 13px;
  font-weight: 400;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.history-row.selected .history-item strong {
  font-weight: 600;
}
.history-time {
  flex-shrink: 0;
  color: var(--web-muted);
  font-size: 11px;
  transition: opacity var(--transition-fast, 150ms ease);
}
.history-row :deep(.el-dropdown) {
  position: absolute;
  right: 4px;
  top: 50%;
  transform: translateY(-50%);
}
.history-more {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-base, 4px);
  background: transparent;
  color: var(--web-muted);
  cursor: pointer;
  opacity: 0;
  pointer-events: none;
  transition:
    opacity var(--transition-fast, 150ms ease),
    background-color var(--transition-fast, 150ms ease),
    color var(--transition-fast, 150ms ease);
}
.history-row:hover .history-more,
.history-row:focus-within .history-more,
.history-row.menu-open .history-more {
  opacity: 1;
  pointer-events: auto;
}
.history-row:hover .history-time,
.history-row:focus-within .history-time,
.history-row.menu-open .history-time {
  opacity: 0;
}
.history-more:hover {
  background: var(--web-active);
  color: var(--web-text);
}
:global(.el-dropdown-menu__item.history-delete-item) {
  color: var(--el-color-danger);
}
:global(.el-dropdown-menu__item.history-delete-item:hover) {
  color: var(--el-color-danger);
}

@media (max-width: 900px) {
  .chat-sidebar,
  .desktop-history-toggle,
  .desktop-new-chat {
    display: none;
  }
  .mobile-history-toggle,
  .mobile-new-chat {
    display: inline-flex;
  }
  .history-item {
    padding-right: 32px;
  }
  .history-more {
    opacity: 1;
    pointer-events: auto;
  }
}

@media (max-width: 600px) {
  .chat-header {
    height: auto;
    min-height: 44px;
    padding: 8px 12px;
    flex-wrap: wrap;
    gap: 8px;
  }
  .chat-header-right {
    width: 100%;
  }
  .agent-select,
  .persona-select {
    flex: 1;
    width: auto;
  }
  .conversation-stack {
    padding: 14px 12px 8px;
  }
  .chat-stage.is-empty {
    padding: 16px 12px 24px;
  }
  .chat-dock,
  .chat-dock.is-pinned {
    padding: 10px 12px 12px;
  }
  .chat-error {
    margin: 8px 12px 0;
  }
  .model-select {
    flex: 1;
    min-width: 140px;
  }
  .composer-hint {
    display: none;
  }
  .assistant-avatar {
    width: 24px;
    height: 24px;
  }
  .chat-message {
    gap: 8px;
  }
}
</style>
