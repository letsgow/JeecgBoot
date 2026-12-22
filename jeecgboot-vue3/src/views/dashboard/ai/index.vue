<!--
  平台首页（静态欢迎页）
  沿用 PageEnum.BASE_HOME（/ai），仅展示欢迎语，不承载 AI 问答。
-->
<template>
  <div class="welcome-page">
    <h1 class="welcome-page__title">{{ greetingText }}，{{ displayName }}</h1>
    <p class="welcome-page__subtitle">欢迎使用泛美智能应用平台</p>
  </div>
</template>

<script lang="ts" setup>
  import { computed } from 'vue';
  import { useUserStore } from '/@/store/modules/user';

  const userStore = useUserStore();

  const displayName = computed(() => userStore.getUserInfo?.realname || userStore.getUserInfo?.username || '');

  const greetingText = computed(() => {
    const hour = new Date().getHours();
    if (hour < 6) {
      return '夜深了';
    }
    if (hour < 12) {
      return '早上好';
    }
    if (hour < 14) {
      return '中午好';
    }
    if (hour < 18) {
      return '下午好';
    }
    return '晚上好';
  });
</script>

<style lang="less" scoped>
  .welcome-page {
    position: relative;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    min-height: 100%;
    padding: 40px 24px;
    overflow: hidden;
    text-align: center;
    background: linear-gradient(180deg, #f7f9fd 0%, #eef3fb 100%);
  }

  /* 顶部淡蓝光晕，弱化到只作为背景层次 */
  .welcome-page::before {
    content: '';
    position: absolute;
    top: -220px;
    left: 50%;
    width: 720px;
    height: 460px;
    background: radial-gradient(closest-side, rgba(22, 82, 216, 0.1), transparent);
    transform: translateX(-50%);
    pointer-events: none;
  }

  /* 极淡网格，透明度压到几乎只是纹理 */
  .welcome-page::after {
    content: '';
    position: absolute;
    inset: 0;
    background-image: linear-gradient(rgba(16, 24, 40, 0.032) 1px, transparent 1px),
      linear-gradient(90deg, rgba(16, 24, 40, 0.032) 1px, transparent 1px);
    background-size: 40px 40px;
    mask-image: radial-gradient(ellipse at 50% 40%, #000 0%, transparent 70%);
    pointer-events: none;
  }

  .welcome-page__title {
    position: relative;
    z-index: 1;
    margin: 0;
    font-size: 32px;
    font-weight: 600;
    color: #101828;
  }

  .welcome-page__subtitle {
    position: relative;
    z-index: 1;
    margin: 14px 0 0;
    font-size: 15px;
    color: #667085;
  }

  html[data-theme='dark'] {
    .welcome-page {
      background: linear-gradient(180deg, #141926 0%, #101620 100%);
    }

    .welcome-page::before {
      background: radial-gradient(closest-side, rgba(47, 141, 251, 0.16), transparent);
    }

    .welcome-page::after {
      background-image: linear-gradient(rgba(255, 255, 255, 0.04) 1px, transparent 1px),
        linear-gradient(90deg, rgba(255, 255, 255, 0.04) 1px, transparent 1px);
    }

    .welcome-page__title {
      color: #e8eef8;
    }

    .welcome-page__subtitle {
      color: #94a2b8;
    }
  }
</style>
