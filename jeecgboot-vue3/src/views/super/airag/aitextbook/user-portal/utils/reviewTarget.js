/**
 * 审核目标（教学内容定位）相关的纯函数工具
 *
 * 背景：本项目的知识卡片、播客、思政三类内容，全部以 lessonId 作为内容主键：
 *   - 知识卡片：//textbook-covers/{bookId}/cardData/{lessonId}.json
 *   - 播客：    podcasts.json[].lessonid
 *   - 课程思政：recommendIdeoContent/{lessonId}.md
 * 因此审核记录的 contentId 统一使用 lessonId，避免三套 ID 体系互相打架。
 */

// 播客音频指纹清单：构建期由 scripts/gen-podcast-audio-manifest.mjs 生成，
// 键 = podcasts.json 里 audioUrl 的原始相对路径（如 /textbook-covers/{bookId}/podcast/{lessonId}/ep03.mp3），
// 值 = 该音频文件内容的 sha1 前 12 位。
import podcastAudioManifest from '../config/podcastAudioManifest.json'

/** contentType 枚举 */
export const CONTENT_TYPES = ['card', 'podcast', 'ideology', 'kp']

/** reviewLevel 枚举（pending_review 已废弃：无记录即代表待审核） */
export const REVIEW_LEVELS = ['lesson', 'global']

/** 审核状态枚举 */
export const REVIEW_STATUS = {
  APPROVED: 'approved',
  REVISION_REQUIRED: 'revision_required'
}

/** 内容类型中文名 */
export const CONTENT_TYPE_LABELS = {
  card: '知识卡片',
  podcast: '播客',
  ideology: '课程思政',
  kp: '知识点'
}

/** 全局点评标题（同一本书同一类资源固定文案） */
export const GLOBAL_CONTENT_TITLES = {
  card: '本书知识卡片总体点评',
  podcast: '本书播客总体点评',
  ideology: '本书课程思政总体点评',
  kp: '本书知识点总体点评'
}

/**
 * 全局点评的 contentId。
 * 不用统一的 'book-global'，否则同一本书三类资源的记录必须永远带上
 * contentType 才不会串；这里直接把三个维度编进 ID，查询天然唯一。
 */
export function buildGlobalContentId(bookId, contentType) {
  if (!bookId || !contentType) return ''
  return `${bookId}:${contentType}:global`
}

/**
 * 在 catalog 中按 lessonId 反查所属单元。
 * 播客数据里只有 category 中文名，没有 unitId，必须走这里反查。
 * @param {{unitList?: Array}} catalog
 * @param {string|number} lessonId
 * @returns {{unitId: string, unitName: string, lesson: object} | null}
 */
export function findUnitByLessonId(catalog, lessonId) {
  const units = Array.isArray(catalog?.unitList) ? catalog.unitList : []
  const target = toText(lessonId)
  if (!target) return null

  for (const unit of units) {
    const lessons = Array.isArray(unit?.lessonList) ? unit.lessonList : []
    const lesson = lessons.find((item) => toText(item?.id) === target)
    if (lesson) {
      return {
        unitId: toText(unit.id),
        unitName: unit.name || '',
        lesson
      }
    }
  }
  return null
}

/** 统一把各种 ID 转成字符串，避免 number/string 混比较导致记录串档 */
export function toText(value) {
  if (value === null || value === undefined) return ''
  return String(value).trim()
}

/**
 * 稳定序列化：对对象键排序后再 JSON.stringify。
 * 保证同一份内容无论从哪个入口传入，算出的版本号一致。
 */
function stableStringify(value) {
  if (value === null || typeof value !== 'object') return JSON.stringify(value ?? null)
  if (Array.isArray(value)) return `[${value.map(stableStringify).join(',')}]`
  const keys = Object.keys(value).sort()
  return `{${keys.map((key) => `${JSON.stringify(key)}:${stableStringify(value[key])}`).join(',')}}`
}

/**
 * FNV-1a 32 位哈希，输出 8 位十六进制。
 * 用途仅为「内容是否变化」的快速比对，不承担安全职责。
 */
export function hashContent(input) {
  const text = typeof input === 'string' ? input : stableStringify(input)
  let hash = 0x811c9dc5
  for (let i = 0; i < text.length; i += 1) {
    hash ^= text.charCodeAt(i)
    hash = Math.imul(hash, 0x01000193) >>> 0
  }
  return hash.toString(16).padStart(8, '0')
}

/** 把各种写法的资源路径收敛成清单里的键 */
function normalizeAudioKey(audioPath) {
  const raw = toText(audioPath)
  if (!raw) return ''
  let key = raw.split('?')[0].split('#')[0]
  if (key.startsWith('/@/views/super/airag/aitextbook/user-portal/')) key = `src/${key.slice(2)}`
  return key.replace(/^\/+/, '')
}

/**
 * 取音频内容指纹。
 *
 * 为什么不能直接用页面里解析好的 audioUrl：
 *   Vite 生产构建会把资源改名为 /assets/ep03-<contenthash>.mp3，开发环境却是原始路径。
 *   同一个音频在两种环境算出两个不同字符串 → 版本号不一致 → 老师刚点完「已通过」，
 *   换个环境打开就变成「内容已更新」。所以统一走这份与构建方式无关的清单。
 *
 * 返回：
 *   `sha1-12:<hash>`  清单命中（正常情况）
 *   `url:<hash8>`     远程音频（http/https），用 URL 兜底（换文件能察觉，同名覆盖察觉不到）
 *   `''`              拿不到指纹（清单漏项 / 老数据），退化为只比对元数据
 */
export function getPodcastAudioFingerprint(audioPath) {
  const raw = toText(audioPath)
  if (!raw) return ''
  const hit = podcastAudioManifest?.files?.[normalizeAudioKey(raw)]
  if (hit) return `sha1-12:${hit}`
  if (/^https?:\/\//i.test(raw)) return `url:${hashContent(raw)}`
  return ''
}

/**
 * 计算内容版本号。
 *
 * 为什么需要：内容重新打包上传后，旧的「已通过」记录仍然留在审核库里，
 * 但正文已经变了。没有版本号的话，页面会撒谎说"已通过"。
 *
 * 播客要比对三样东西：元数据 + 知识点标题 + **音频文件本身的内容指纹**。
 * 音频必须算进去 —— 只哈希元数据的话，管理员换掉录音、标题描述不动，
 * 版本号纹丝不动，老师会以为还是自己审过的那一版。
 */
export function computeContentVersion(contentType, payload, options = {}) {
  if (!payload) return ''
  if (contentType === 'podcast') {
    const audioSource = options.audioPath
      || payload.audioFingerprintPath
      || payload.audioUrl
      || payload.audio
    const stable = {
      lessonId: toText(payload.lessonid || payload.lessonId),
      title: payload.title || '',
      description: payload.description || '',
      duration: payload.duration || '',
      knowledgePoints: Array.isArray(payload.knowledgePoints)
        ? payload.knowledgePoints.map((point) => point?.title || '')
        : [],
      audio: options.audioFingerprint || getPodcastAudioFingerprint(audioSource)
    }
    if (options.transcriptRevision) stable.transcript = String(options.transcriptRevision)
    return hashContent(stable)
  }
  // 知识卡片传原始 JSON，思政传原始 Markdown
  return hashContent(payload)
}

/** 台词按播客 ID 存，审核按课时存；列表与详情均使用此函数，避免版本口径不一致。 */
export function computePodcastLessonVersions(podcasts, transcriptRevmap = {}) {
  const grouped = new Map()
  for (const podcast of podcasts || []) {
    const lessonId = toText(podcast?.lessonid)
    if (!lessonId) continue
    const info = transcriptRevmap[String(podcast.id)]
    const transcriptRevision = info?.modified ? `rev:${info.rev}` : ''
    const version = computeContentVersion('podcast', podcast, { transcriptRevision })
    const list = grouped.get(lessonId) || []
    list.push({ id: String(podcast.id), version })
    grouped.set(lessonId, list)
  }
  return new Map([...grouped].map(([id, list]) => [id,
    list.length === 1 ? list[0].version : hashContent(list.sort((a, b) => a.id.localeCompare(b.id)))
  ]))
}
