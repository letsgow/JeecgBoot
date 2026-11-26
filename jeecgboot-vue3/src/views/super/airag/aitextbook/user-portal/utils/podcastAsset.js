/**
 * 播客（podcast）媒体资源 → OSS 地址解析
 *
 * 背景：
 *   播客的音频 / 封面 / 字幕合计约 780MB，原来是 /textbook-covers/{bookId}/podcast/**
 *   下的真实文件，靠 Vite 的 import.meta.glob(..., { query: '?url' }) 在**构建期**
 *   打进产物。这样做的代价：
 *     1. 仓库和 .git 被音频撑爆（近 1GB）
 *     2. 每次构建都要重新哈希这 780MB，构建时间和产物体积都很难看
 *     3. 换一个录音就必须重新打包发版
 *
 * 现在这些文件已经原样迁到 OSS（bookData 内部层级一个都没改），所以：
 *   /textbook-covers/{bookId}/podcast/{lessonId}/ep07.mp3
 *   → {OSS_BASE}/bookData/{bookId}/podcast/{lessonId}/ep07.mp3
 *
 * 重要约束：**podcasts.json 里的 audioUrl / cover / srtfile 保持相对路径不写死 OSS**。
 *   原因见 src/utils/reviewTarget.js —— 播客的 contentVersion 会拿 audioUrl 的原始
 *   相对路径去 podcastAudioManifest.json 里查音频指纹。一旦把它改成 OSS 绝对 URL，
 *   所有已审核过的播客都会瞬间变成「内容已更新」，老师的历史审核结论全部失效。
 *   所以：存的时候存相对路径，只在**渲染到页面的那一刻**才翻译成 OSS 地址。
 *
 * 只有播客走 OSS；其它模块（cardData / graph / KP / attachments / realDialogue）
 * 仍然读仓库内的 src/config/bookData，本文件不碰它们。
 */

/**
 * 默认 OSS 桶（公开读）。
 * 换桶 / 上 CDN 时用环境变量覆盖，不用改代码：
 *   VITE_PODCAST_OSS_BASE=https://cdn.example.com
 */
const DEFAULT_OSS_BASE = 'https://fm-ai-book-aisource-review.oss-cn-shenzhen.aliyuncs.com'

export const PODCAST_OSS_BASE = String(
  (import.meta.env && import.meta.env.VITE_PODCAST_OSS_BASE) || DEFAULT_OSS_BASE
)
  .trim()
  .replace(/\/+$/, '')

/**
 * 只认 podcast 目录：带不带 /src 前缀、带不带前导斜杠都行。
 * 注意 (.*) 是贪婪的，允许 lessonId 目录里再嵌套（如 8753330031725715456/podcast/.work/...）。
 */
const PODCAST_PATH_RE = /^(?:src\/)?config\/bookData\/([^/]+)\/podcast\/(.+)$/

/**
 * 转义 OSS key 的每一段。
 * 必须逐段 encodeURIComponent 而不是整串 encodeURI：
 *   - 保留 '/' 作为层级分隔
 *   - 中文文件名（podcast/1/和学姐聊聊民航员工基本能力认知.mp3）必须转义
 *   - '@' '+' '#' '?' 这类字符也一并转义，避免被当成 URL 语义
 */
function encodeKeyPath(pathname) {
  return pathname
    .split('/')
    .map((segment) => encodeURIComponent(segment))
    .join('/')
}

/**
 * 播客资源相对路径 → OSS 绝对 URL。
 * 不是播客路径（或没配 OSS）时返回空串，交给调用方回落原有逻辑。
 *
 * @param {string} resourcePath - 形如 `/textbook-covers/{bookId}/podcast/...`
 * @returns {string} OSS 绝对 URL，或 ''
 */
export function toPodcastOssUrl(resourcePath) {
  if (!PODCAST_OSS_BASE) return ''
  if (typeof resourcePath !== 'string') return ''
  const raw = resourcePath.trim()
  if (!raw) return ''

  const withoutLeadingSlashes = raw.replace(/^\/+/, '')
  const match = withoutLeadingSlashes.match(PODCAST_PATH_RE)
  if (!match) return ''

  const [, bookId, rest] = match
  return `${PODCAST_OSS_BASE}/bookData/${encodeURIComponent(bookId)}/podcast/${encodeKeyPath(rest)}`
}

/**
 * 页面用的通用资源解析：
 *   - 已经是 http(s) / // / blob: / data: → 原样返回（远程地址、录音预览都不要动）
 *   - 播客相对路径 → OSS
 *   - 其它 → 空串，由调用方回落原有本地逻辑
 *
 * @param {string} path
 * @returns {string}
 */
export function resolvePodcastAssetUrl(path) {
  if (typeof path !== 'string') return ''
  const raw = path.trim()
  if (!raw) return ''
  if (/^(?:https?:)?\/\//i.test(raw) || /^(?:blob|data):/i.test(raw)) return raw
  return toPodcastOssUrl(raw)
}
