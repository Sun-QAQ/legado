<template>
  <div class="book-cover" :style="{ '--cover-color': color }">
    <img
      v-if="src && !failed"
      :src="src"
      :alt="`${book.name}封面`"
      loading="lazy"
      @error="onError"
    />
    <div v-else class="cover-fallback" aria-hidden="true">
      <span>{{ book.name }}</span
      ><small>{{ book.author || '阅读' }}</small>
    </div>
  </div>
</template>
<script setup lang="ts">
import type { Book, SeachBook } from '@/book'
import API from '@api'
const props = defineProps<{ book: Book | SeachBook }>()
const failed = ref(false)
const original = computed(
  () =>
    ('customCoverUrl' in props.book ? props.book.customCoverUrl : '') ||
    props.book.coverUrl,
)
const src = computed(() =>
  original.value ? API.getProxyCoverUrl(original.value) : '',
)
watch(
  () => [props.book.bookUrl, original.value],
  () => {
    failed.value = false
  },
)
const onError = () => {
  failed.value = true
}
const color = computed(() => {
  const palette = [
    '#586d6b',
    '#555268',
    '#99846a',
    '#52647c',
    '#9a6c62',
    '#72715b',
  ]
  let hash = 0
  for (const c of props.book.name)
    hash = (hash + c.charCodeAt(0)) % palette.length
  return palette[hash]
})
</script>
<style scoped>
.book-cover {
  width: 100%;
  aspect-ratio: 0.72;
  border-radius: var(--radius-base, 4px);
  overflow: hidden;
  background: var(--cover-color);
  border: 1px solid var(--web-line);
}
.book-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.cover-fallback {
  height: 100%;
  position: relative;
  padding: 14px;
  border-left: 4px solid rgba(255, 255, 255, 0.18);
  color: #fff;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
}
.cover-fallback:before {
  content: '';
  position: absolute;
  inset: 8px;
  border: 1px solid rgba(255, 255, 255, 0.22);
  pointer-events: none;
}
.cover-fallback span {
  writing-mode: vertical-rl;
  font-family: var(--font-sans);
  font-size: 18px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 2px;
  max-height: 80%;
  overflow: hidden;
}
.cover-fallback small {
  font-size: 11px;
  color: rgba(255, 255, 255, 0.85);
  position: relative;
}
</style>
