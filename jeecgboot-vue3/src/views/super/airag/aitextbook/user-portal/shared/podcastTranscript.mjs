/** 播客台词的共享格式：按发言顺序存角色和正文，刻意不包含音频时间戳。 */
export const PODCAST_TRANSCRIPT_VERSION = 1

export function emptyPodcastTranscript() {
  return { version: PODCAST_TRANSCRIPT_VERSION, turns: [], notes: '' }
}

/** 服务端、迁移和表单共用校验；allowEmpty 仅用于尚无原始台词的初始数据。 */
export function normalizePodcastTranscript(value, { allowEmpty = false } = {}) {
  if (!value || typeof value !== 'object' || Array.isArray(value) || value.version !== 1) {
    throw new Error('台词格式必须是 version=1 的角色对话文档')
  }
  if (!Array.isArray(value.turns) || value.turns.length > 5000) {
    throw new Error('台词必须包含 turns 数组，最多 5000 段发言')
  }
  if (!allowEmpty && !value.turns.length) throw new Error('请至少添加一段角色发言')
  const turns = value.turns.map((turn, index) => {
    if (!turn || typeof turn.speaker !== 'string' || typeof turn.text !== 'string') {
      throw new Error(`第 ${index + 1} 段发言需要角色名和台词正文`)
    }
    const speaker = turn.speaker.trim()
    const text = turn.text.trim()
    if (!speaker || speaker.length > 80) throw new Error(`第 ${index + 1} 段角色名不能为空，且不超过 80 字`)
    if (!text || text.length > 100000) throw new Error(`第 ${index + 1} 段台词不能为空，且不超过 100000 字`)
    return { speaker, text }
  })
  const notes = value.notes ?? ''
  if (typeof notes !== 'string' || notes.length > 500000) throw new Error('脚本备注必须是文本，且不超过 500000 字')
  const document = { version: PODCAST_TRANSCRIPT_VERSION, turns, notes: notes.trim() }
  // 保留导入原文，方便核对非台词上下文与原始角色标记；不是媒体地址。
  if (value.source !== undefined) {
    if (!value.source || typeof value.source.path !== 'string' || typeof value.source.markdown !== 'string') {
      throw new Error('脚本来源需要 path 和 markdown 文本')
    }
    document.source = { path: value.source.path, markdown: value.source.markdown }
  }
  return document
}

export function serializePodcastTranscript(value, options) {
  return `${JSON.stringify(normalizePodcastTranscript(value, options), null, 2)}\n`
}

export function formatPodcastTranscript(value) {
  const document = normalizePodcastTranscript(value, { allowEmpty: true })
  const dialogue = document.turns.map((turn) => `${turn.speaker}：\n${turn.text}`).join('\n\n')
  return [dialogue, document.notes ? `脚本备注：\n${document.notes}` : ''].filter(Boolean).join('\n\n')
}
