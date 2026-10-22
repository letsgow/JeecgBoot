import type { App } from 'vue';
import { router } from '/@/router';
import type { RouteRecordRaw } from 'vue-router';

/**
 * 教材 Agent 编辑页路由。
 *
 * 与菜单页不同，编辑页需要携带 appId，因此单独注册为带参数的路由，
 * 由列表页点击卡片后跳转进入。
 */
const TextbookRoutes: RouteRecordRaw[] = [
  {
    path: '/super/airag/aitextbook/edit/:appId',
    name: 'ai-textbook-edit-@appId',
    component: () => import('/@/views/super/airag/aitextbook/AiTextbookEdit.vue'),
    meta: {
      title: '教材Agent配置',
      ignoreAuth: false,
    },
  },
];

/** 注册路由 */
export async function register(app: App) {
  await registerTextbookRouter(app);
  console.log('[教材Agent路由] 注册完成！');
}

async function registerTextbookRouter(_: App) {
  for (const route of TextbookRoutes) {
    await router.addRoute(route);
  }
}
