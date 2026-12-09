<template>
  <div class="book-grid" :class="{ 'book-list': list }">
    <article
      v-for="book in books"
      :key="`${book.origin}:${book.bookUrl}`"
      class="book-item"
    >
      <button
        class="book-open"
        @click="$emit('bookClick', book)"
        :aria-label="`查看《${book.name}》详情`"
      >
        <span v-if="list" class="row-handle" aria-hidden="true">⋮⋮</span>
        <book-cover :book="book" />
        <div class="book-info">
          <h3 :title="book.name">{{ book.name }}</h3>
          <p class="book-author" :title="book.author || '佚名'">
            {{ book.author || '佚名' }}
          </p>
          <p v-if="isSearch" class="book-source">{{ book.originName }}</p>
          <p v-if="isSearch && book.intro" class="book-intro">
            {{ book.intro }}
          </p>
          <template v-if="!isSearch"
            ><p class="book-chapter">
              已读：{{ (book as Book).durChapterTitle || '尚未开始' }}
            </p>
            <p class="book-chapter">
              最新：{{ book.latestChapterTitle || '暂无章节信息' }}
            </p>
            <p class="book-chapter">
              共 {{ (book as Book).totalChapterNum }} 章 ·
              {{ dateFormat((book as Book).lastCheckTime) }}
            </p></template
          >
          <p class="book-progress">
            <span>{{
              isSearch ? '查看详情 →' : `已读 ${bookProgress(book as Book)}%`
            }}</span
            ><span
              v-if="!isSearch && (book as Book).lastCheckCount > 0"
              class="update-tag"
              >有更新</span
            >
          </p>
          <el-progress
            v-if="!isSearch"
            :percentage="bookProgress(book as Book)"
            :stroke-width="4"
            :show-text="false"
          />
        </div>
      </button>
    </article>
  </div>
</template>
<script setup lang="ts">
import type { Book, SeachBook } from '@/book'
import { dateFormat } from '@/utils/utils'
import { bookProgress } from '@/utils/bookPresentation'
defineProps<{
  books: Array<Book | SeachBook>
  isSearch: boolean
  list?: boolean
}>()
defineEmits<{ bookClick: [book: Book | SeachBook] }>()
</script>
<style scoped>
.book-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(156px, 1fr));
  gap: 16px 14px;
}
.book-item {
  min-width: 0;
}
.book-open {
  background: transparent;
  border: 0;
  border-radius: var(--radius-base, 4px);
  color: var(--web-text);
  padding: 10px;
  text-align: left;
  width: 100%;
  cursor: pointer;
  transition: background-color var(--transition-fast, 150ms ease);
}
.book-open:hover {
  background: var(--web-hover);
}
.book-open:active {
  background: var(--web-active);
}
.book-open :deep(.book-cover) {
  max-width: 140px;
  margin-bottom: 12px;
}
.book-info h3 {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.5;
  min-height: 3em;
  margin: 0 0 4px;
  overflow-wrap: anywhere;
  color: var(--web-text);
}
.book-info p {
  font-size: 12px;
  color: var(--web-muted);
  margin: 3px 0;
  overflow-wrap: anywhere;
}
.book-chapter {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.book-author {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.book-info .book-progress {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  margin-top: 10px;
}
.update-tag {
  background: var(--web-tint);
  color: var(--web-primary);
  padding: 1px 6px;
  border-radius: var(--radius-sm, 3px);
  font-weight: 500;
}
.book-intro {
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.row-handle {
  width: 16px;
  flex-shrink: 0;
  color: var(--web-placeholder);
  font-size: 13px;
  line-height: 1;
  letter-spacing: -1px;
  opacity: 0;
  user-select: none;
  transition: opacity var(--transition-fast, 150ms ease);
}
.book-open:hover .row-handle,
.book-open:focus-visible .row-handle {
  opacity: 1;
}
.book-list {
  grid-template-columns: 1fr;
  gap: 0;
}
.book-list .book-item {
  padding: 4px 0;
  border-bottom: 1px solid var(--web-line);
}
.book-list .book-open {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 10px 8px;
}
.book-list .book-open :deep(.book-cover) {
  width: 64px;
  flex-shrink: 0;
  margin: 0;
}
.book-list .book-info {
  min-width: 0;
  flex: 1;
}
.book-list .book-info h3 {
  min-height: 0;
}
.book-list :deep(.el-progress) {
  max-width: 240px;
}
@media (max-width: 600px) {
  .book-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px 10px;
  }
  .book-open {
    padding: 8px;
  }
  .book-open :deep(.book-cover) {
    max-width: none;
  }
  .book-list {
    grid-template-columns: 1fr;
  }
  .book-list .book-open :deep(.book-cover) {
    width: 58px;
  }
  .row-handle {
    display: none;
  }
}
</style>
