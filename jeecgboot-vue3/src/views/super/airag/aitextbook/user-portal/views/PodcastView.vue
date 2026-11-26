<template>
  <div class="podcast-page">
    <NavigationHeader title="AI教学播客" :use-history-back="false" :back-to="backToLocation" />
    
    <div class="podcast-container">
      <div class="podcast-header">
        <h1>精选播客</h1>
        <p>将课本知识借助大模型生成的播客内容，学习更轻松</p>
      </div>

      <!-- 审核汇总条：只在可审核角色 + 审核服务可用时出现 -->
      <div v-if="hasReviewSummary" class="review-summary-slot">
        <ReviewSummaryBar
          :title="reviewSummaryTitle"
          :tone="reviewTone"
          :notice-count="podcastNoticeCount"
          @jump="jumpToFirstReviewTarget"
        />
      </div>
      
      <!-- 示例播客卡片区域 -->
      <div class="sample-podcasts-section">
        
        <div class="podcast-cards-grid">
          <div 
            v-for="podcast in samplePodcasts" 
            :key="podcast.id"
            class="podcast-card"
            :data-lesson-id="String(podcast.lessonid)"
            :class="{ 'review-highlight': highlightedLessonId === String(podcast.lessonid) }"
            @click="goToPodcastDetail(podcast.id)"
          >
            <div class="podcast-cover">
              <img :src="resolveAssetUrl(podcast.cover)" :alt="podcast.title" />
              <div class="play-overlay">
                <PlayCircleOutlined class="play-icon" />
              </div>
              <LessonReviewBadge
                class="podcast-review-badge"
                :marker="getReviewMarker(podcast.lessonid)"
                :has-notice="hasUnreadNoticeFor(podcast.lessonid)"
                :version-checkable="isPodcastVersionChecked(podcast.lessonid)"
              />
            </div>
            
            <div class="podcast-info">
              <h3 class="podcast-title">{{ podcast.title }}</h3>
              <p class="podcast-description">{{ podcast.description }}</p>
              
              <div class="podcast-meta">
                <span class="duration">
                  <ClockCircleOutlined />
                  {{ podcast.duration }}
                </span>
                <span class="category">
                  <TagOutlined />
                  {{ podcast.category }}
                </span>
              </div>
              
              <div class="knowledge-points" v-if="podcast.knowledgePoints">
                <span 
                  v-for="point in podcast.knowledgePoints.slice(0, 3)" 
                  :key="point"
                  class="knowledge-tag"
                >
                  {{ point.title }}
                </span>
                <span v-if="podcast.knowledgePoints.length > 3" class="more-tags">
                  +{{ podcast.knowledgePoints.length - 3 }}
                </span>
              </div>
            </div>
          </div>
        </div>
      </div>
      
      <div class="text-input-section" v-if="false">
        <div class="input-header">
          <h3>输入播客主题</h3>
          <span class="text-count">{{ topic.length }}/100</span>
        </div>
        <a-input
          v-model:value="topic"
          placeholder="请输入播客主题，例如：AI 安全、量化投资、教育科技"
          :maxlength="100"
          allow-clear
        />
        
        <div class="input-header">
          <h3>输入文本内容</h3>
          <span class="text-count">{{ textContent.length }}/5000</span>
        </div>
        <a-textarea
          v-model:value="textContent"
          placeholder="请粘贴或输入您想要转换为播客的文本内容..."
          :rows="8"
          :maxlength="5000"
          show-count
        />
        <div class="input-actions">
          <a-button 
            type="primary" 
            size="large"
            :loading="isGenerating"
            :disabled="!textContent.trim()"
            @click="generatePodcast"
          >
            <CustomerServiceOutlined v-if="!isGenerating" />
            {{ isGenerating ? '正在生成...' : '生成播客' }}
          </a-button>
          <a-button @click="clearText" :disabled="!textContent.trim()">
            <ClearOutlined />
            清空文本
          </a-button>
        </div>
      </div>
      
      <div v-if="errorMessage" class="error-section">
        <a-alert 
          :message="errorMessage" 
          type="error" 
          closable 
          @close="errorMessage = ''"
        />
      </div>
    </div>
  </div>
</template>

<script>
import { ref, onMounted, computed, nextTick } from 'vue'
import { Input, Textarea, Button, Alert, message } from 'ant-design-vue'
import { 
  CustomerServiceOutlined,
  ClearOutlined,
  PlayCircleOutlined,
  ClockCircleOutlined,
  TagOutlined
} from '@ant-design/icons-vue'
import NavigationHeader from '/@/views/super/airag/aitextbook/user-portal/components/NavigationHeader.vue'
import LessonReviewBadge from '/@/views/super/airag/aitextbook/user-portal/components/review/LessonReviewBadge.vue'
import ReviewSummaryBar from '/@/views/super/airag/aitextbook/user-portal/components/review/ReviewSummaryBar.vue'
import { useReviewMarkers, isVersionCheckable } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewMarkers'
import { useReviewNotices } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewNotices'
import { generatePodcastAudio } from '/@/views/super/airag/aitextbook/user-portal/adapters/stubs'
import { useRoute, useRouter } from 'vue-router'
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book'
import { getPodcastsPath, loadJsonConfig, warmContentManifest, getContentRevmap } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
import { resolvePodcastAssetUrl } from '/@/views/super/airag/aitextbook/user-portal/utils/podcastAsset'
import { computePodcastLessonVersions, toText } from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'

export default {
  name: 'PodcastView',
  components: {
    'a-input': Input,
    'a-textarea': Textarea,
    'a-button': Button,
    'a-alert': Alert,
    NavigationHeader,
    LessonReviewBadge,
    ReviewSummaryBar,
    CustomerServiceOutlined,
    ClearOutlined,
    PlayCircleOutlined,
    ClockCircleOutlined,
    TagOutlined
  },
  setup() {
    const router = useRouter()
    const route = useRoute()
    const bookStore = useBookStore()
    
    const bookId = computed(() => route.params.bookId || bookStore.currentBookId || localStorage.getItem('currentBookId'))
    const backToLocation = computed(() => ({ name: 'Home', params: { bookId: bookId.value } }))
    
    const topic = ref('')
    const textContent = ref('')
    const isGenerating = ref(false)
    const errorMessage = ref('')
    const samplePodcasts = ref([])
    // 汇总条「定位」后短暂高亮的课时
    const highlightedLessonId = ref('')

    /* ---- 审核标记（播客卡片角标 / 顶部汇总条）---- */
    // 台词修订同样影响审核状态；只需一次轻量清单请求，不逐集拉取全文。
    const transcriptRevs = ref({})
    const podcastVersions = computed(() => computePodcastLessonVersions(samplePodcasts.value, transcriptRevs.value))
    const {
      hasSummary: hasReviewSummary,
      summaryTitle: reviewSummaryTitle,
      tone: reviewTone,
      getMarker: getReviewMarker,
      firstAttentionId: firstReviewAttentionId,
      records: reviewRecords,
      versions: reviewVersions,
      load: loadReviewMarkers
    } = useReviewMarkers({
      bookId,
      contentType: 'podcast',
      contentVersions: podcastVersions
    })

    /**
     * 该播客的结论是否真的经过版本核对（书级 / 老记录 / 算不出版本 → false），
     * 角标 tooltip 据此补「无内容版本 · 无法判断内容是否更新」。
     */
    const isPodcastVersionChecked = (lessonId) => {
      const id = toText(lessonId)
      if (!id) return false
      return isVersionCheckable(reviewRecords.value.get(id) || null, reviewVersions.value.get(id))
    }

    /* ---- 复审通知（管理员「已按意见处理」后留给老师的说明）---- */
    const {
      hasUnreadFor: hasUnreadNoticeFor,
      unreadCountForType: unreadNoticeCountForType
    } = useReviewNotices({ bookId, contentType: 'podcast' })

    /** 本书播客里未读的复审通知条数（汇总条上的紫色药丸） */
    const podcastNoticeCount = computed(() => unreadNoticeCountForType('podcast'))

    /** 汇总条点击：滚到第一个待复核（无则第一个待审核）的播客卡片并短暂高亮 */
    const jumpToFirstReviewTarget = async () => {
      const targetId = toText(firstReviewAttentionId.value)
      if (!targetId) return
      await nextTick()
      const card = document.querySelector(`.podcast-card[data-lesson-id="${targetId}"]`)
      if (!card) return
      if (typeof card.scrollIntoView === 'function') {
        card.scrollIntoView({ behavior: 'smooth', block: 'center' })
      }
      highlightedLessonId.value = targetId
      setTimeout(() => {
        if (highlightedLessonId.value === targetId) highlightedLessonId.value = ''
      }, 1500)
    }
    
    /*
     * 资源解析
     *
     * 播客的音频 / 封面 / 字幕已经整体迁到 OSS（bookData 内部层级一个都没改），
     * 所以这里不再用 import.meta.glob('//textbook-covers/**') 把它们打进产物 ——
     * 那等于把 780MB 音频塞进构建流程，换一版录音还得重新发版。
     * podcasts.json 里仍然存相对路径，只在渲染这一刻翻译成 OSS 地址。
     *
     * /src/statics/podcast/** 是仓库里遗留的少量本地资源，保留原有打包索引。
     */
    const assetMap = import.meta.glob('/src/statics/podcast/**', {
      eager: true,
      query: '?url',
      import: 'default'
    })
    const resolveAssetUrl = (path) => {
      if (!path) return ''
      // 播客媒体 → OSS（http / blob / data 也在这里原样透传）
      const podcastUrl = resolvePodcastAssetUrl(path)
      if (podcastUrl) return podcastUrl
      if (/^https?:\/\//.test(path) || path.startsWith('/')) return path
      let normalized = path
      if (path.startsWith('/@/views/super/airag/aitextbook/user-portal/')) normalized = path.replace(/^@\//, '/src/')
      if (path.startsWith('src/')) normalized = '/' + path
      return assetMap[normalized] || normalized
    }
    
    // 加载播客示例数据
    const loadSamplePodcasts = async () => {
      try {
        const idFromRoute = route.params.bookId || bookStore.currentBookId || localStorage.getItem('currentBookId')
        const podcastsPath = idFromRoute ? `config/bookData/${idFromRoute}/podcasts.json` : getPodcastsPath()
        if (podcastsPath) {
          const data = await loadJsonConfig(podcastsPath)
          samplePodcasts.value = data || []
        }
      } catch (error) {
        console.warn('加载示例播客数据失败:', error)
        samplePodcasts.value = []
      }
    }
    
    // 从文本内容中提取知识点关键词
    const extractKnowledgePoints = (text) => {
      // 简单的关键词提取逻辑，实际项目中可以使用更复杂的NLP算法
      const keywords = []
      const commonTechs = ['AI', '人工智能', '机器学习', '深度学习', '神经网络', '算法', '数据', '技术', '创新', '应用', '发展', '未来', '智能', '自动化', '数字化']
      const commonFinance = ['投资', '金融', '资本', '市场', '经济', '理财', '股票', '基金', '风险', '收益', '策略', '分析']
      const commonEducation = ['教育', '学习', '知识', '培训', '课程', '学校', '学生', '老师', '教学', '研究', '学术']
      
      const allKeywords = [...commonTechs, ...commonFinance, ...commonEducation]
      
      allKeywords.forEach(keyword => {
        if (text.includes(keyword) && !keywords.includes(keyword)) {
          keywords.push(keyword)
        }
      })
      
      // 限制返回最多5个关键词
      return keywords.slice(0, 5)
    }
    
    // 保存生成的播客到本地存储
    const saveGeneratedPodcast = (podcastData) => {
      const savedPodcasts = JSON.parse(localStorage.getItem('generatedPodcasts') || '[]')
      savedPodcasts.unshift(podcastData) // 添加到数组开头
      
      // 只保留最近的10个生成的播客
      if (savedPodcasts.length > 10) {
        savedPodcasts.splice(10)
      }
      
      localStorage.setItem('generatedPodcasts', JSON.stringify(savedPodcasts))
    }
    
    // 跳转到播客详情页面
    const goToPodcastDetail = (podcastId) => {
      const bookId = bookStore.currentBookId || localStorage.getItem('currentBookId')
      if (!bookId) {
        message.error('请先选择书籍')
        return
      }
      router.push(`/textbook-portal/podcastdetail/${bookId}/${podcastId}`)
    }
    
    // 清空文本
    const clearText = () => {
      topic.value = ''
      textContent.value = ''
      errorMessage.value = ''
    }
    
    // 生成播客
    const generatePodcast = async () => {
      if (!topic.value.trim()) {
        message.error('请输入播客主题')
        return
      }
      if (!textContent.value.trim()) {
        message.error('请输入文本内容')
        return
      }
      
      isGenerating.value = true
      errorMessage.value = ''
      
      try {
        const result = await generatePodcastAudio({
          text: textContent.value.trim(),
          topic: topic.value.trim()
        })
        console.log('播客生成结果:', result)

        
        // 处理音频数据
        let audioUrl = ''
        let audioDuration = 0
        if (result.audioData) {
          const audioBlob = base64ToBlob(result.audioData.audio_data, 'audio/mp3')
          audioUrl = URL.createObjectURL(audioBlob)
          // 估算时长，实际中可以从音频文件中获取
          audioDuration = 300 // 5分钟默认值
        }
        
        // 处理字幕数据
        let subtitles = []
        if (result.audioData.subtitles) {
          if (typeof result.audioData.subtitles === 'string') {
            subtitles = parseSRTSubtitles(result.audioData.subtitles)
          } else if (Array.isArray(result.audioData.subtitles)) {
            subtitles = result.audioData.subtitles
          }
        }
        
        // 创建生成的播客数据并跳转到详情页面
        const generatedPodcast = {
          id: 'generated_' + Date.now(),
          title: topic.value.trim(),
          description: result.description,
          cover: 'https://images.unsplash.com/photo-1590602847861-f357a9332bbc?w=600&h=400&fit=crop',
          duration: formatDuration(audioDuration),
          category: '用户生成',
          publishDate: new Date().toISOString().split('T')[0],
          audioUrl: audioUrl,
          knowledgePoints: result.knowledgePoints,
          subtitles: result.audioData.subtitles,
          isGenerated: true
        }
        
        // 将生成的播客数据存储到本地存储中
        saveGeneratedPodcast(generatedPodcast)
        
        // 跳转到播客详情页面
        const bookId = bookStore.currentBookId || localStorage.getItem('currentBookId')
        router.push(`/textbook-portal/podcastdetail/${bookId}/${generatedPodcast.id}`)
        
      } catch (error) {
        console.error('生成播客失败:', error)
        errorMessage.value = '生成播客失败：' + (error.message || '请稍后重试')
      } finally {
        isGenerating.value = false
      }
    }
    
    // 解析SRT格式字幕
    const parseSRTSubtitles = (srtText) => {
      const subtitles = []
      const blocks = srtText.trim().split('\n\n')
      
      for (const block of blocks) {
        const lines = block.trim().split('\n')
        if (lines.length >= 3) {
          const index = lines[0]
          const timeRange = lines[1]
          const text = lines.slice(2).join('\n')
          
          // 解析时间范围 "00:00:00,000 --> 00:00:18,800"
          const timeMatch = timeRange.match(/(\d{2}):(\d{2}):(\d{2}),(\d{3}) --> (\d{2}):(\d{2}):(\d{2}),(\d{3})/)
          
          if (timeMatch) {
            const startTime = parseTimeToSeconds(
              parseInt(timeMatch[1]), // hours
              parseInt(timeMatch[2]), // minutes  
              parseInt(timeMatch[3]), // seconds
              parseInt(timeMatch[4])  // milliseconds
            )
            
            const endTime = parseTimeToSeconds(
              parseInt(timeMatch[5]), // hours
              parseInt(timeMatch[6]), // minutes
              parseInt(timeMatch[7]), // seconds
              parseInt(timeMatch[8])  // milliseconds
            )
            
            subtitles.push({
              index: parseInt(index),
              start: startTime,
              end: endTime,
              text: text.trim()
            })
          }
        }
      }
      
      return subtitles
    }
    
    // 将时间转换为秒数
    const parseTimeToSeconds = (hours, minutes, seconds, milliseconds) => {
      return hours * 3600 + minutes * 60 + seconds + milliseconds / 1000
    }
    
    // Base64转Blob
    const base64ToBlob = (base64Data, contentType) => {
      const byteCharacters = atob(base64Data)
      const byteNumbers = new Array(byteCharacters.length)
      
      for (let i = 0; i < byteCharacters.length; i++) {
        byteNumbers[i] = byteCharacters.charCodeAt(i)
      }
      
      const byteArray = new Uint8Array(byteNumbers)
      return new Blob([byteArray], { type: contentType })
    }
    
    // 格式化时长
    const formatDuration = (seconds) => {
      if (!seconds) return '00:00'
      const mins = Math.floor(seconds / 60)
      const secs = Math.floor(seconds % 60)
      return `${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}`
    }
    
    // 组件挂载时加载数据
    onMounted(async () => {
      await Promise.all([loadSamplePodcasts(), warmContentManifest(bookId.value)])
      transcriptRevs.value = getContentRevmap(bookId.value, 'podcast')
      // 拿不到审核汇总就静默跳过，不影响播客浏览与播放
      loadReviewMarkers().catch(() => null)
    })

    return {
      topic,
      textContent,
      isGenerating,
      errorMessage,
      samplePodcasts,
      hasReviewSummary,
      reviewSummaryTitle,
      reviewTone,
      getReviewMarker,
      podcastNoticeCount,
      hasUnreadNoticeFor,
      isPodcastVersionChecked,
      highlightedLessonId,
      jumpToFirstReviewTarget,
      resolveAssetUrl,
      goToPodcastDetail,
      clearText,
      generatePodcast,
      backToLocation,
      bookId
    }
  }
}
</script>

<style scoped>
.podcast-page {
  min-height: 100vh;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  position: relative;
}

.podcast-page::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: linear-gradient(135deg, 
    rgba(102, 126, 234, 0.1) 0%, 
    rgba(118, 75, 162, 0.1) 50%, 
    rgba(255, 255, 255, 0.05) 100%);
  z-index: 1;
}

.podcast-container {
  max-width: 1000px;
  margin: 0 auto;
  padding: 32px 24px;
  position: relative;
  z-index: 2;
}

.podcast-header {
  text-align: center;
  margin-bottom: 48px;
  color: white;
}

.podcast-header h1 {
  font-size: 2.5rem;
  font-weight: 700;
  margin: 0 0 16px 0;
  text-shadow: 0 2px 4px rgba(0, 0, 0, 0.3);
  color: white;
}

.podcast-header p {
  font-size: 1.1rem;
  margin: 0;
  opacity: 0.9;
  text-shadow: 0 1px 2px rgba(0, 0, 0, 0.2);
}

.text-input-section {
  background: rgba(255, 255, 255, 0.95);
  backdrop-filter: blur(20px);
  border-radius: 20px;
  padding: 32px;
  margin-bottom: 32px;
  box-shadow: 0 8px 32px rgba(0, 0, 0, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.2);
}

/* 示例播客卡片区域样式 */
.sample-podcasts-section {
  background: rgba(255, 255, 255, 0.95);
  backdrop-filter: blur(20px);
  border-radius: 20px;
  padding: 32px;
  margin-bottom: 32px;
  box-shadow: 0 8px 32px rgba(0, 0, 0, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.2);
}

.section-header {
  text-align: center;
  margin-bottom: 32px;
}

.section-header h2 {
  font-size: 1.8rem;
  font-weight: 700;
  color: #2c3e50;
  margin: 0 0 12px 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
}

.section-header h2::before {
  content: '🎧';
  font-size: 1.2em;
}

.section-header p {
  color: #6c757d;
  font-size: 1.1rem;
  margin: 0;
}

.podcast-cards-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 24px;
  margin-top: 24px;
}

.review-summary-slot {
  max-width: 880px;
  margin: -24px auto 28px;
}
.podcast-card.review-highlight {
  box-shadow: 0 0 0 2px rgba(124, 58, 237, 0.55), 0 4px 16px rgba(0, 0, 0, 0.08);
}
.podcast-review-badge {
  position: absolute;
  top: 8px;
  left: 8px;
  z-index: 3;
}
.podcast-card {
  border-radius: 16px;
  overflow: hidden;
  cursor: pointer;
  transition: all 0.3s ease;
  box-shadow: 0 4px 16px rgba(0, 0, 0, 0.08);
  border: 1px solid rgba(102, 126, 234, 0.08);
  position: relative;
  padding: 16px;
  backdrop-filter: blur(10px);
}

.podcast-card:hover {
  transform: translateY(-6px);
  box-shadow: 0 12px 32px rgba(102, 126, 234, 0.15);
  border-color: rgba(102, 126, 234, 0.2);
  background: linear-gradient(135deg, #ffffff 0%, #f8f9fc 100%);
}

.podcast-cover {
  position: relative;
  aspect-ratio: 1;
  overflow: hidden;
  border-radius: 12px;
  margin-bottom: 4px;
  box-shadow: 0 4px 20px rgba(0, 0, 0, 0.15);
  background: linear-gradient(135deg, #f8f9fa 0%, #e9ecef 100%);
}

.podcast-cover img {
  width: 100%;
  height: 100%;
  object-fit: contain;
  transition: all 0.3s ease;
  border-radius: 12px;
}

.podcast-card:hover .podcast-cover {
  transform: translateY(-2px);
  box-shadow: 0 8px 25px rgba(102, 126, 234, 0.25);
}

.podcast-card:hover .podcast-cover img {
  transform: scale(1.02);
}

.play-overlay {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: linear-gradient(135deg, rgba(102, 126, 234, 0.85) 0%, rgba(118, 75, 162, 0.85) 100%);
  display: flex;
  align-items: center;
  justify-content: center;
  opacity: 0;
  transition: all 0.3s ease;
  border-radius: 12px;
  backdrop-filter: blur(2px);
}

.podcast-card:hover .play-overlay {
  opacity: 1;
}

.play-icon {
  font-size: 3rem;
  color: white;
  transition: all 0.3s ease;
  text-shadow: 0 2px 4px rgba(0, 0, 0, 0.3);
}

.podcast-card:hover .play-icon {
  transform: scale(1.1);
}

.podcast-info {
  padding: 16px 0 0 0;
}

.podcast-title {
  font-size: 1.2rem;
  font-weight: 600;
  color: #2c3e50;
  margin: 0 0 8px 0;
  line-height: 1.4;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.podcast-description {
  color: #6c757d;
  font-size: 0.9rem;
  line-height: 1.5;
  margin: 0 0 16px 0;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.podcast-meta {
  display: flex;
  gap: 16px;
  margin-bottom: 16px;
}

.podcast-meta span {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 0.85rem;
  color: #7f8c8d;
  background: rgba(102, 126, 234, 0.1);
  padding: 4px 8px;
  border-radius: 6px;
  font-weight: 500;
}

.podcast-meta .anticon {
  font-size: 0.8rem;
}

.knowledge-points {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.knowledge-tag {
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  color: white;
  padding: 2px 8px;
  border-radius: 12px;
  font-size: 0.75rem;
  font-weight: 500;
  white-space: nowrap;
}

.more-tags {
  background: #e9ecef;
  color: #6c757d;
  padding: 2px 8px;
  border-radius: 12px;
  font-size: 0.75rem;
  font-weight: 500;
}

.input-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
}

.input-header h3 {
  margin: 0;
  color: #2c3e50;
  font-size: 1.3rem;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 8px;
}

.input-header h3::before {
  content: '🎙️';
  font-size: 1.2em;
}

.text-count {
  color: #7f8c8d;
  font-size: 0.9rem;
  background: #ecf0f1;
  padding: 4px 12px;
  border-radius: 12px;
  font-weight: 500;
}

.text-input-section :deep(.ant-input) {
  border-radius: 12px;
  border: 2px solid #e1e8ed;
  font-size: 15px;
  line-height: 1.6;
  padding: 12px 16px;
  transition: all 0.3s ease;
  resize: vertical;
}

.text-input-section :deep(.ant-input:focus) {
  border-color: #667eea;
  box-shadow: 0 0 0 3px rgba(102, 126, 234, 0.1);
}

/* 修复带后缀清除按钮的 Input 的样式（避免双边框、对齐异常） */
.text-input-section :deep(.ant-input-affix-wrapper) {
  border-radius: 12px;
  border: 2px solid #e1e8ed;
  transition: all 0.3s ease;
  display: block;
  margin-bottom: 16px;
}

.text-input-section :deep(.ant-input-affix-wrapper:hover),
.text-input-section :deep(.ant-input-affix-wrapper-focused) {
  border-color: #667eea;
  box-shadow: 0 0 0 3px rgba(102, 126, 234, 0.1);
}

/* 去除 affix 包裹下内部 input 的边框，避免双边框 */
.text-input-section :deep(.ant-input-affix-wrapper .ant-input) {
  border: none !important;
  box-shadow: none !important;
  font-size: 15px;
}

/* 清除按钮和后缀区的颜色与对齐优化 */
.text-input-section :deep(.ant-input-affix-wrapper .ant-input-clear-icon) {
  color: rgba(0, 0, 0, 0.25);
}

.input-actions {
  display: flex;
  gap: 16px;
  margin-top: 20px;
  justify-content: center;
}

.input-actions :deep(.ant-btn) {
  height: 48px;
  padding: 0 32px;
  border-radius: 24px;
  font-size: 15px;
  font-weight: 600;
  transition: all 0.3s ease;
  border: none;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.15);
}

.input-actions :deep(.ant-btn-primary) {
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  transform: translateY(0);
}

.input-actions :deep(.ant-btn-primary:hover) {
  transform: translateY(-2px);
  box-shadow: 0 6px 20px rgba(102, 126, 234, 0.4);
}

.input-actions :deep(.ant-btn-default) {
  background: linear-gradient(135deg, #f8f9fa 0%, #e9ecef 100%);
  color: #495057;
}

.input-actions :deep(.ant-btn-default:hover) {
  transform: translateY(-2px);
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.1);
}

.error-section {
  margin-bottom: 24px;
}

.error-section :deep(.ant-alert) {
  border-radius: 12px;
  border: none;
  box-shadow: 0 4px 12px rgba(255, 77, 79, 0.2);
}

/* 加载状态样式 */
.input-actions :deep(.ant-btn-loading) {
  pointer-events: none;
}

.input-actions :deep(.ant-btn-loading .anticon) {
  color: rgba(255, 255, 255, 0.8);
}

@media (max-width: 768px) {
  .podcast-container {
    padding: 20px 16px;
  }
  
  .podcast-header {
    margin-bottom: 32px;
  }
  
  .podcast-header h1 {
    font-size: 2rem;
  }
  
  .podcast-cards-grid {
    grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
    gap: 20px;
  }
  
  .podcast-card {
    padding: 12px;
  }
  
  .podcast-cover {
    border-radius: 10px;
  }
  
  .text-input-section,
  .podcast-result-section {
    padding: 24px 20px;
    border-radius: 16px;
  }
  
  .input-header {
    flex-direction: column;
    gap: 12px;
    align-items: flex-start;
  }
  
  .input-actions {
    flex-direction: column;
    gap: 12px;
  }
  
  .input-actions :deep(.ant-btn) {
    width: 100%;
  }
  
  .result-header {
    flex-direction: column;
    gap: 20px;
    align-items: stretch;
  }
  
  .result-actions {
    justify-content: center;
    flex-wrap: wrap;
  }
  
  .audio-meta {
    flex-direction: column;
    gap: 12px;
  }
  
  .subtitles-header {
    flex-direction: column;
    gap: 16px;
    align-items: flex-start;
  }
  
  .subtitles-content {
    max-height: 300px;
  }
  
  .subtitle-item {
    padding: 12px 16px;
    gap: 12px;
  }
  
  .subtitle-time {
    min-width: 50px;
    font-size: 0.8rem;
  }
  
  .subtitle-text {
    font-size: 14px;
  }
}

@media (max-width: 480px) {
  .podcast-cards-grid {
    grid-template-columns: 1fr;
    gap: 16px;
  }
  
  .podcast-card {
    padding: 12px;
    max-width: 100%;
  }
  
  .podcast-cover {
    aspect-ratio: 1;
    max-width: 280px;
    margin: 0 auto 12px;
  }
  
  .podcast-title {
    font-size: 1.1rem;
    text-align: center;
  }
  
  .podcast-description {
    text-align: center;
    font-size: 0.85rem;
  }
  
  .podcast-meta {
    justify-content: center;
  }
  
  .knowledge-points {
    justify-content: center;
  }
}

/* 动画效果 */
@keyframes fadeInUp {
  from {
    opacity: 0;
    transform: translateY(30px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.text-input-section,
.podcast-result-section {
  animation: fadeInUp 0.6s ease-out;
}

.podcast-result-section {
  animation-delay: 0.2s;
}
</style>