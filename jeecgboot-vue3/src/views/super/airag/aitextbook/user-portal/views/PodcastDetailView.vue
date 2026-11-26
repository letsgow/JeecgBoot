<template>
  <div class="podcast-detail-page">
    <NavigationHeader title="播客详情" :back-text="'返回'" :use-history-back="false" :back-to="backToLocation" />
    
    <div class="podcast-detail-container">
      <div v-if="podcast" class="podcast-player-container">
        <!-- 统一的播客播放器界面 -->
        <div class="unified-player">
          <!-- 播客信息头部 -->
          <div class="player-header">
            <div class="podcast-cover">
              <img :src="podcast.cover" :alt="podcast.title" />
            </div>
            
            <div class="podcast-info">
              <div class="podcast-category">
                <TagOutlined />
                {{ podcast.category }}
              </div>
              
              <h1 class="podcast-title">{{ podcast.title }}</h1>
              
              <p class="podcast-description">{{ podcast.description }}</p>
              
              <div class="podcast-meta">
                <div class="meta-item">
                  <ClockCircleOutlined />
                  <span>{{ podcast.duration }}</span>
                </div>
                <div class="meta-item">
                  <CalendarOutlined />
                  <span>{{ podcast.publishDate }}</span>
                </div>
              </div>
            </div>
          </div>
          
          <!-- 播放控制区域 -->
          <div class="player-controls-section">
            <!-- 进度条 -->
            <div class="progress-section">
              <div class="time-display">{{ formatTime(currentTime) }}</div>
              <div class="progress-container">
                <div class="progress-bar" @click="seekToPosition">
                  <div 
                    class="progress-fill" 
                    :style="{ width: progressPercentage + '%' }"
                  ></div>
                  <div 
                    class="progress-handle" 
                    :style="{ left: progressPercentage + '%' }"
                  ></div>
                </div>
              </div>
              <div class="time-display">{{ formatTime(audioDuration) }}</div>
            </div>
            
            <!-- 播放按钮区域 -->
            <div class="control-buttons">
              <a-button @click="skipBackward" class="skip-btn">
                <StepBackwardOutlined />
                15s
              </a-button>
              
              <a-button 
                type="primary" 
                shape="circle" 
                size="large"
                @click="togglePlay"
                class="play-btn"
                :loading="isLoading"
              >
                <PlayCircleOutlined v-if="!isPlaying" />
                <PauseCircleOutlined v-else />
              </a-button>
              
              <a-button @click="skipForward" class="skip-btn">
                <StepForwardOutlined />
                15s
              </a-button>
            </div>
            
            
          </div>
          
          <section v-if="!isGeneratedPodcast" class="transcript-section">
            <div class="transcript-heading">
              <h3>角色台词</h3>
              <div class="transcript-actions">
                <a-button v-if="authStore.isReviewRole" size="small" @click="editorOpen = true">编辑台词</a-button>
                <a-button v-if="authStore.isReviewRole" size="small" @click="historyOpen = true">编辑历史</a-button>
                <a-button size="small" @click="showSubtitles = !showSubtitles">{{ showSubtitles ? '隐藏原字幕' : '查看原字幕' }}</a-button>
              </div>
            </div>
            <p class="transcript-hint">按角色查看发言，不与播放时间同步。编辑台词只更新文字，现有音频和字幕不会自动变化。</p>
            <a-spin v-if="transcriptLoading" />
            <div v-else-if="transcriptError" class="transcript-error">
              <span>{{ transcriptError }}</span>
              <a-button size="small" @click="loadTranscript">重试</a-button>
            </div>
            <template v-else-if="transcript">
              <div v-if="!transcript.turns.length" class="transcript-hint">这集尚无原始台词，教师可以点击「编辑台词」添加角色发言。</div>
              <div class="dialogue-list">
                <div v-for="(turn, index) in transcript.turns" :key="index" class="dialogue-turn">
                  <span class="dialogue-speaker">{{ turn.speaker }}</span>
                  <p>{{ turn.text }}</p>
                </div>
              </div>
              <details v-if="transcript.notes" class="dialogue-notes">
                <summary>脚本备注 / 教学要点</summary>
                <p>{{ transcript.notes }}</p>
              </details>
            </template>
          </section>

          <!-- 原音频的同步字幕与可编辑角色台词是两份独立内容 -->
          <div v-if="isGeneratedPodcast || showSubtitles" class="subtitles-section">
            <div class="subtitles-container" ref="subtitlesContainer">
              <div 
                v-for="(subtitle, index) in podcast.subtitles" 
                :key="index"
                class="subtitle-item"
                :class="{ 'active': currentSubtitleIndex === index }"
                @click="seekToTime(subtitle.start)"
              >
                <span class="subtitle-time">{{ formatTime(subtitle.start) }}</span>
                <span class="subtitle-text">{{ subtitle.text }}</span>
              </div>
            </div>
          </div>
        </div>
        
        <!-- 隐藏的音频元素 -->
        <audio 
          ref="audioPlayer"
          :src="podcast.audioUrl"
          @loadedmetadata="onAudioLoaded"
          @timeupdate="onTimeUpdate"
          @play="isPlaying = true"
          @pause="isPlaying = false"
          style="display: none;"
        >
          您的浏览器不支持音频播放
        </audio>
        
        <!-- 关联知识点 -->
        <div class="knowledge-section" v-if="podcast.knowledgePoints">
          <div class="knowledge-header">
            <h3>相关知识点</h3>
          </div>
          
          <div class="knowledge-grid">
            <div 
              v-for="(point, index) in podcast.knowledgePoints" 
              :key="index"
              class="knowledge-card"
              @click="exploreKnowledge(point)"
            >
              <div class="knowledge-icon">
                <BulbOutlined />
              </div>
              <div class="knowledge-info">
                <h4>{{ point.title }}</h4>
                <p>点击探索相关内容</p>
              </div>
              <div class="knowledge-arrow">
                <RightOutlined />
              </div>
            </div>
          </div>
        </div>

        <ContentEditModal
          v-if="!isGeneratedPodcast"
          v-model:open="editorOpen"
          :book-id="reviewBookId"
          type="podcast"
          :id="String(podcast.id)"
          :title="podcast.title"
          @saved="onTranscriptChanged"
        />
        <ContentHistoryModal
          v-if="!isGeneratedPodcast"
          v-model:open="historyOpen"
          :book-id="reviewBookId"
          type="podcast"
          :id="String(podcast.id)"
          :title="podcast.title"
          @restored="onTranscriptChanged"
        />

        <!--
          老师点评：仅针对静态打包的播客（AI 生成的 generated_ 不参与审核）。
          弹层里同样保留「匹配不到课时」的提示，且这时不渲染课时级面板。
        -->
        <ReviewFeedbackModal
          v-if="reviewBookId && !isGeneratedPodcast"
          content-type="podcast"
          :book-id="reviewBookId"
          :lesson-content-id="reviewLessonId"
          :lesson-content-title="podcast.title"
          :unit-id="reviewUnit ? reviewUnit.unitId : ''"
          :lesson-id="reviewLessonId"
          :content-version="podcastContentVersion"
          :global-content-id="globalPodcastContentId"
          :global-content-title="globalPodcastTitle"
          :lesson-bound="Boolean(reviewUnit)"
          :marker="getReviewMarker(reviewLessonId)"
          :version-checkable="isPodcastVersionChecked(reviewLessonId)"
          @submitted="refreshReviewMarkers"
        />
      </div>
      
      <div v-else class="loading-container">
        <a-spin size="large" />
        <p>加载播客详情中...</p>
      </div>
    </div>
  </div>
</template>

<script>
import { ref, onMounted, onBeforeUnmount, nextTick, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Button, Spin, Switch, message } from 'ant-design-vue'
import {
  TagOutlined,
  ClockCircleOutlined,
  CalendarOutlined,
  PlayCircleOutlined,
  PauseCircleOutlined,
  DownloadOutlined,
  ShareAltOutlined,
  StepBackwardOutlined,
  StepForwardOutlined,
  BulbOutlined,
  RightOutlined
} from '@ant-design/icons-vue'
import NavigationHeader from '/@/views/super/airag/aitextbook/user-portal/components/NavigationHeader.vue'
import ReviewFeedbackModal from '/@/views/super/airag/aitextbook/user-portal/components/review/ReviewFeedbackModal.vue'
import ContentEditModal from '/@/views/super/airag/aitextbook/user-portal/components/content/ContentEditModal.vue'
import ContentHistoryModal from '/@/views/super/airag/aitextbook/user-portal/components/content/ContentHistoryModal.vue'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import { fetchContentFile } from '/@/views/super/airag/aitextbook/user-portal/adapters/contentApi'
import { normalizePodcastTranscript } from '/@/views/super/airag/aitextbook/user-portal/shared/podcastTranscript.mjs'
import { getPodcastsPath, getCatalogPath, loadJsonConfig, warmContentManifest, getContentRevmap } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
import { resolvePodcastAssetUrl } from '/@/views/super/airag/aitextbook/user-portal/utils/podcastAsset'
import {
  buildGlobalContentId,
  computePodcastLessonVersions,
  findUnitByLessonId,
  GLOBAL_CONTENT_TITLES,
  toText
} from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book'
import { useReviewMarkers, isVersionCheckable } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewMarkers'

export default {
  name: 'PodcastDetailView',
  components: {
    'a-button': Button,
    'a-spin': Spin,
    'a-switch': Switch,
    NavigationHeader,
    ReviewFeedbackModal,
    ContentEditModal,
    ContentHistoryModal,
    TagOutlined,
    ClockCircleOutlined,
    CalendarOutlined,
    PlayCircleOutlined,
    PauseCircleOutlined,
    DownloadOutlined,
    ShareAltOutlined,
    StepBackwardOutlined,
    StepForwardOutlined,
    BulbOutlined,
    RightOutlined
  },
  setup() {
    const route = useRoute()
    const router = useRouter()
    const bookStore = useBookStore()
    const authStore = useAuthStore()
    const podcast = ref(null)
    const samplePodcasts = ref([])
    const editorOpen = ref(false)
    const historyOpen = ref(false)
    const transcript = ref(null)
    const transcriptLoading = ref(false)
    const transcriptError = ref('')
    const showSubtitles = ref(false)
    const transcriptRevs = ref({})
    let transcriptRequest = 0
    const bookId = computed(() => route.params.bookId || bookStore.currentBookId || localStorage.getItem('currentBookId'))
    const backToLocation = computed(() => ({ name: 'Podcast', params: { bookId: bookId?.value ?? bookId } }))

    /* ---- 老师审核 ---- */
    // 播客数据里只有 lessonid，没有 unitId，必须用课程目录反查所属单元
    const reviewCatalog = ref({ unitList: [] })
    const reviewBookId = computed(() => toText(bookId.value))
    const isGeneratedPodcast = computed(() => String(podcast.value?.id || '').startsWith('generated_'))
    const reviewLessonId = computed(() => toText(podcast.value?.lessonid))
    const reviewUnit = computed(() => findUnitByLessonId(reviewCatalog.value, reviewLessonId.value))
    const globalPodcastContentId = computed(() => buildGlobalContentId(reviewBookId.value, 'podcast'))
    const globalPodcastTitle = GLOBAL_CONTENT_TITLES.podcast
    // 使用原始元数据和台词版本，与列表页同口径；不把解析后的 OSS URL 当音频指纹。
    const podcastVersions = computed(() => computePodcastLessonVersions(samplePodcasts.value, transcriptRevs.value))
    const podcastContentVersion = computed(() => isGeneratedPodcast.value ? '' : (podcastVersions.value.get(reviewLessonId.value) || ''))
    const {
      getMarker: getReviewMarker,
      records: reviewRecords,
      versions: reviewVersions,
      load: loadReviewMarkers
    } = useReviewMarkers({
      bookId: reviewBookId,
      contentType: 'podcast',
      contentVersions: podcastVersions
    })

    /**
     * 该播客课时的结论是否真的经过版本核对（书级 / 老记录 / 算不出版本 → false），
     * 弹层里的角标 tooltip 据此补「无内容版本 · 无法判断内容是否更新」。
     */
    const isPodcastVersionChecked = (lessonId) => {
      const id = toText(lessonId)
      if (!id) return false
      return isVersionCheckable(reviewRecords.value.get(id) || null, reviewVersions.value.get(id))
    }

    /**
     * 弹层里刚提交过审核：立刻刷新状态圆点。
     * 不刷的话老师审完当场看不到任何变化（要整页刷新才变色），容易以为没存上。
     */
    const refreshReviewMarkers = () => {
      loadReviewMarkers({ force: true }).catch(() => null)
    }

    const loadReviewCatalog = async () => {
      try {
        const catalogPath = getCatalogPath()
        if (catalogPath) {
          reviewCatalog.value = await loadJsonConfig(catalogPath)
        }
      } catch (error) {
        console.warn('加载课程目录失败（审核定位依赖该目录）:', error)
      }
    }


    // audioUrl 会被 resolveAssetUrl 换成构建后的 /assets/ep03-<hash>.mp3（dev 下又是原始路径），
    // 这里单独留一份 podcasts.json 里的原始路径，供内容版本号去查音频指纹清单。
    const podcastAudioSource = ref('')
    const isLoading = ref(false)
    const isPlaying = ref(false)
    const currentTime = ref(0)
    const audioDuration = ref(0)
    const autoScrollSubtitles = ref(true)
    const currentSubtitleIndex = ref(-1)
    const audioPlayer = ref(null)
    const subtitlesContainer = ref(null)
    
    /*
     * 资源解析
     *
     * 播客音频 / 封面 / 字幕已整体迁到 OSS，bookData 内部层级没变。
     * 这里不再用 import.meta.glob('//textbook-covers/**') 打包它们，
     * 改为「相对路径 → OSS 绝对 URL」的即时翻译。
     *
     * 关键：podcastAudioSource 保留 podcasts.json 里的**原始相对路径**，
     * 内容版本号要靠它去查 podcastAudioManifest.json 的音频指纹，
     * 不能换成 OSS URL（换了所有已审核播客都会变成「内容已更新」）。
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
    
    const loadTranscript = async () => {
      const request = ++transcriptRequest
      const id = String(podcast.value?.id || '')
      transcript.value = null
      transcriptError.value = ''
      if (!id || isGeneratedPodcast.value) return
      transcriptLoading.value = true
      try {
        const data = await fetchContentFile(reviewBookId.value, 'podcast', id)
        if (request !== transcriptRequest) return
        transcript.value = normalizePodcastTranscript(JSON.parse(data.content), { allowEmpty: true })
        transcriptRevs.value = {
          ...transcriptRevs.value,
          [id]: { rev: data.rev || 0, modified: data.source === 'database' &&
            (Number(data.rev) > 1 || data.editedBy?.tag !== 'podcast-migration') }
        }
      } catch (error) {
        if (request === transcriptRequest) transcriptError.value = `读取台词失败：${error.message}`
      } finally {
        if (request === transcriptRequest) transcriptLoading.value = false
      }
    }
    const onTranscriptChanged = async () => {
      await loadTranscript()
      await warmContentManifest(reviewBookId.value)
      transcriptRevs.value = getContentRevmap(reviewBookId.value, 'podcast')
      refreshReviewMarkers()
    }

    // 统一数据源：使用 podcasts.json（根据当前bookid动态加载）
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
    
    // 计算进度百分比
    const progressPercentage = computed(() => {
      if (audioDuration.value === 0) return 0
      return (currentTime.value / audioDuration.value) * 100
    })
    
    // 加载播客详情
    const loadPodcastDetail = async () => {
      const podcastId = route.params.id
      
      // 模拟API调用延迟
      await new Promise(resolve => setTimeout(resolve, 300))
      
      // 确保示例数据已加载
      if (!samplePodcasts.value || samplePodcasts.value.length === 0) {
        try {
          await loadSamplePodcasts()
        } catch (e) {
          console.warn('加载示例播客数据失败:', e)
        }
      }
      
      // 处理本地生成的播客
      if (typeof podcastId === 'string' && podcastId.startsWith('generated_')) {
        const savedPodcasts = JSON.parse(localStorage.getItem('generatedPodcasts') || '[]')
        const generatedPodcast = savedPodcasts.find(p => String(p.id) === String(podcastId))
        if (generatedPodcast) {
          podcast.value = generatedPodcast
          isLoading.value = false
          return
        }
      }
      
      // 从预设数据中查找
      const found = samplePodcasts.value.find(p => String(p.id) === String(podcastId))
      if (found) {
        podcast.value = { ...found }
        podcast.value.cover = resolveAssetUrl(found.cover)
        podcast.value.audioUrl = resolveAssetUrl(found.audioUrl)
        podcastAudioSource.value = found.audioUrl || ''
        if ((!podcast.value.subtitles || !podcast.value.subtitles.length) && found.srtfile) {
          try {
            const srtUrl = resolveAssetUrl(found.srtfile)
            const resp = await fetch(srtUrl)
            const srtText = await resp.text()
            podcast.value.subtitles = parseSRTSubtitles(srtText)
          } catch (e) {
            console.warn('加载本地 SRT 失败:', e)
          }
        }
      } else {
        // 如果找不到对应的播客，弹出警告框
        message.error('找不到对应的播客')
      }
      
      isLoading.value = false
      await loadTranscript()
    }

    // 切换播放状态
    const togglePlay = () => {
      if (!audioPlayer.value) return
      
      if (isPlaying.value) {
        audioPlayer.value.pause()
      } else {
        audioPlayer.value.play()
      }
    }
    
    // 音频加载完成
    const onAudioLoaded = () => {
      if (audioPlayer.value) {
        audioDuration.value = audioPlayer.value.duration
      }
    }
    
    // 音频时间更新
    const onTimeUpdate = () => {
      if (audioPlayer.value) {
        currentTime.value = audioPlayer.value.currentTime
        updateCurrentSubtitle()
      }
    }
    
    // 更新当前字幕
    const updateCurrentSubtitle = () => {
      if (!podcast.value?.subtitles) return
      
      const current = currentTime.value
      let newIndex = -1
      
      for (let i = 0; i < podcast.value.subtitles.length; i++) {
        const subtitle = podcast.value.subtitles[i]
        if (current >= subtitle.start && current <= subtitle.end) {
          newIndex = i
          break
        }
      }
      
      if (newIndex !== currentSubtitleIndex.value) {
        currentSubtitleIndex.value = newIndex
        
        // 自动滚动字幕
        if (autoScrollSubtitles.value && newIndex >= 0) {
          scrollToSubtitle(newIndex)
        }
      }
    }
    
    // 滚动到指定字幕
    const scrollToSubtitle = (index) => {
      nextTick(() => {
        const container = subtitlesContainer.value
        const items = container?.querySelectorAll('.subtitle-item')
        
        if (items && items[index]) {
          items[index].scrollIntoView({
            behavior: 'smooth',
            block: 'center'
          })
        }
      })
    }
    
    // 跳转到指定时间
    const seekToTime = (time) => {
      if (audioPlayer.value) {
        audioPlayer.value.currentTime = time
      }
    }
    
    // 根据点击位置跳转
    const seekToPosition = (event) => {
      if (!audioPlayer.value || audioDuration.value === 0) return
      
      const rect = event.currentTarget.getBoundingClientRect()
      const clickX = event.clientX - rect.left
      const percentage = clickX / rect.width
      const newTime = percentage * audioDuration.value
      
      audioPlayer.value.currentTime = newTime
    }
    
    // 快进/快退
    const skipForward = () => {
      if (audioPlayer.value) {
        audioPlayer.value.currentTime = Math.min(
          audioPlayer.value.currentTime + 15,
          audioDuration.value
        )
      }
    }
    
    const skipBackward = () => {
      if (audioPlayer.value) {
        audioPlayer.value.currentTime = Math.max(
          audioPlayer.value.currentTime - 15,
          0
        )
      }
    }
    
    // 解析SRT格式字幕（兼容逗号或点作为毫秒分隔，首行可能为序号）
    const parseSRTSubtitles = (srtText) => {
      const subtitles = []
      const blocks = srtText.replace(/\r\n/g, '\n').trim().split('\n\n')
      for (const block of blocks) {
        const lines = block.trim().split('\n')
        if (lines.length >= 2) {
          let timeLineIndex = 0
          if (!/-->/.test(lines[0]) && lines.length >= 3) {
            timeLineIndex = 1
          }
          const timeRange = lines[timeLineIndex]
          const text = lines.slice(timeLineIndex + 1).join('\n')
          const timeMatch = timeRange.match(/(\d{2}):(\d{2}):(\d{2})[,.](\d{3})\s+-->\s+(\d{2}):(\d{2}):(\d{2})[,.](\d{3})/)
          if (timeMatch) {
            const startTime = parseTimeToSeconds(
              parseInt(timeMatch[1]),
              parseInt(timeMatch[2]),
              parseInt(timeMatch[3]),
              parseInt(timeMatch[4])
            )
            const endTime = parseTimeToSeconds(
              parseInt(timeMatch[5]),
              parseInt(timeMatch[6]),
              parseInt(timeMatch[7]),
              parseInt(timeMatch[8])
            )
            subtitles.push({ start: startTime, end: endTime, text: text.trim() })
          }
        }
      }
      return subtitles
    }

    // 将时间转换为秒
    const parseTimeToSeconds = (hours, minutes, seconds, milliseconds) => {
      return hours * 3600 + minutes * 60 + seconds + milliseconds / 1000
    }

    // 格式化时间
    const formatTime = (seconds) => {
      if (!seconds) return '00:00'
      const mins = Math.floor(seconds / 60)
      const secs = Math.floor(seconds % 60)
      return `${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}`
    }
    
    // 下载音频
    const downloadAudio = () => {
      message.info('音频下载功能')
    }
    
    // 分享播客
    const sharepodcast = () => {
      const url = window.location.href
      if (navigator.share) {
        navigator.share({
          title: podcast.value.title,
          text: podcast.value.description,
          url: url
        })
      } else {
        // 复制链接到剪贴板
        navigator.clipboard.writeText(url).then(() => {
          message.success('播客链接已复制到剪贴板')
        })
      }
    }
    
    // 探索知识点
    const exploreKnowledge = (knowledgePoint) => {
      message.info(`正在跳转到知识点：${knowledgePoint}`)
    }
    
    const loadPage = async () => {
      audioPlayer.value?.pause()
      editorOpen.value = false
      historyOpen.value = false
      showSubtitles.value = false
      transcript.value = null
      await Promise.all([loadSamplePodcasts(), loadReviewCatalog(), warmContentManifest(reviewBookId.value)])
      transcriptRevs.value = getContentRevmap(reviewBookId.value, 'podcast')
      await loadPodcastDetail()
    }
    onMounted(loadPage)
    watch(() => [route.params.bookId, route.params.id], loadPage)
    onBeforeUnmount(() => { ++transcriptRequest; audioPlayer.value?.pause() })
    
    return {
      authStore, editorOpen, historyOpen, transcript, transcriptLoading, transcriptError,
      showSubtitles, loadTranscript, onTranscriptChanged,
      podcast,
      isLoading,
      isPlaying,
      currentTime,
      audioDuration,
      autoScrollSubtitles,
      currentSubtitleIndex,
      audioPlayer,
      subtitlesContainer,
      progressPercentage,
      togglePlay,
      onAudioLoaded,
      onTimeUpdate,
      seekToTime,
      seekToPosition,
      skipForward,
      skipBackward,
      formatTime,
      downloadAudio,
      exploreKnowledge,
      sharepodcast,
      bookId,
      backToLocation,
      // 审核
      reviewBookId,
      isGeneratedPodcast,
      reviewLessonId,
      reviewUnit,
      globalPodcastContentId,
      globalPodcastTitle,
      podcastContentVersion,
      getReviewMarker,
      isPodcastVersionChecked,
      refreshReviewMarkers
    }
  }
}
</script>

<style scoped>
.podcast-detail-page {
  min-height: 100vh;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  position: relative;
}

.podcast-detail-page::before {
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

.podcast-detail-container {
  max-width: 900px;
  margin: 0 auto;
  padding: 32px 24px;
  position: relative;
  z-index: 2;
}

.loading-container {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 400px;
  color: white;
}

.loading-container p {
  margin-top: 16px;
  font-size: 1.1rem;
}

/* 统一播放器容器 */
.podcast-player-container {
  display: flex;
  flex-direction: column;
  gap: 32px;
}

/* 统一播放器 */
.unified-player {
  background: rgba(255, 255, 255, 0.98);
  backdrop-filter: blur(20px);
  border-radius: 24px;
  overflow: hidden;
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.2);
  border: 1px solid rgba(255, 255, 255, 0.3);
}

/* 播放器头部信息 */
.player-header {
  display: flex;
  padding: 32px;
  background: linear-gradient(135deg, #f8f9ff 0%, #fff8f8 100%);
  gap: 24px;
  align-items: flex-start;
}

.podcast-cover {
  flex-shrink: 0;
  width: 120px;
  height: 120px;
  border-radius: 16px;
  overflow: hidden;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.15);
}

.podcast-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.podcast-info {
  flex: 1;
  min-width: 0;
}

.podcast-category {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  color: white;
  padding: 4px 12px;
  border-radius: 12px;
  font-size: 0.8rem;
  font-weight: 600;
  margin-bottom: 12px;
}

.podcast-title {
  font-size: 1.6rem;
  font-weight: 700;
  color: #2c3e50;
  margin: 0 0 12px 0;
  line-height: 1.3;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.podcast-description {
  color: #5a6c7d;
  font-size: 0.95rem;
  line-height: 1.5;
  margin-bottom: 16px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.podcast-meta {
  display: flex;
  gap: 20px;
  flex-wrap: wrap;
}

.meta-item {
  display: flex;
  align-items: center;
  gap: 6px;
  color: #6c757d;
  font-size: 0.9rem;
  font-weight: 500;
}

.meta-item .anticon {
  color: #667eea;
  font-size: 1rem;
}

/* 播放控制区域 */
.player-controls-section {
  padding: 24px 32px;
  background: white;
}

.progress-section {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 24px;
}

.time-display {
  font-family: 'Monaco', 'Menlo', monospace;
  font-size: 0.85rem;
  color: #6c757d;
  font-weight: 600;
  min-width: 45px;
  text-align: center;
}

.progress-container {
  flex: 1;
  position: relative;
}

.progress-bar {
  height: 6px;
  background: #e9ecef;
  border-radius: 3px;
  position: relative;
  cursor: pointer;
  transition: all 0.3s ease;
}

.progress-bar:hover {
  height: 8px;
}

.progress-fill {
  height: 100%;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  border-radius: 3px;
  transition: width 0.1s ease;
  position: relative;
}

.progress-handle {
  position: absolute;
  top: 50%;
  width: 16px;
  height: 16px;
  background: white;
  border: 3px solid #667eea;
  border-radius: 50%;
  transform: translate(-50%, -50%);
  cursor: pointer;
  transition: all 0.3s ease;
  opacity: 0;
  box-shadow: 0 2px 8px rgba(102, 126, 234, 0.3);
}

.progress-bar:hover .progress-handle {
  opacity: 1;
}

.control-buttons {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 20px;
  margin-bottom: 20px;
}

.skip-btn {
  border: none;
  background: rgba(102, 126, 234, 0.1);
  color: #667eea;
  border-radius: 12px;
  padding: 8px 16px;
  font-size: 0.85rem;
  font-weight: 600;
  transition: all 0.3s ease;
}

.skip-btn:hover {
  background: rgba(102, 126, 234, 0.2);
  transform: translateY(-2px);
}

.play-btn {
  width: 64px !important;
  height: 64px !important;
  border: none !important;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%) !important;
  box-shadow: 0 8px 24px rgba(102, 126, 234, 0.4) !important;
  transition: all 0.3s ease !important;
}

.play-btn:hover {
  transform: translateY(-2px) !important;
  box-shadow: 0 12px 32px rgba(102, 126, 234, 0.5) !important;
}

.play-btn .anticon {
  font-size: 24px;
}

/* 删除 action-buttons 相关样式 */

/* 可编辑台词与原录音分离：角色正文不依赖播放进度。 */
.transcript-section { padding: 24px 32px; border-top: 1px solid #e2e8f0; background: #f8faff; }
.transcript-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.transcript-heading h3 { margin: 0; font-size: 18px; color: #334155; }
.transcript-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.transcript-hint { color: #64748b; line-height: 1.7; font-size: 13px; margin: 10px 0 16px; }
.dialogue-list { max-height: 500px; overflow-y: auto; }
.dialogue-turn { display: flex; align-items: flex-start; gap: 12px; padding: 14px; background: white; border-radius: 10px; margin-bottom: 10px; }
.dialogue-speaker { flex: 0 0 88px; color: #6366f1; font-weight: 600; overflow-wrap: anywhere; }
.dialogue-turn p, .dialogue-notes p { margin: 0; color: #334155; line-height: 1.8; white-space: pre-wrap; overflow-wrap: anywhere; }
.dialogue-turn p { flex: 1; min-width: 0; }
.dialogue-notes { color: #64748b; font-size: 13px; margin-top: 12px; }
.dialogue-notes summary { cursor: pointer; margin-bottom: 10px; }
.transcript-error { color: #c2410c; display: flex; gap: 12px; flex-wrap: wrap; }
@media (max-width: 600px) {
  .transcript-section { padding: 20px 16px; }
  .dialogue-turn { flex-direction: column; gap: 6px; }
  .dialogue-speaker { flex-basis: auto; }
}

/* 字幕区域 */
.subtitles-section {
  background: linear-gradient(135deg, #f8f9ff 0%, #fff8f8 100%);
  padding: 24px 32px;
  border-top: 1px solid rgba(102, 126, 234, 0.1);
}

.subtitles-container {
  max-height: 300px;
  overflow-y: auto;
  background: white;
  border-radius: 16px;
  padding: 16px;
  box-shadow: inset 0 2px 8px rgba(0, 0, 0, 0.05);
}

.subtitles-container::-webkit-scrollbar {
  width: 6px;
}

.subtitles-container::-webkit-scrollbar-track {
  background: #f1f3f4;
  border-radius: 3px;
}

.subtitles-container::-webkit-scrollbar-thumb {
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  border-radius: 3px;
}

.subtitle-item {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 12px 16px;
  border-radius: 12px;
  cursor: pointer;
  transition: all 0.3s ease;
  position: relative;
  margin-bottom: 4px;
}

.subtitle-item:hover {
  background: rgba(102, 126, 234, 0.05);
  transform: translateX(4px);
}

.subtitle-item.active {
  background: linear-gradient(135deg, 
    rgba(102, 126, 234, 0.15) 0%, 
    rgba(118, 75, 162, 0.15) 100%);
  transform: translateX(8px);
  box-shadow: 0 2px 8px rgba(102, 126, 234, 0.2);
}

.subtitle-item.active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 4px;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  border-radius: 0 2px 2px 0;
}

.subtitle-time {
  flex-shrink: 0;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  color: white;
  font-weight: 600;
  font-size: 0.75rem;
  padding: 4px 8px;
  border-radius: 8px;
  text-align: center;
  min-width: 50px;
  font-family: 'Monaco', 'Menlo', monospace;
}

.subtitle-text {
  flex: 1;
  color: #2c3e50;
  line-height: 1.6;
  font-size: 0.95rem;
}

/* 知识点部分 */
.knowledge-section {
  background: rgba(255, 255, 255, 0.95);
  backdrop-filter: blur(20px);
  border-radius: 20px;
  padding: 32px;
  box-shadow: 0 8px 32px rgba(0, 0, 0, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.2);
}

.knowledge-header {
  text-align: center;
  margin-bottom: 24px;
}

.knowledge-header h3 {
  margin: 0;
  color: #2c3e50;
  font-size: 1.3rem;
  font-weight: 600;
}

.knowledge-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(250px, 1fr));
  gap: 16px;
}

.knowledge-card {
  background: linear-gradient(135deg, #ffffff 0%, #f8f9fa 100%);
  border: 1px solid rgba(102, 126, 234, 0.1);
  border-radius: 12px;
  padding: 16px;
  cursor: pointer;
  transition: all 0.3s ease;
  display: flex;
  align-items: center;
  gap: 12px;
}

.knowledge-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 6px 20px rgba(102, 126, 234, 0.15);
  border-color: rgba(102, 126, 234, 0.3);
}

.knowledge-icon {
  width: 36px;
  height: 36px;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
  border-radius: 8px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: white;
  font-size: 1rem;
  flex-shrink: 0;
}

.knowledge-info {
  flex: 1;
  min-width: 0;
}

.knowledge-info h4 {
  margin: 0 0 4px 0;
  color: #2c3e50;
  font-size: 0.9rem;
  font-weight: 600;
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.knowledge-info p {
  margin: 0;
  color: #6c757d;
  font-size: 0.75rem;
}

.knowledge-arrow {
  color: #667eea;
  transition: all 0.3s ease;
  flex-shrink: 0;
}

.knowledge-card:hover .knowledge-arrow {
  transform: translateX(4px);
}

/* 响应式设计 */
@media (max-width: 768px) {
  .podcast-detail-container {
    padding: 20px 16px;
  }
  
  .player-header {
    flex-direction: column;
    align-items: center;
    text-align: center;
    padding: 24px;
  }
  
  .podcast-cover {
    width: 100px;
    height: 100px;
  }
  
  .podcast-title {
    font-size: 1.4rem;
  }
  
  .progress-section {
    flex-wrap: wrap;
    gap: 8px;
  }
  
  .time-display {
    min-width: auto;
  }
  
  .control-buttons {
    gap: 16px;
  }
  
  .action-buttons {
    flex-direction: column;
    gap: 12px;
  }
  
  .player-controls-section,
  .subtitles-section {
    padding: 20px 24px;
  }
  
  .knowledge-grid {
    grid-template-columns: 1fr;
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

.unified-player,
.knowledge-section {
  animation: fadeInUp 0.6s ease-out;
}

.knowledge-section {
  animation-delay: 0.2s;
}
</style>