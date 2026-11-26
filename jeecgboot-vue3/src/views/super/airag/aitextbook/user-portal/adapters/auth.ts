import { computed } from 'vue';
import { defineStore } from 'pinia';
import { useUserStore } from '/@/store/modules/user';

const ALLOWED_MODULES = new Set(['ideological', 'knowledge-points', 'kp', 'podcast', 'knowledge-cards', 'knowledge-graph']);

/**
 * 适配 AIBOOK-CHAT 的 Pinia useAuthStore 到 JeecgBoot 登录态。
 * 使用 defineStore 确保 isAdmin / isTeacher / currentUser 等 computed 属性自动解包。
 */
export const useAuthStore = defineStore('textbook-portal-auth', () => {
  const userStore = useUserStore();

  const currentUser = computed(() => {
    const info: any = userStore.getUserInfo || {};
    const username = info.username || 'admin';
    const nickname = info.realname || username;
    const roleCode = String(info.roleCode || '').toLowerCase();
    const admin = username.toLowerCase() === 'admin' || roleCode.includes('admin');
    return {
      id: info.id || username,
      username,
      nickname,
      role: admin ? 'admin' : 'teacher',
      bookIds: ['*'],
      allowedModules: ['*'],
      tag: username,
    };
  });

  const isLoggedIn = computed(() => Boolean(userStore.getToken || userStore.getUserInfo?.username));
  const isAdmin = computed(() => currentUser.value.role === 'admin');
  const isTeacher = computed(() => currentUser.value.role === 'teacher' || isAdmin.value);
  const isReviewRole = computed(() => isAdmin.value || isTeacher.value);

  function canAccessBook(_bookId?: string) {
    return true;
  }

  function canAccessModule(moduleId: string) {
    return ALLOWED_MODULES.has(moduleId);
  }

  function getModuleDeniedReason(_moduleId: string) {
    return '当前仅开放思政、知识点(KP)、播客、知识卡片与知识图谱模块';
  }

  async function logout() {
    await userStore.logout(true);
  }

  return {
    currentUser,
    isLoggedIn,
    isAdmin,
    isTeacher,
    isReviewRole,
    canAccessBook,
    canAccessModule,
    getModuleDeniedReason,
    logout,
  };
});
