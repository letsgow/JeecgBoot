<template>
  <div class="transcript-editor">
    <p class="transcript-help">按发言顺序填写角色和台词，无需时间戳。这里只修改文字，不会自动更新已录制的音频或同步字幕。</p>
    <a-alert v-if="parseError" type="error" :message="parseError" show-icon />
    <template v-else>
      <div v-for="(turn, index) in turns" :key="turn.key" class="turn-editor">
        <div class="turn-head">
          <span class="turn-number">{{ index + 1 }}</span>
          <a-input v-model:value="turn.speaker" :maxlength="80" :aria-label="`第 ${index + 1} 段角色`" placeholder="角色名，例如：小翼、周老师" @change="sync" />
          <a-button size="small" :disabled="index === 0" :aria-label="`上移第 ${index + 1} 段`" @click="move(index, -1)">上移</a-button>
          <a-button size="small" :disabled="index === turns.length - 1" :aria-label="`下移第 ${index + 1} 段`" @click="move(index, 1)">下移</a-button>
          <a-popconfirm title="删除这段发言？保存后才会生效。" ok-text="删除" cancel-text="取消" @confirm="remove(index)">
            <a-button size="small" danger :aria-label="`删除第 ${index + 1} 段`">删除</a-button>
          </a-popconfirm>
        </div>
        <a-textarea v-model:value="turn.text" :aria-label="`第 ${index + 1} 段台词`" :auto-size="{ minRows: 2, maxRows: 8 }" placeholder="这个角色说什么话……" @change="sync" />
      </div>
      <div v-if="!turns.length" class="transcript-empty">这集还没有原始台词，可以从添加第一段发言开始。</div>
      <a-button class="add-turn" @click="add">＋ 添加发言</a-button>
      <details class="transcript-notes">
        <summary>脚本备注（角色设定、教学要点等，不作为角色台词）</summary>
        <a-textarea v-model:value="notes" :auto-size="{ minRows: 3, maxRows: 10 }" aria-label="脚本备注" @change="sync" />
      </details>
    </template>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import { normalizePodcastTranscript } from '/@/views/super/airag/aitextbook/user-portal/shared/podcastTranscript.mjs'

const props = defineProps({ content: { type: String, default: '' } })
const emit = defineEmits(['update:content'])
const turns = ref([])
const notes = ref('')
const parseError = ref('')
let source
let sequence = 0
let lastEmitted = ''

watch(() => props.content, (text) => {
  if (text === lastEmitted) return
  try {
    const document = normalizePodcastTranscript(JSON.parse(text), { allowEmpty: true })
    turns.value = document.turns.map((turn) => ({ ...turn, key: ++sequence }))
    notes.value = document.notes
    source = document.source
    parseError.value = ''
  } catch (error) {
    parseError.value = `台词格式无法读取：${error.message}`
  }
}, { immediate: true })

function sync() {
  const document = {
    version: 1,
    turns: turns.value.map(({ speaker, text }) => ({ speaker, text })),
    notes: notes.value,
    ...(source ? { source } : {})
  }
  lastEmitted = `${JSON.stringify(document, null, 2)}\n`
  emit('update:content', lastEmitted)
}
function add() {
  turns.value.push({ speaker: turns.value.at(-1)?.speaker || '', text: '', key: ++sequence })
  sync()
}
function remove(index) { turns.value.splice(index, 1); sync() }
function move(index, offset) {
  const next = index + offset
  if (next < 0 || next >= turns.value.length) return
  const [turn] = turns.value.splice(index, 1)
  turns.value.splice(next, 0, turn)
  sync()
}
</script>

<style scoped>
.transcript-help { color: #64748b; font-size: 13px; line-height: 1.7; margin: 0 0 14px; }
.turn-editor { padding: 12px; margin-bottom: 12px; background: #fff; border: 1px solid #e2e8f0; border-radius: 8px; }
.turn-head { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; }
.turn-head .ant-input { flex: 1; min-width: 0; }
.turn-number { color: #64748b; font-size: 12px; min-width: 20px; }
.transcript-empty { padding: 24px; text-align: center; color: #64748b; }
.add-turn { margin-bottom: 16px; }
.transcript-notes summary { cursor: pointer; color: #64748b; margin-bottom: 8px; }
@media (max-width: 600px) {
  .turn-head { flex-wrap: wrap; }
  .turn-head .ant-input { flex-basis: calc(100% - 32px); }
}
</style>
