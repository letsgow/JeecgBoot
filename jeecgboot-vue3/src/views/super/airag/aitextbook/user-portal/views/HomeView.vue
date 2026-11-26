<template>
  <div class="home-container">
    <div class="home-header">
      <h1 class="home-title">{{ homeTitle }}</h1>
      <p class="home-subtitle">AI学习工作台</p>
    </div>
    
    <div class="modules-grid">
      <div 
        v-for="module in modules" 
        :key="module.id"
        class="module-card"
        :class="[`module-${module.theme}`, { 'module-disabled': !module.enabled, 'module-hidden': module.hidden }]"
        @click="handleModuleClick(module)"
        v-show="!module.hidden"
      >
        <div class="module-content">
          <div class="module-icon" :style="{ backgroundColor: module.iconBg }">
            <component :is="module.iconComponent" />
          </div>
          <div class="module-info">
            <h3 class="module-title">{{ module.title }}</h3>
            <p class="module-description">{{ module.description }}</p>
          </div>
        </div>
        <div v-if="!module.enabled" class="coming-soon">敬请期待</div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { resetAllStores } from '/@/views/super/airag/aitextbook/user-portal/adapters/stubs'
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import { loadJsonConfig, getModulesConfigPath } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
import { LEARNING_MODULES } from '/@/views/super/airag/aitextbook/user-portal/config/learningModules'

const router = useRouter()
const bookStore = useBookStore()
const authStore = useAuthStore()

const homeTitle = ref('请选择书籍')

// 全部可用模块列表（视觉 / 路由定义统一在 src/config/learningModules.js）
const allModules = LEARNING_MODULES

// 当前显示的模块列表（书籍配置 + 账号模块权限）
const modules = ref([])

/**
 * 取当前书籍的 enabledModules。
 * 返回 null 表示「拿不到书籍配置」——此时不做书籍维度过滤，
 * 但**账号模块权限仍然要过滤**（否则被管理员关掉的模块会因为配置缺失又冒出来）。
 */
async function loadEnabledModuleIds() {
  const bookId = bookStore.currentBookId || localStorage.getItem('currentBookId')
  if (!bookId) return null

  const modulesConfigPath = getModulesConfigPath()
  if (!modulesConfigPath) {
    console.warn('无法获取模块配置路径，使用默认配置')
    return null
  }

  try {
    const config = await loadJsonConfig(modulesConfigPath)
    if (config && config.enabledModules && Array.isArray(config.enabledModules)) {
      return config.enabledModules
    }
    console.warn('模块配置格式不正确，使用默认配置')
    return null
  } catch (error) {
    console.warn('加载书籍模块配置失败，使用默认配置:', error)
    return null
  }
}

// 书籍配置（modules.json）× 账号模块权限：两个维度都通过才显示
async function loadBookModulesConfig() {
  const enabledIds = await loadEnabledModuleIds()
  const visible = allModules.filter((module) => {
    const bookAllows = enabledIds ? enabledIds.includes(module.id) : true
    return bookAllows && authStore.canAccessModule(module.id)
  })
  console.log('书籍启用模块:', enabledIds || '（无配置，全部）')
  console.log('当前账号可见模块:', visible.map((m) => m.id))
  modules.value = visible
}

// 解析当前书籍标题
async function resolveHomeTitle() {
  try {
    const bookId = bookStore.currentBookId || localStorage.getItem('currentBookId')
    if (!bookId) {
      homeTitle.value = '请选择书籍'
      return
    }
    // 优先使用当前书籍的元数据
    const metaTitle = bookStore.currentBookMetadata?.title
    if (metaTitle) {
      homeTitle.value = metaTitle
      return
    }
    // 兜底：从 books.json 中查找标题
    const books = await loadJsonConfig('/src/config/books.json')
    const match = Array.isArray(books) ? books.find(b => String(b.id) === String(bookId)) : null
    homeTitle.value = match?.title || 'AI学习工作台'
  } catch (e) {
    console.warn('解析首页标题失败:', e)
    homeTitle.value = 'AI学习工作台'
  }
}

const handleModuleClick = (module) => {
  if (module.enabled) {
    const bookId = bookStore.currentBookId || localStorage.getItem('currentBookId')
    if (!bookId) {
      message.error('请先选择书籍')
      return
    }
    if (module.id === 'podcast') {
      router.push({ name: 'Podcast', params: { bookId } })
    } else if (module.id === 'flash-cards') {
      router.push({ name: 'FlashCards', params: { bookId } })
    } else {
      router.push(`${module.route}/${bookId}`)
    }
  } else {
    message.info('该功能正在开发中，敬请期待！')
  }
}

// 组件挂载时清空所有store数据并解析标题
onMounted(async () => {
  console.log('进入首页，清空所有页面数据...')
  resetAllStores()
  await resolveHomeTitle()
  await loadBookModulesConfig()
})
</script>

<style scoped>
.home-container {
  min-height: 100vh;
  background: #ffffff;
  padding: 40px 20px;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.home-header {
  text-align: center;
  margin-bottom: 48px;
  color: #333;
}

.home-title {
  font-size: 2.5rem;
  font-weight: 600;
  margin: 0 0 12px 0;
  color: #1a1a1a;
}

.home-subtitle {
  font-size: 1.1rem;
  margin: 0;
  color: #666;
  font-weight: 400;
}

.modules-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 16px;
  max-width: 1000px;
  width: 100%;
}

.module-card {
  background: white;
  border-radius: 12px;
  padding: 20px;
  box-shadow: 0 2px 8px rgba(0,0,0,0.06);
  border: 1px solid #f0f0f0;
  transition: all 0.2s ease;
  cursor: pointer;
  position: relative;
  overflow: hidden;
  display: flex;
  height: 100px; /* 统一卡片高度 */
}

.module-card:hover {
  box-shadow: 0 4px 16px rgba(0,0,0,0.1);
  transform: translateY(-2px);
}

.module-card.module-disabled {
  opacity: 0.7;
  cursor: not-allowed;
}

.module-card.module-disabled:hover {
  transform: none;
  box-shadow: 0 2px 8px rgba(0,0,0,0.06);
}

.module-content {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  flex: 1; /* 填充卡片高度 */
}

.module-icon {
  width: 48px;
  height: 48px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: white;
  font-size: 20px;
}

.module-info {
  flex: 1;
  min-width: 0;
}

.module-title {
  font-size: 1.1rem;
  font-weight: 600;
  color: #333;
  margin: 0 0 6px 0;
}

.module-description {
  font-size: 0.9rem;
  color: #666;
  margin: 0;
}

.coming-soon {
  position: absolute;
  top: 12px;
  right: 12px;
  background: #ff4d4f;
  color: white;
  padding: 4px 10px;
  border-radius: 12px;
  font-size: 12px;
}

@media (max-width: 768px) {
  .module-card {
    padding: 16px;
    height: 130px; /* 移动端保持统一高度，略微缩小 */
  }
  
  .module-content {
    gap: 12px;
  }
  
  .module-icon {
    width: 40px;
    height: 40px;
    font-size: 18px;
  }
  
  .module-title {
    font-size: 1rem;
  }
  
  .module-description {
    font-size: 0.85rem;
  }
}
</style>
