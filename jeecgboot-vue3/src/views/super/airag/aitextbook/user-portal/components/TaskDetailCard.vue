<template>
  <div class="task-detail-card">
    <!-- 卡片标题区域 -->
    <div class="card-header">
      <div class="title-section">
        <h2 class="sub-title">{{ taskData?.pageData?.header?.mainTitle || '复盘浪费九宗罪' }}</h2>
      </div>
      <div class="english-title">{{ taskData?.pageData?.header?.englishSubtitle || 'Study Card' }}</div>
      <div class="header-tools">
        <div class="corner-badge">{{ taskData?.pageData?.header?.hugeNumber || '黄' }}</div>
        <div class="action-section">
          <button
            @click="shareKnowledgeCard"
            class="action-btn share"
            :disabled="isGenerating"
            :aria-label="isGenerating ? '正在生成分享卡片' : '分享卡片'"
            :title="isGenerating ? '正在生成分享卡片' : '分享卡片'"
          >
            <span v-if="isGenerating" class="share-spinner" aria-hidden="true"></span>
            <svg v-else viewBox="0 0 24 24" aria-hidden="true">
              <circle cx="18" cy="5" r="2.5"></circle>
              <circle cx="6" cy="12" r="2.5"></circle>
              <circle cx="18" cy="19" r="2.5"></circle>
              <path d="M8.2 10.8l7.6-4.5M8.2 13.2l7.6 4.5"></path>
            </svg>
            <span class="sr-only">{{ isGenerating ? '生成中...' : '分享卡片' }}</span>
          </button>
        </div>
      </div>
    </div>

    <!-- 内容概述区域 -->
    <div v-if="taskData?.pageData?.introParagraph" class="intro-section">
      <div class="intro-content">
        <h3 class="intro-title">知识概述</h3>
        <p class="intro-text">{{ taskData.pageData.introParagraph }}</p>
      </div>
    </div>

    <!-- 系统类型卡片 -->
    <div class="systems-grid" v-if="taskData?.pageData?.drones">
      <div 
        v-for="(drone, droneIndex) in taskData.pageData.drones" 
        :key="droneIndex"
        class="system-category" 
        :class="getSystemCategoryClass(droneIndex)"
      >
        <div class="category-header">
          <h3 class="category-title">{{ drone.title }}</h3>
          <p class="category-desc">{{ drone.description }}</p>
          <!-- 图片展示 -->
          <!-- <div v-if="drone.imageUrl" class="category-image" style="display: flex; justify-content: center; align-items: center; width: 100%;">
            <img 
              :src="processImageUrl(drone.imageUrl)" 
              :alt="drone.title" 
              style="display: block; margin: 0 auto; max-width: 100%; width: auto; height: 200px; object-fit: cover; border-radius: 12px;"
            />
          </div> -->
        </div>
        <div class="feature-items">
          <div 
            v-for="(feature, featureIndex) in drone.features" 
            :key="featureIndex"
            class="feature-item"
          >
            <div class="feature-number" :class="getSystemCategoryClass(droneIndex)">{{ String(featureIndex + 1).padStart(2, '0') }}</div>
            <div class="feature-content">
              <div class="feature-label">{{ feature.label }}</div>
              <div class="feature-text">{{ feature.text }}</div>
            </div>
          </div>
        </div>
      </div>
    </div>

  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import html2canvas from '/@/views/super/airag/aitextbook/user-portal/adapters/stubs'
import { getCurrentBookId } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'

// Props定义
const props = defineProps({
  // 任务详情对象，包含lesson和unit
  taskDetail: {
    type: Object,
    required: true
  },
  // 任务数据（JSON文件内容）
  taskData: {
    type: Object,
    default: null
  },
  // 任务编号
  taskNumber: {
    type: String,
    required: true
  }
})

// Events定义
const emit = defineEmits(['start-learning', 'ask-ai'])

// 分享功能状态
const isGenerating = ref(false)

// 处理开始学习事件
const handleStartLearning = () => {
  emit('start-learning', props.taskDetail, props.taskData)
}

// 处理AI提问事件
const handleAskAI = () => {
  emit('ask-ai', props.taskDetail, props.taskData)
}

// 分享知识卡片功能
const shareKnowledgeCard = async () => {
  if (isGenerating.value) return
  
  try {
    isGenerating.value = true
    
    // 获取卡片容器元素
    const cardElement = document.querySelector('.task-detail-card')
    if (!cardElement) {
      throw new Error('未找到卡片元素')
    }
    
    // 等待所有图片加载完成
    await waitForImagesToLoad(cardElement)
    
    // 配置html2canvas选项
    const canvasOptions = {
      allowTaint: false,
      useCORS: true,
      scale: 2, // 提高图片质量
      backgroundColor: '#ffffff',
      width: cardElement.offsetWidth,
      height: cardElement.offsetHeight,
      scrollX: 0,
      scrollY: 0,
      logging: false,
      // 保持样式计算
      foreignObjectRendering: false,
      removeContainer: true,
      // 更好的字体渲染
      letterRendering: true,
      // 忽略操作按钮区域
      ignoreElements: (element) => {
        return element.classList.contains('action-section')
      },
      // 代理跨域图片
      proxy: undefined,
      // 图片加载超时时间
      imageTimeout: 10000
    }
    
    // 生成canvas
    const canvas = await html2canvas(cardElement, canvasOptions)
    
    // 转换为blob
    canvas.toBlob((blob) => {
      if (!blob) {
        throw new Error('图片生成失败')
      }
      
      // 创建下载链接
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = `知识卡片_${props.taskData?.pageData?.header?.mainTitle || '无人机系统'}.png`
      
      // 触发下载
      document.body.appendChild(link)
      link.click()
      document.body.removeChild(link)
      
      // 清理资源
      URL.revokeObjectURL(url)
    }, 'image/png', 0.9)
    
  } catch (error) {
    console.error('分享卡片失败:', error)
    // 这里可以添加错误提示
  } finally {
    isGenerating.value = false
  }
}

// 等待图片加载完成
const waitForImagesToLoad = (element) => {
  return new Promise((resolve) => {
    const images = element.querySelectorAll('img')
    if (images.length === 0) {
      resolve()
      return
    }
    
    let loadedCount = 0
    const totalImages = images.length
    
    const checkComplete = () => {
      loadedCount++
      if (loadedCount === totalImages) {
        // 额外等待100ms以确保渲染完成
        setTimeout(resolve, 100)
      }
    }
    
    images.forEach(img => {
      if (img.complete && img.naturalWidth > 0) {
        checkComplete()
      } else {
        img.onload = checkComplete
        img.onerror = checkComplete // 即使加载失败也继续
      }
    })
  })
}

// 图片处理相关
// 开发环境使用代理，生产环境使用完整URL
const IMAGE_BASE_URL = import.meta.env.DEV 
  ? '/testAIImage/' 
  : 'http://fm-cloud-general-prd.oss-cn-shenzhen.aliyuncs.com/testAIImage/'

// 处理图片URL
const processImageUrl = (imageUrl) => {
  if (!imageUrl) return ''
  
  // 去掉文件名中的哈希部分（如 .521bb483）
  let imagePath = imageUrl.replace(/\.([a-f0-9]{8,})\.(jpg|jpeg|png|gif|webp)$/i, '.$2')
  
  // 对路径进行URL编码，特别是@符号
  const encodedPath = imagePath.replace(/@/g, '%40')
  
  // 插入当前书籍ID到 images 路径：images/{bookId}/filename
  const bookId = (typeof getCurrentBookId === 'function' ? getCurrentBookId() : null) || localStorage.getItem('currentBookId')
  const pathWithBookId = (bookId && /^\/?images\//i.test(encodedPath))
    ? encodedPath.replace(/^\/?images\/(.+)/i, `images/${bookId}/$1`)
    : encodedPath

  return `${IMAGE_BASE_URL}${pathWithBookId}`
}

// 获取系统分类的样式类名
const getSystemCategoryClass = (index) => {
  const classes = ['orange', 'blue', 'green']
  return classes[index] || 'orange'
}
</script>

<style scoped>
/*
 * 简单学习式知识卡片：以文档阅读体验为核心，保持白底、细分隔线和单一蓝色主色。
 * 仅调整视觉样式，不改变模板绑定、事件和业务逻辑。
 */
.task-detail-card {
  --ink: #030b1a;
  --text: #495366;
  --subtle: #818999;
  --muted: #a2abbd;
  --line: #ebeef5;
  --surface: #f5f7fa;
  --primary: #258aff;
  --primary-hover: #469cff;
  --primary-soft: #e9f3ff;
  --accent: #258aff;
  width: 100%;
  max-width: 800px;
  min-height: 100%;
  margin: 0 auto;
  overflow: hidden;
  color: var(--ink);
  background: #f6f9fd;
  font-family: 'PingFang SC', 'Microsoft YaHei', -apple-system, BlinkMacSystemFont,
    'Segoe UI', sans-serif;
  -webkit-font-smoothing: antialiased;
}

/* 顶部信息区：模拟文档详情页的清晰标题栏 */
.card-header {
  position: relative;
  min-height: 132px;
  padding: 30px 32px 26px;
  overflow: hidden;
  text-align: left;
  background:
    radial-gradient(circle at 86% 24%, rgba(37, 138, 255, 0.13), transparent 25%),
    radial-gradient(circle at 68% 120%, rgba(123, 97, 255, 0.08), transparent 34%),
    linear-gradient(112deg, #ffffff 0%, #f5faff 55%, #edf6ff 100%);
  border-bottom: 1px solid #e2ebf6;
}

.card-header::before {
  position: absolute;
  right: 88px;
  bottom: 20px;
  width: 7px;
  height: 7px;
  background: #7b61ff;
  border-radius: 50%;
  box-shadow:
    24px -26px 0 -1px rgba(37, 138, 255, 0.38),
    48px 7px 0 -2px rgba(18, 168, 137, 0.32);
  content: '';
  pointer-events: none;
}

.card-header::after {
  position: absolute;
  right: 32px;
  bottom: -36px;
  width: 128px;
  height: 128px;
  border: 1px solid rgba(37, 138, 255, 0.12);
  border-radius: 50%;
  box-shadow: 0 0 0 18px rgba(37, 138, 255, 0.025);
  content: '';
  pointer-events: none;
}

.title-section {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: flex-start;
  max-width: calc(100% - 120px);
  margin: 0 120px 8px 0;
}

.sub-title {
  margin: 0;
  overflow-wrap: anywhere;
  color: var(--ink);
  font-size: 24px;
  font-weight: 600;
  line-height: 32px;
  letter-spacing: 0;
}

.english-title {
  position: relative;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-top: 0;
  color: var(--muted);
  font-size: 12px;
  font-weight: 400;
  line-height: 18px;
  letter-spacing: 0.2px;
  text-transform: uppercase;
}

.english-title::before {
  width: 16px;
  height: 2px;
  background: var(--primary);
  content: '';
}

.header-tools {
  position: absolute;
  z-index: 2;
  top: 26px;
  right: 32px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.corner-badge {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  color: #1677e8;
  background: linear-gradient(145deg, #edf6ff, #dcecff);
  border: 1px solid #cfe4ff;
  border-radius: 8px;
  box-shadow: none;
  font-size: 16px;
  font-weight: 600;
  line-height: 1;
  text-shadow: none;
  backdrop-filter: none;
}

/* 概述区：像文档摘要一样简洁，不使用左边框 */
.intro-section {
  padding: 24px 32px 26px;
  background:
    radial-gradient(circle at 94% 18%, rgba(37, 138, 255, 0.08), transparent 24%),
    linear-gradient(105deg, #ffffff 0%, #f9fcff 66%, #f2f8ff 100%);
  border-bottom: 1px solid #e5edf7;
}

.intro-content {
  max-width: 100%;
  text-align: left;
}

.intro-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 10px;
  color: var(--ink);
  font-size: 16px;
  font-weight: 600;
  line-height: 26px;
}

.intro-title::before {
  width: 8px;
  height: 8px;
  flex: 0 0 8px;
  background: var(--primary);
  border-radius: 50%;
  box-shadow: 0 0 0 5px rgba(37, 138, 255, 0.1);
  content: '';
}

.intro-text {
  margin: 0;
  padding: 0;
  color: var(--text);
  background: transparent;
  border: 0;
  border-radius: 0;
  box-shadow: none;
  font-size: 14px;
  font-weight: 400;
  line-height: 24px;
  text-align: left;
}

/* 分类区：使用顶部色带区分类型，明确避免左边框 */
.systems-grid {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 16px;
  padding: 24px 32px 28px;
  background:
    radial-gradient(circle at 92% 2%, rgba(37, 138, 255, 0.055), transparent 24%),
    linear-gradient(180deg, #f4f8fd 0%, #f7f9fc 100%);
}

.system-category,
.system-category.orange,
.system-category.blue,
.system-category.green {
  --accent: var(--primary);
  --accent-soft: #edf6ff;
  --accent-faint: rgba(37, 138, 255, 0.055);
  position: relative;
  padding: 22px 24px 8px;
  overflow: hidden;
  background:
    radial-gradient(circle at 100% 0%, var(--accent-faint), transparent 34%),
    linear-gradient(135deg, var(--accent-soft) 0%, #ffffff 32%, #ffffff 100%) !important;
  border: 1px solid #e4eaf2;
  border-radius: 8px;
  box-shadow: 0 2px 12px rgba(73, 83, 102, 0.06);
  transition: box-shadow 0.2s ease, transform 0.2s ease;
}

.system-category.orange {
  --accent: #f07a32;
  --accent-soft: #fff7f0;
  --accent-faint: rgba(240, 122, 50, 0.08);
}

.system-category.blue {
  --accent: #258aff;
  --accent-soft: #f1f7ff;
  --accent-faint: rgba(37, 138, 255, 0.075);
}

.system-category.green {
  --accent: #12a889;
  --accent-soft: #effaf7;
  --accent-faint: rgba(18, 168, 137, 0.075);
}

.system-category:hover {
  border-color: color-mix(in srgb, var(--accent) 20%, #dfe5ee);
  box-shadow: 0 8px 24px rgba(55, 78, 108, 0.1);
  transform: translateY(-2px);
}

.system-category::before {
  position: absolute;
  top: 20px;
  right: 24px;
  color: var(--accent);
  content: counter(knowledge-section, decimal-leading-zero);
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
  font-weight: 600;
  line-height: 18px;
  opacity: 0.72;
}

.systems-grid {
  counter-reset: knowledge-section;
}

.system-category {
  counter-increment: knowledge-section;
}

.category-header {
  margin: 0 0 4px;
  padding: 0 42px 17px 0;
  text-align: left;
  border-bottom: 1px solid var(--line);
}

.category-title,
.orange .category-title,
.blue .category-title,
.green .category-title {
  display: block;
  margin: 0 0 6px;
  padding: 0;
  overflow-wrap: anywhere;
  color: color-mix(in srgb, var(--accent) 78%, var(--ink));
  background: transparent;
  border-radius: 0;
  box-shadow: none;
  font-size: 16px;
  font-weight: 600;
  line-height: 26px;
  text-shadow: none;
  letter-spacing: 0;
}

.category-title::before {
  display: none;
}

.category-desc {
  max-width: 620px;
  margin: 0;
  color: #69758a;
  font-size: 13px;
  font-weight: 400;
  line-height: 21px;
}

/* 预留图片样式，当前图片节点仍按原模板保持注释状态 */
.category-image {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  margin-top: 16px;
}

.category-image img {
  display: block;
  width: auto;
  max-width: 100%;
  height: 200px;
  object-fit: cover;
  border-radius: 8px;
  box-shadow: 0 2px 12px rgba(73, 83, 102, 0.1);
  transition: transform 0.2s ease;
}

.category-image img:hover {
  transform: scale(1.02);
}

/* 内容条目：以分隔线建立阅读节奏，不添加左侧装饰线 */
.feature-items {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0;
}

.feature-item {
  position: relative;
  display: flex;
  min-width: 0;
  min-height: 82px;
  align-items: flex-start;
  gap: 12px;
  padding: 16px 18px 16px 0;
  overflow: visible;
  background: transparent;
  border: 0;
  border-bottom: 1px solid var(--line);
  border-radius: 0;
  transition: background-color 0.2s ease;
}

.feature-item:nth-child(odd) {
  padding-right: 18px;
  border-right: 1px solid var(--line);
}

.feature-item:nth-child(even) {
  padding-left: 18px;
}

.feature-item:nth-last-child(-n + 2) {
  border-bottom: 0;
}

.feature-item::before {
  display: none;
}

.feature-item:hover {
  background: var(--accent-soft);
  border-color: var(--line);
  box-shadow: none;
  transform: none;
}

.feature-number,
.feature-number.orange,
.feature-number.blue,
.feature-number.green {
  display: flex;
  width: 24px;
  min-width: 24px;
  height: 24px;
  flex: 0 0 24px;
  align-items: center;
  justify-content: center;
  padding: 0;
  color: var(--accent);
  background: var(--primary-soft);
  border: 0;
  border-radius: 6px;
  box-shadow: none;
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  font-size: 11px;
  font-weight: 600;
  line-height: 24px;
  text-align: center;
  transition: background-color 0.2s ease, color 0.2s ease;
}

.feature-number.orange {
  color: #e8742a;
  background: #fff1e8;
}

.feature-number.blue {
  color: #258aff;
  background: #e9f3ff;
}

.feature-number.green {
  color: #0eb893;
  background: #e8fbf6;
}

.feature-item:hover .feature-number {
  color: #ffffff;
  background: var(--accent);
  box-shadow: none;
  transform: none;
}

.feature-content {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 3px;
}

.feature-label {
  overflow-wrap: anywhere;
  color: var(--ink);
  font-size: 14px;
  font-weight: 600;
  line-height: 22px;
  letter-spacing: 0;
  text-transform: none;
}

.feature-text {
  overflow-wrap: anywhere;
  color: var(--text);
  font-size: 13px;
  font-weight: 400;
  line-height: 21px;
}

/* 标题栏右上角操作：分享采用独立图标按钮，不占用正文阅读空间 */
.action-section {
  display: flex;
  flex: 0 0 auto;
  padding: 0;
  background: transparent;
  border: 0;
}

.action-btn {
  position: relative;
  display: inline-flex;
  width: 40px;
  height: 40px;
  flex: 0 0 40px;
  align-items: center;
  justify-content: center;
  padding: 0;
  color: var(--primary);
  background: #ffffff;
  border: 1px solid #dce8f7;
  border-radius: 10px;
  box-shadow: 0 3px 10px rgba(37, 138, 255, 0.1);
  cursor: pointer;
  transition: background-color 0.2s ease, border-color 0.2s ease,
    box-shadow 0.2s ease, transform 0.2s ease;
}

.action-btn:hover:not(:disabled) {
  color: #ffffff;
  background: var(--primary);
  border-color: var(--primary);
  box-shadow: 0 6px 16px rgba(37, 138, 255, 0.22);
  transform: translateY(-1px);
}

.action-btn:active:not(:disabled) {
  background: #1479ed;
  transform: translateY(0);
}

.action-btn:focus-visible {
  outline: 2px solid var(--primary);
  outline-offset: 2px;
}

.action-btn:disabled {
  color: var(--subtle);
  background: var(--surface);
  border-color: var(--line);
  box-shadow: none;
  cursor: wait;
}

.action-btn svg {
  width: 18px;
  height: 18px;
  overflow: visible;
  fill: currentColor;
  stroke: currentColor;
  stroke-linecap: round;
  stroke-width: 1.7;
}

.share-spinner {
  width: 17px;
  height: 17px;
  border: 2px solid #cfdef0;
  border-top-color: var(--primary);
  border-radius: 50%;
  animation: share-spin 0.8s linear infinite;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}

@keyframes share-spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 768px) {
  .card-header {
    min-height: 126px;
    padding: 28px 20px 24px;
  }

  .card-header::after {
    right: -44px;
    bottom: -44px;
    width: 108px;
    height: 108px;
  }

  .title-section {
    max-width: calc(100% - 104px);
    margin-right: 104px;
  }

  .sub-title {
    font-size: 20px;
    line-height: 28px;
  }

  .english-title {
    font-size: 11px;
  }

  .header-tools {
    top: 24px;
    right: 20px;
    gap: 7px;
  }

  .corner-badge {
    width: 40px;
    height: 40px;
    border-radius: 6px;
    font-size: 14px;
  }

  .intro-section {
    padding: 20px;
  }

  .intro-text {
    font-size: 14px;
    line-height: 23px;
  }

  .systems-grid {
    gap: 12px;
    padding: 16px 12px 20px;
  }

  .system-category,
  .system-category.orange,
  .system-category.blue,
  .system-category.green {
    padding: 20px 16px 4px;
    border-radius: 8px;
  }

  .system-category::before {
    top: 18px;
    right: 16px;
  }

  .category-header {
    padding-right: 32px;
    padding-bottom: 14px;
  }

  .category-title,
  .orange .category-title,
  .blue .category-title,
  .green .category-title {
    font-size: 15px;
    line-height: 24px;
  }

  .category-desc {
    font-size: 12px;
    line-height: 20px;
  }

  .feature-items {
    grid-template-columns: 1fr;
  }

  .feature-item,
  .feature-item:nth-child(odd),
  .feature-item:nth-child(even) {
    min-height: 0;
    padding: 14px 0;
    border-right: 0;
    border-bottom: 1px solid var(--line);
  }

  .feature-item:nth-last-child(-n + 2) {
    border-bottom: 1px solid var(--line);
  }

  .feature-item:last-child {
    border-bottom: 0;
  }

  .feature-text {
    font-size: 13px;
    line-height: 20px;
  }

  .action-btn {
    width: 38px;
    height: 38px;
    flex-basis: 38px;
  }
}

@media (max-width: 480px) {
  .task-detail-card {
    min-height: auto;
  }

  .card-header {
    min-height: 108px;
    padding: 22px 16px 20px;
  }

  .card-header::after {
    right: -54px;
    bottom: -54px;
    width: 96px;
    height: 96px;
  }

  .title-section {
    max-width: calc(100% - 92px);
    margin-right: 92px;
    margin-bottom: 6px;
  }

  .sub-title {
    font-size: 18px;
    line-height: 26px;
  }

  .header-tools {
    top: 18px;
    right: 16px;
    gap: 6px;
  }

  .corner-badge {
    width: 36px;
    height: 36px;
    font-size: 13px;
  }

  .intro-section {
    padding: 16px;
  }

  .intro-title {
    margin-bottom: 7px;
    font-size: 15px;
    line-height: 23px;
  }

  .systems-grid {
    gap: 10px;
    padding: 10px 8px 14px;
  }

  .system-category,
  .system-category.orange,
  .system-category.blue,
  .system-category.green {
    padding: 17px 13px 3px;
    box-shadow: none;
  }

  .system-category:hover {
    transform: none;
  }

  .category-header {
    padding-right: 28px;
    padding-bottom: 12px;
  }

  .feature-item,
  .feature-item:nth-child(odd),
  .feature-item:nth-child(even) {
    gap: 10px;
    padding: 12px 0;
  }

  .feature-label {
    font-size: 13px;
    line-height: 20px;
  }

  .action-btn {
    width: 36px;
    height: 36px;
    flex-basis: 36px;
    border-radius: 9px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .system-category,
  .feature-item,
  .feature-number,
  .category-image img,
  .action-btn {
    transition: none;
  }

  .share-spinner {
    animation: none;
  }
}
</style>
