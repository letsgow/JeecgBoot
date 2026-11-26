<template>
  <div class="books-list-container" :class="{ 'has-teacher-guide': authStore.isLoggedIn && authStore.isTeacher }">
    <!-- 顶栏 -->
    <header class="topbar">
      <div class="user-bar">
        <div class="user-info">
          <span class="user-avatar">{{ avatarText }}</span>
          <span class="user-names">
            <span class="user-name">{{ displayName }}</span>
            <span class="user-role-line">
              <a-tag v-if="showRoleTag" :color="roleMeta.color" class="role-tag">{{ roleMeta.label }}</a-tag>
              <span class="user-hint">已登录</span>
            </span>
          </span>
        </div>
        <div class="user-actions">
          <a-button
            v-if="authStore.isReviewRole"
            class="action-btn"
            size="middle"
            @click="router.push('/super/airag/aitextbook/portal/TextbookReviewAdmin')"
          >
            <template #icon><FileSearchOutlined /></template>
            审核记录
          </a-button>
          <a-button
            v-if="authStore.isAdmin"
            class="action-btn"
            size="middle"
            @click="router.push('/super/airag/aitextbook/portal/TextbookContentAdmin')"
          >
            <template #icon><CloudUploadOutlined /></template>
            内容管理
          </a-button>
          <a-button
            v-if="authStore.isAdmin"
            class="action-btn"
            size="middle"
            @click="router.push('/system/user')"
          >
            <template #icon><TeamOutlined /></template>
            用户管理
          </a-button>
          <a-button class="action-btn action-btn-logout" size="middle" @click="handleLogout">
            <template #icon><LogoutOutlined /></template>
            退出登录
          </a-button>
        </div>
      </div>
    </header>

    <main class="page-body">
      <!-- 页头 -->
      <div class="header-section">
        <div class="header-text">
          <h1 class="page-title">选择您的教材</h1>
          <p class="page-subtitle">从已分配的教材开始，查看知识卡片、播客与思政内容</p>
        </div>
        <div v-if="books.length" class="header-count">
          共 <span class="header-count-num">{{ books.length }}</span> 本教材
        </div>
      </div>

      <!-- 课程网格 -->
      <div v-if="books.length" class="books-grid">
        <!--
          用真正的 <a target="_blank"> 而不是 window.open()：
          这样中键点击、Ctrl/⌘+点击、右键「在新标签页打开 / 新窗口打开」都能原生工作，
          也不会被浏览器当成弹窗拦截。
          未上线的书没有 href（不生成链接语义），点了只提示、不跳转。
        -->
        <a
          v-for="book in books"
          :key="book.id"
          class="book-card"
          :class="{ 'book-disabled': !book.enabled }"
          :href="book.enabled ? bookHref(book) : undefined"
          :target="book.enabled ? '_blank' : undefined"
          :rel="book.enabled ? 'noopener noreferrer' : undefined"
          :tabindex="book.enabled ? 0 : -1"
          :aria-disabled="!book.enabled"
          :title="book.enabled ? `在新标签页打开「${book.title}」` : '该教材即将上线'"
          @click="handleBookClick(book, $event)"
        >
          <div class="book-cover-wrapper">
            <img
              v-if="coverSource(book) && !failedCovers[book.id]"
              :src="coverSource(book)"
              :alt="book.title"
              class="book-cover"
              :class="{ 'is-loaded': loadedCovers[book.id] }"
              loading="lazy"
              @load="markCoverLoaded(book.id)"
              @error="markCoverFailed(book)"
            />
            <!-- 本地生成封面：无外链图片，缺图时也能保持版式统一 -->
            <div
              v-if="!coverSource(book) || failedCovers[book.id]"
              class="book-cover-fallback"
              :style="fallbackStyle(book)"
            >
              <BookOutlined class="cover-fallback-icon" />
              <span class="cover-fallback-title">{{ book.title }}</span>
            </div>

            <div v-if="!book.enabled" class="disabled-overlay">
              <span class="coming-soon-badge">即将上线</span>
            </div>
          </div>

          <div class="book-content">
            <div class="book-info">
              <h3 class="book-title" :title="book.title">{{ book.title }}</h3>
              <p v-if="showSubtitle(book)" class="book-subtitle">{{ book.subtitle }}</p>
              <p v-if="showDescription(book)" class="book-description">{{ book.description }}</p>
            </div>

            <div v-if="metaItems(book).length" class="book-meta">
              <div v-for="item in metaItems(book)" :key="item.key" class="meta-item">
                <component :is="item.icon" class="meta-icon" />
                <span class="meta-text">{{ item.text }}</span>
              </div>
            </div>

            <div v-if="tagList(book).length" class="book-tags">
              <span v-for="tag in tagList(book)" :key="tag" class="book-tag">{{ tag }}</span>
            </div>

            <div class="book-foot">
              <span v-if="book.enabled" class="book-cta">
                打开教材
                <ArrowRightOutlined class="book-cta-icon" />
              </span>
              <span v-else class="book-cta book-cta-disabled">暂未开放</span>
            </div>
          </div>
        </a>
      </div>

      <!-- 空态 -->
      <div v-else class="empty-state">
        <a-empty description="暂无已分配的教材，请联系管理员分配教材权限" />
      </div>
    </main>

    <a
      v-if="authStore.isLoggedIn && authStore.isTeacher"
      class="teacher-guide"
      :href="teacherManualUrl"
      target="_blank"
      rel="noopener noreferrer"
      aria-label="在新标签页打开教师使用指南"
    >
      <BookOutlined />
      <span>使用指南</span>
    </a>
  </div>
</template>

<script setup>
const teacherManualUrl = ''
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  BookOutlined,
  UserOutlined,
  CalendarOutlined,
  TagOutlined,
  TeamOutlined,
  CloudUploadOutlined,
  LogoutOutlined,
  FileSearchOutlined,
  ArrowRightOutlined
} from '@ant-design/icons-vue'
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import booksConfig from '/@/views/super/airag/aitextbook/user-portal/config/books.json'
import { loadJsonConfig } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
import { toPodcastOssUrl } from '/@/views/super/airag/aitextbook/user-portal/utils/podcastAsset'

const router = useRouter()
const bookStore = useBookStore()
const authStore = useAuthStore()
const dynamicBooks = ref(booksConfig)

onMounted(async () => {
  try {
    const list = await loadJsonConfig('/src/config/books.json')
    if (Array.isArray(list) && list.length) {
      dynamicBooks.value = list
    }
  } catch (e) {
    console.warn('动态加载教材列表失败，回退内置列表:', e)
  }
})

// 角色标签：admin 金色、teacher 蓝色、user 绿色
const roleMeta = computed(() => {
  if (authStore.isAdmin) return { label: '管理员', color: 'gold' }
  if (authStore.isTeacher) return { label: '老师', color: 'blue' }
  return { label: '用户', color: 'green' }
})

// 书籍列表（优先从数据库读取，按用户权限过滤）
const books = computed(() => dynamicBooks.value.filter((book) => authStore.canAccessBook(book.id)))

const displayName = computed(() => {
  const user = authStore.currentUser
  return user?.nickname || user?.username || ''
})

const avatarText = computed(() => (displayName.value || '?').trim().slice(0, 1))

// 昵称和角色名重复时（例如管理员账号昵称就叫「管理员」）不再重复打标签
const showRoleTag = computed(() => roleMeta.value.label !== displayName.value.trim())

const handleLogout = async () => {
  await authStore.logout()
  bookStore.clearCurrentBook()
  message.success('已退出登录')
  router.replace('/login')
}

/**
 * 书籍详情页地址：新标签页要能独立打开，所以路径必须自带 bookId。
 *
 * 为什么不用 router.resolve().href 拼：这里只是「打开哪个 URL」，
 * 不需要触发本页路由跳转；用字符串路径最直白，也方便 Ctrl/⌘+点击 与右键复制链接。
 */
const bookHref = (book) => `/textbook-portal/home/${book.id}`

// 处理书籍点击
const handleBookClick = (book, event) => {
  if (!book.enabled) {
    // 未上线的书没有 href，但要拦住冒泡/默认行为，避免父级或浏览器做别的动作
    event?.preventDefault()
    message.info('该教材即将上线，敬请期待！')
    return
  }

  // 中键 / Ctrl / ⌘ / Shift 点击：交给浏览器原生「新标签页打开」，
  // 不要 preventDefault，也不要改本页 store —— 新标签页会自己按 URL 里的 bookId 恢复。
  if (event && (event.button === 1 || event.metaKey || event.ctrlKey || event.shiftKey)) {
    rememberBook(book)
    return
  }

  // 普通左键点击：<a target="_blank"> 会自己开新标签页，这里只负责把书籍元数据
  // 落到 localStorage，让新标签页首屏就能拿到标题等元信息（避免先闪一下默认标题）。
  rememberBook(book)
}

/**
 * 把当前书籍写进 store + localStorage。
 * 新标签页打开后，路由守卫的 restoreFromStorage() 会读回这份数据，
 * 因此两个标签页各看各的书、互不干扰（store 是每个标签页独立的内存）。
 */
const rememberBook = (book) => {
  bookStore.setCurrentBook(book.id, {
    title: book.title,
    subtitle: book.subtitle,
    description: book.description,
    author: book.author,
    publishDate: book.publishDate,
    category: book.category
  })
}

// ── 封面：加载态 + 失败兜底（不再依赖外部占位图）──────────────
const loadedCovers = reactive({})
const failedCovers = reactive({})

const coverSource = (book) => {
  const cover = typeof book.cover === 'string' ? book.cover.trim() : ''
  if (!cover) return ''
  /*
   * 有 2 本书的封面直接复用了播客目录里的图（books.json 里是 podcast/... 路径），
   * 播客媒体已迁 OSS，这部分必须一起翻译，否则封面会 404 掉回渐变兜底。
   */
  const podcastCover = toPodcastOssUrl(cover)
  if (podcastCover) return podcastCover
  // 兼容配置里 "src/..." 这种相对根路径的写法
  if (/^https?:\/\//.test(cover) || cover.startsWith('/') || cover.startsWith('data:')) return cover
  return `/${cover}`
}

const markCoverLoaded = (id) => { loadedCovers[id] = true }
const markCoverFailed = (book) => { failedCovers[book.id] = true }

// 缺图时按书名稳定生成一组柔和的渐变，避免「随机书影」冒充封面
const FALLBACK_GRADIENTS = [
  'linear-gradient(140deg, #1e3a8a 0%, #2f6de0 100%)',
  'linear-gradient(140deg, #0f766e 0%, #2aa39a 100%)',
  'linear-gradient(140deg, #3730a3 0%, #6366f1 100%)',
  'linear-gradient(140deg, #1e40af 0%, #38bdf8 100%)',
  'linear-gradient(140deg, #334155 0%, #64748b 100%)',
  'linear-gradient(140deg, #1d4ed8 0%, #60a5fa 100%)'
]

const hashText = (text) => {
  let hash = 0
  const value = String(text || '')
  for (let i = 0; i < value.length; i += 1) {
    hash = (hash * 31 + value.charCodeAt(i)) % 100000
  }
  return hash
}

const fallbackStyle = (book) => ({
  background: FALLBACK_GRADIENTS[hashText(book.id || book.title) % FALLBACK_GRADIENTS.length]
})

// ── 文案收束：过滤与标题重复的噪声信息 ─────────────────────────
// 去掉尾部标点后比较，避免「民航安检英语」+「民航安检英语。」这种重复
const normalizeText = (value) => String(value || '').trim().replace(/[。.！!？?、,，\s]+$/u, '')

const showSubtitle = (book) => {
  const subtitle = normalizeText(book.subtitle)
  return Boolean(subtitle) && subtitle !== normalizeText(book.title)
}

const showDescription = (book) => {
  const description = normalizeText(book.description)
  return Boolean(description) && description !== normalizeText(book.title)
}

const metaItems = (book) => {
  const items = []
  const author = (book.author || '').trim()
  const category = (book.category || '').trim()
  const publishDate = (book.publishDate || '').trim()
  if (author && author !== (book.title || '').trim()) {
    items.push({ key: 'author', icon: UserOutlined, text: author })
  }
  if (publishDate) {
    items.push({ key: 'date', icon: CalendarOutlined, text: publishDate })
  }
  if (category) {
    items.push({ key: 'category', icon: TagOutlined, text: category })
  }
  return items
}

const tagList = (book) => {
  const category = (book.category || '').trim()
  const tags = Array.isArray(book.tags) ? book.tags : []
  return [...new Set(tags.map((tag) => String(tag).trim()))]
    .filter((tag) => tag && tag !== category)
    .slice(0, 3)
}
</script>

<style scoped>
/* ── 页面级设计令牌（与登录页同一套，仅本页生效）──────────────── */
.books-list-container {
  --ui-primary: #1d4ed8;
  --ui-primary-soft: #eff4ff;
  --ui-ink: #0f172a;
  --ui-ink-soft: #334155;
  --ui-muted: #64748b;
  --ui-line: #e2e8f0;
  --ui-line-soft: #eef2f9;
  --ui-surface: #ffffff;
  --ui-bg: #f5f8fd;
  --ui-radius-lg: 16px;
  --ui-radius-md: 10px;
  --ui-font: system-ui, -apple-system, "PingFang SC", "Microsoft YaHei", "Segoe UI", Roboto, sans-serif;

  min-height: 100vh;
  font-family: var(--ui-font);
  color: var(--ui-ink);
  background:
    radial-gradient(900px 420px at 8% -6%, #e9f1fe 0%, rgba(233, 241, 254, 0) 60%),
    radial-gradient(760px 400px at 96% 2%, #eef6ff 0%, rgba(238, 246, 255, 0) 58%),
    var(--ui-bg);
}

/* ── 顶栏 ───────────────────────────────────────────────────── */
.topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  background: rgba(255, 255, 255, 0.86);
  backdrop-filter: saturate(150%) blur(12px);
  -webkit-backdrop-filter: saturate(150%) blur(12px);
  border-bottom: 1px solid var(--ui-line-soft);
}

.user-bar {
  max-width: 1280px;
  margin: 0 auto;
  padding: 12px 32px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.user-info {
  display: flex;
  align-items: center;
  gap: 11px;
  min-width: 0;
}

.user-avatar {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  font-size: 15px;
  font-weight: 600;
  color: #fff;
  background: linear-gradient(140deg, #1d4ed8, #2f7fe0);
  box-shadow: 0 4px 10px rgba(29, 78, 216, 0.22);
}

.user-names {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.user-name {
  font-size: 14.5px;
  font-weight: 600;
  color: var(--ui-ink);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 220px;
}

.user-role-line {
  display: flex;
  align-items: center;
  gap: 7px;
  line-height: 1;
}

.role-tag {
  margin: 0;
  padding: 0 7px;
  font-size: 11.5px;
  line-height: 17px;
  border-radius: 6px;
}

.user-hint {
  font-size: 11.5px;
  color: #94a3b8;
}

.user-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.action-btn.ant-btn {
  height: 34px;
  padding: 0 13px;
  border-radius: var(--ui-radius-md);
  font-size: 13px;
  color: var(--ui-ink-soft);
  border-color: var(--ui-line);
  background: #fff;
  box-shadow: none;
  transition: color 0.16s ease, border-color 0.16s ease, background 0.16s ease;
}

.action-btn.ant-btn:hover {
  color: var(--ui-primary);
  border-color: #bfd3f7;
  background: var(--ui-primary-soft);
}

.action-btn-logout.ant-btn:hover {
  color: #b91c1c;
  border-color: #fecaca;
  background: #fef2f2;
}

/* ── 主体 ───────────────────────────────────────────────────── */
.page-body {
  max-width: 1280px;
  margin: 0 auto;
  padding: 36px 32px 64px;
}

.has-teacher-guide .page-body {
  padding-bottom: 104px;
}

.teacher-guide {
  position: fixed;
  z-index: 30;
  left: 50%;
  bottom: max(20px, env(safe-area-inset-bottom, 0px));
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-height: 44px;
  padding: 0 20px;
  transform: translateX(-50%);
  border: 1px solid #1d4ed8;
  border-radius: 6px;
  background: #1d4ed8;
  color: #fff;
  font-size: 14px;
  font-weight: 600;
  text-decoration: none;
  box-shadow: 0 4px 14px rgb(15 23 42 / 18%);
  transition: background-color 150ms ease, box-shadow 150ms ease;
}

.teacher-guide:hover {
  background: #1e40af;
  color: #fff;
  box-shadow: 0 6px 18px rgb(15 23 42 / 22%);
}

.teacher-guide:focus-visible {
  outline: 3px solid #93c5fd;
  outline-offset: 3px;
}

@media (prefers-reduced-motion: reduce) {
  .teacher-guide {
    transition: none;
  }
}

.header-section {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 24px;
}

.header-text {
  min-width: 0;
}

.page-title {
  margin: 0;
  font-family: var(--ui-font);
  font-size: 27px;
  font-weight: 700;
  line-height: 1.35;
  letter-spacing: 0.01em;
  color: var(--ui-ink);
}

.page-subtitle {
  margin: 8px 0 0;
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--ui-muted);
}

.header-count {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 7px 14px;
  border-radius: 999px;
  font-size: 13px;
  color: var(--ui-ink-soft);
  background: #fff;
  border: 1px solid var(--ui-line);
}

.header-count-num {
  font-weight: 700;
  color: var(--ui-primary);
}

/* ── 课程网格：1440 四列 / 1280 三列 / 768 两列 / 390 单列 ───── */
.books-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 22px;
}

.book-card {
  position: relative;
  display: flex;
  flex-direction: column;
  background: var(--ui-surface);
  /* 卡片本身是 <a>：清掉链接默认样式，只保留卡片外观 */
  color: inherit;
  text-decoration: none;
  -webkit-tap-highlight-color: transparent;
  border: 1px solid var(--ui-line-soft);
  border-radius: var(--ui-radius-lg);
  overflow: hidden;
  cursor: pointer;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  transition: transform 0.22s cubic-bezier(0.2, 0, 0.2, 1), box-shadow 0.22s ease, border-color 0.22s ease;
}

.book-card:hover {
  transform: translateY(-4px);
  border-color: #dbe6f7;
  box-shadow: 0 16px 32px rgba(15, 23, 42, 0.1);
}

.book-card:focus-visible {
  outline: none;
  border-color: var(--ui-primary);
  box-shadow: 0 0 0 3px rgba(29, 78, 216, 0.16), 0 12px 28px rgba(15, 23, 42, 0.1);
}

/* 封面：统一比例，防抖动 */
.book-cover-wrapper {
  position: relative;
  aspect-ratio: 16 / 10;
  overflow: hidden;
  background: linear-gradient(140deg, #e8eefb, #dfe9f8);
}

.book-cover {
  position: absolute;
  inset: 0;
  z-index: 1;
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
  opacity: 0;
  transition: opacity 0.35s ease, transform 0.3s ease;
}

.book-cover.is-loaded {
  opacity: 1;
}

.book-card:hover .book-cover {
  transform: scale(1.04);
}

.book-cover-fallback {
  position: absolute;
  inset: 0;
  z-index: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 20px;
  text-align: center;
  color: rgba(255, 255, 255, 0.95);
}

.cover-fallback-icon {
  font-size: 26px;
  opacity: 0.55;
}

.cover-fallback-title {
  font-size: 15px;
  font-weight: 600;
  line-height: 1.5;
  letter-spacing: 0.02em;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  text-shadow: 0 1px 2px rgba(15, 23, 42, 0.18);
}

.disabled-overlay {
  position: absolute;
  inset: 0;
  z-index: 2;
  display: flex;
  align-items: flex-start;
  justify-content: flex-end;
  padding: 10px;
  background: rgba(15, 23, 42, 0.3);
  backdrop-filter: grayscale(0.5);
}

.coming-soon-badge {
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 0.04em;
  color: #334155;
  background: rgba(255, 255, 255, 0.94);
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.16);
}

/* 禁用卡片：明确「不可点」，也不再抬起 */
.book-card.book-disabled {
  cursor: not-allowed;
  background: #fbfcfe;
  border-color: var(--ui-line);
}

.book-card.book-disabled:hover {
  transform: none;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  border-color: var(--ui-line);
}

.book-card.book-disabled .book-title {
  color: #94a3b8;
}

.book-card.book-disabled .book-cover {
  filter: grayscale(1);
}

/* 卡片正文 */
.book-content {
  flex: 1;
  display: flex;
  flex-direction: column;
  padding: 15px 16px 16px;
}

.book-info {
  flex: 1;
  min-width: 0;
}

.book-title {
  margin: 0;
  font-size: 15.5px;
  font-weight: 600;
  line-height: 1.5;
  color: var(--ui-ink);
  letter-spacing: 0.005em;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  transition: color 0.16s ease;
}

.book-card:hover .book-title {
  color: var(--ui-primary);
}

.book-subtitle {
  margin: 6px 0 0;
  font-size: 12.5px;
  line-height: 1.55;
  color: #3b6fd4;
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.book-description {
  margin: 7px 0 0;
  font-size: 12.8px;
  line-height: 1.65;
  color: var(--ui-muted);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  min-height: 2.6em;
}

.book-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 14px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--ui-line-soft);
}

/* 底部「进入课程」提示：让稀疏数据的卡片也有完整收尾 */
.book-foot {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  margin-top: 10px;
}

.book-cta {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ui-primary);
  transition: gap 0.18s ease;
}

.book-card:hover .book-cta {
  gap: 8px;
}

.book-cta-icon {
  font-size: 11px;
}

.book-cta-disabled {
  color: #a3aebd;
}

.meta-item {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  font-size: 12px;
  color: #8a97a8;
}

.meta-icon {
  font-size: 12px;
  color: #a9b5c6;
}

.meta-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 15em;
}

.book-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
}

.book-tags + .book-foot {
  margin-top: 10px;
}

.book-tag {
  padding: 2px 9px;
  border-radius: 6px;
  font-size: 11.5px;
  line-height: 18px;
  color: #55627a;
  background: #f2f5fa;
  border: 1px solid #e8eef7;
}

/* 空态 */
.empty-state {
  margin: 56px auto 0;
  padding: 48px 24px;
  max-width: 1280px;
  background: var(--ui-surface);
  border: 1px dashed var(--ui-line);
  border-radius: var(--ui-radius-lg);
}

/* ── 响应式 ─────────────────────────────────────────────────── */
@media (max-width: 1359px) {
  .books-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 1023px) {
  .books-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .page-body {
    padding: 28px 24px 48px;
  }

  .user-bar {
    padding: 12px 24px;
  }
}

@media (max-width: 639px) {
  .books-grid {
    grid-template-columns: 1fr;
    gap: 16px;
  }

  .page-body {
    padding: 20px 16px 40px;
  }

  /* 顶栏改为两行：第一行账号信息，第二行操作按钮，避免挤压 */
  .user-bar {
    padding: 10px 16px;
    gap: 8px;
    flex-wrap: wrap;
  }

  .user-actions {
    width: 100%;
    gap: 8px;
  }

  .action-btn.ant-btn {
    flex: 1;
    height: 36px;
  }

  .page-title {
    font-size: 21px;
  }

  .page-subtitle {
    font-size: 12.5px;
  }

  .header-section {
    flex-direction: column;
    align-items: flex-start;
    gap: 10px;
    margin-bottom: 18px;
  }

  .user-name {
    max-width: 200px;
  }

  .book-cover-wrapper {
    aspect-ratio: 16 / 9;
  }

  .book-title {
    font-size: 15px;
  }
}

/*
 * 尊重系统的「减少动效」偏好：前庭功能敏感的用户会因为卡片抬升、封面缩放而不适。
 * 只关动效，不关任何视觉层次 —— 阴影/边框/颜色/焦点环全部保留。
 */
@media (prefers-reduced-motion: reduce) {
  .book-card,
  .book-cover,
  .book-card:hover,
  .book-card:hover .book-cover,
  .action-btn,
  .book-enter {
    transition: none !important;
    animation: none !important;
    transform: none !important;
  }
}
</style>
