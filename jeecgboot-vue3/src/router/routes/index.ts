import type { AppRouteRecordRaw, AppRouteModule } from '/@/router/types';

import { PAGE_NOT_FOUND_ROUTE, REDIRECT_ROUTE } from '/@/router/routes/basic';

import { PageEnum } from '/@/enums/pageEnum';
import { t } from '/@/hooks/web/useI18n';

const modules = import.meta.glob('./modules/**/*.ts', { eager: true });

const routeModuleList: AppRouteModule[] = [];

// 加入到路由集合中
Object.keys(modules).forEach((key) => {
  const mod = (modules as Recordable)[key].default || {};
  const modList = Array.isArray(mod) ? [...mod] : [mod];
  routeModuleList.push(...modList);
});

export const asyncRoutes = [PAGE_NOT_FOUND_ROUTE, ...routeModuleList];

export const RootRoute: AppRouteRecordRaw = {
  path: '/',
  name: 'Root',
  redirect: PageEnum.BASE_HOME,
  meta: {
    title: 'Root',
  },
};

export const LoginRoute: AppRouteRecordRaw = {
  path: '/login',
  name: 'Login',
  //新版后台登录，如果想要使用旧版登录放开即可
  // component: () => import('/@/views/sys/login/Login.vue'),
  component: () => import('/@/views/system/loginmini/MiniLogin.vue'),
  meta: {
    title: t('routes.basic.login'),
  },
};

// 代码逻辑说明: auth2登录页面路由------------
export const Oauth2LoginRoute: AppRouteRecordRaw = {
  path: '/oauth2-app/login',
  name: 'oauth2-app-login',
  //新版钉钉免登录，如果想要使用旧版放开即可
  // component: () => import('/@/views/sys/login/OAuth2Login.vue'),
  component: () => import('/@/views/system/loginmini/OAuth2Login.vue'),
  meta: {
    title: t('routes.oauth2.login'),
  },
};

/**
 * 【通过token直接静默登录】流程办理登录页面 中转跳转
 */
export const TokenLoginRoute: AppRouteRecordRaw = {
  path: '/tokenLogin',
  name: 'TokenLoginRoute',
  component: () => import('/@/views/sys/login/TokenLoginPage.vue'),
  meta: {
    title: '带token登录页面',
    ignoreAuth: true,
  },
};
export const onlinePreview = {
  path: '/onlinePreview',
  name: 'online-preview',
  meta: {
    title: 'wps文件预览',
    ignoreAuth: false,
  },
  component: () => import('/@/components/onlinePreview/WpsFileView.vue'),
};

const syncBookParam = (to: any) => {
  if (to?.params?.bookId) {
    localStorage.setItem('currentBookId', String(to.params.bookId));
  }
};

/** 教材独立全屏用户端路由（1:1 迁自 AIBOOK-CHAT，支持直接 URL 打开与刷新） */
export const TextbookPortalRoutes: AppRouteRecordRaw[] = [
  {
    path: '/textbook-portal',
    name: 'BooksList',
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/BooksListView.vue'),
    meta: { title: '选择教材', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/home/:bookId?',
    name: 'Home',
    beforeEnter: syncBookParam,
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/HomeView.vue'),
    meta: { title: '教材工作台', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/ideological/:bookId?',
    name: 'IdeologicalEducation',
    beforeEnter: syncBookParam,
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/IdeologicalEducationView.vue'),
    meta: { title: '课程思政', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/kp/:bookId?',
    name: 'KnowledgePoints',
    beforeEnter: syncBookParam,
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/KnowledgePointsView.vue'),
    meta: { title: '知识点', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/podcast/:bookId?',
    name: 'Podcast',
    beforeEnter: syncBookParam,
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/PodcastView.vue'),
    meta: { title: '教材播客', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/podcastdetail/:bookId/:id',
    name: 'PodcastDetail',
    beforeEnter: syncBookParam,
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/PodcastDetailView.vue'),
    meta: { title: '播客详情', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/knowledge-cards/:bookId?',
    name: 'KnowledgeCards',
    beforeEnter: syncBookParam,
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/KnowledgeCardsView.vue'),
    meta: { title: '知识卡片', ignoreAuth: false },
  },
  {
    path: '/textbook-portal/knowledge-graph/:bookId?',
    name: 'KnowledgeGraph',
    beforeEnter: syncBookParam,
    component: () => import('/@/views/super/airag/aitextbook/user-portal/views/KnowledgeGraphView.vue'),
    meta: { title: '知识图谱', ignoreAuth: false },
  },
];

// Basic routing without permission
export const basicRoutes = [
  LoginRoute,
  RootRoute,
  REDIRECT_ROUTE,
  ...TextbookPortalRoutes,
  PAGE_NOT_FOUND_ROUTE,
  TokenLoginRoute,
  Oauth2LoginRoute,
  onlinePreview,
];
