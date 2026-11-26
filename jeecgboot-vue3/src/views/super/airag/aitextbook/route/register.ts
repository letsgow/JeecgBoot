import type { App } from 'vue';
import { router } from '/@/router';
import type { RouteRecordRaw } from 'vue-router';
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book';

/**
 * 教材管理端扩展路由 + 独立全屏用户端（1:1 迁自 AIBOOK-CHAT）。
 */
const TextbookRoutes: RouteRecordRaw[] = [
  {
    path: '/super/airag/aitextbook/edit/:appId',
    name: 'ai-textbook-edit-@appId',
    component: () => import('/@/views/super/airag/aitextbook/AiTextbookEdit.vue'),
    meta: { title: '教材Agent配置', ignoreAuth: false },
  },
  {
    path: '/super/airag/aitextbook/content-admin',
    name: 'ai-textbook-content-admin',
    component: () => import('/@/views/super/airag/aitextbook/portal/TextbookContentAdmin.vue'),
    meta: { title: '教材内容管理', ignoreAuth: false },
  },
  {
    path: '/super/airag/aitextbook/review-admin',
    name: 'ai-textbook-review-admin',
    component: () => import('/@/views/super/airag/aitextbook/portal/TextbookReviewAdmin.vue'),
    meta: { title: '内容审核记录', ignoreAuth: false },
  },
  // ── 独立全屏用户端（1:1 复刻 AIBOOK-CHAT UI） ──────────────────────
  {
    path: '/textbook-portal',
    name: 'BooksList',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/BooksListView.vue'),
    meta: { title: '选择教材', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/home/:bookId?',
    name: 'Home',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/HomeView.vue'),
    meta: { title: '教材工作台', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/ideological/:bookId?',
    name: 'IdeologicalEducation',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/IdeologicalEducationView.vue'),
    meta: { title: '课程思政', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/kp/:bookId?',
    name: 'KnowledgePoints',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/KnowledgePointsView.vue'),
    meta: { title: '知识点', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/podcast/:bookId?',
    name: 'Podcast',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/PodcastView.vue'),
    meta: { title: '教材播客', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/podcastdetail/:bookId/:id',
    name: 'PodcastDetail',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/PodcastDetailView.vue'),
    meta: { title: '播客详情', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/knowledge-cards/:bookId?',
    name: 'KnowledgeCards',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/KnowledgeCardsView.vue'),
    meta: { title: '知识卡片', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/knowledge-graph/:bookId?',
    name: 'KnowledgeGraph',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/KnowledgeGraphView.vue'),
    meta: { title: '知识图谱', ignoreAuth: false },
  },
];

/** 注册路由并同步 URL 中的 bookId 到 bookStore */
export async function register(app: App) {
  await registerTextbookRouter(app);
  router.beforeEach((to, _from, next) => {
    if (to.path.startsWith('/textbook-portal') && to.params?.bookId) {
      const bookStore = useBookStore();
      const bid = String(to.params.bookId);
      if (bookStore.currentBookId !== bid) {
        bookStore.setCurrentBook(bid);
      }
      localStorage.setItem('currentBookId', bid);
    }
    next();
  });
  console.log('[教材路由] 注册完成！');
}

async function registerTextbookRouter(_: App) {
  for (const route of TextbookRoutes) {
    await router.addRoute(route);
  }
}
