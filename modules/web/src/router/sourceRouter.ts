export const sourceRoutes = [
  {
    path: '/bookSource',
    name: 'book-home',
    component: () => import('../views/SourceEditor.vue'),
  },
  {
    path: '/rssSource',
    name: 'rss-home',
    component: () => import('../views/SourceEditor.vue'),
  },
]
