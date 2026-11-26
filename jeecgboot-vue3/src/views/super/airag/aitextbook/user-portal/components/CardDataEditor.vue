<template>
  <div class="card-editor">
    <!-- 解析失败 / 结构不认识 → 明确告知，让管理员退回 JSON 视图，绝不静默改数据 -->
    <a-alert
      v-if="problem"
      type="warning"
      show-icon
      :message="problem"
      class="ce-alert"
    />

    <div v-else-if="draft" class="ce-body">
      <!-- ── 页头 ─────────────────────────────────────── -->
      <section class="ce-section">
        <div class="ce-section-head">
          <span class="ce-section-title">页头</span>
          <span class="ce-section-sub">cardData.pageData.header</span>
        </div>
        <div class="ce-row">
          <label class="ce-field ce-field--narrow">
            <span class="ce-label">序号</span>
            <a-input
              v-model:value="draft.pageData.header.hugeNumber"
              size="small"
              placeholder="1 / 一 / 任务一"
            />
          </label>
          <label class="ce-field">
            <span class="ce-label">主标题 <i class="ce-req">必填</i></span>
            <a-input
              v-model:value="draft.pageData.header.mainTitle"
              size="small"
              placeholder="这一课叫什么"
            />
          </label>
        </div>
        <label class="ce-field">
          <span class="ce-label">英文副标题 <i class="ce-opt">可选</i></span>
          <a-input
            v-model:value="draft.pageData.header.englishSubtitle"
            size="small"
            placeholder="留空则不出现在内容里"
          />
        </label>
      </section>

      <!-- ── 导语 ─────────────────────────────────────── -->
      <section class="ce-section">
        <div class="ce-section-head">
          <span class="ce-section-title">导语</span>
          <span class="ce-section-sub">cardData.pageData.introParagraph</span>
        </div>
        <a-textarea
          v-model:value="draft.pageData.introParagraph"
          :auto-size="{ minRows: 3, maxRows: 8 }"
          placeholder="这一段话会显示在卡片正文之前"
        />
      </section>

      <!-- ── 模块 ─────────────────────────────────────── -->
      <section class="ce-section">
        <div class="ce-section-head">
          <span class="ce-section-title">
            知识模块
            <a-tag color="blue">{{ droneCount }} 个</a-tag>
            <a-tag>{{ featureCount }} 个要点</a-tag>
          </span>
          <a-button size="small" type="dashed" @click="addDrone">＋ 新增模块</a-button>
        </div>

        <a-empty v-if="!droneCount" description="这张卡片还没有知识模块" />

        <a-collapse
          v-else
          v-model:activeKey="activeKeys"
          :bordered="false"
          class="ce-collapse"
        >
          <a-collapse-panel
            v-for="(drone, droneIndex) in draft.pageData.drones"
            :key="droneKey(droneIndex)"
          >
            <template #header>
              <div class="ce-panel-head">
                <span class="ce-panel-index">{{ String(droneIndex + 1).padStart(2, '0') }}</span>
                <span class="ce-panel-title">{{ drone.title || '（未命名模块）' }}</span>
                <a-tag :color="droneColor(droneIndex)">{{ (drone.features || []).length }} 要点</a-tag>
              </div>
            </template>

            <template #extra>
              <a-space size="small" @click.stop>
                <a-tooltip title="上移">
                  <a-button
                    size="small"
                    type="text"
                    :disabled="droneIndex === 0"
                    @click.stop="moveDrone(droneIndex, -1)"
                  >↑</a-button>
                </a-tooltip>
                <a-tooltip title="下移">
                  <a-button
                    size="small"
                    type="text"
                    :disabled="droneIndex === droneCount - 1"
                    @click.stop="moveDrone(droneIndex, 1)"
                  >↓</a-button>
                </a-tooltip>
                <a-popconfirm
                  title="删除这个模块？它下面的要点会一起删除。"
                  ok-text="删除"
                  cancel-text="取消"
                  @confirm="removeDrone(droneIndex)"
                >
                  <a-button size="small" type="text" danger @click.stop>删除</a-button>
                </a-popconfirm>
              </a-space>
            </template>

            <div class="ce-row">
              <label class="ce-field">
                <span class="ce-label">模块标题 <i class="ce-req">必填</i></span>
                <a-input v-model:value="drone.title" size="small" />
              </label>
              <label class="ce-field ce-field--narrow">
                <span class="ce-label">图标类名 <i class="ce-opt">可选</i></span>
                <a-input
                  v-model:value="drone.iconClass"
                  size="small"
                  placeholder="fa-solid fa-cube"
                />
              </label>
            </div>

            <label class="ce-field">
              <span class="ce-label">模块说明</span>
              <a-textarea
                v-model:value="drone.description"
                :auto-size="{ minRows: 2, maxRows: 6 }"
              />
            </label>

            <label class="ce-field">
              <span class="ce-label">配图地址 <i class="ce-opt">可选</i></span>
              <a-input
                v-model:value="drone.imageUrl"
                size="small"
                placeholder="https://… 或留空"
              />
            </label>

            <!-- 要点 -->
            <div class="ce-features">
              <div class="ce-features-head">
                <span class="ce-features-title">要点</span>
                <a-button size="small" type="link" @click="addFeature(droneIndex)">
                  ＋ 新增要点
                </a-button>
              </div>

              <a-empty
                v-if="!(drone.features || []).length"
                :image="null"
                description="这个模块还没有要点"
                class="ce-features-empty"
              />

              <div
                v-for="(feature, featureIndex) in drone.features"
                :key="featureIndex"
                class="ce-feature"
              >
                <div class="ce-feature-head">
                  <span class="ce-feature-index">{{ String(featureIndex + 1).padStart(2, '0') }}</span>
                  <a-space size="small">
                    <a-tooltip title="上移">
                      <a-button
                        size="small"
                        type="text"
                        :disabled="featureIndex === 0"
                        @click="moveFeature(droneIndex, featureIndex, -1)"
                      >↑</a-button>
                    </a-tooltip>
                    <a-tooltip title="下移">
                      <a-button
                        size="small"
                        type="text"
                        :disabled="featureIndex === drone.features.length - 1"
                        @click="moveFeature(droneIndex, featureIndex, 1)"
                      >↓</a-button>
                    </a-tooltip>
                    <a-popconfirm
                      title="删除这个要点？"
                      ok-text="删除"
                      cancel-text="取消"
                      @confirm="removeFeature(droneIndex, featureIndex)"
                    >
                      <a-button size="small" type="text" danger>删除</a-button>
                    </a-popconfirm>
                  </a-space>
                </div>
                <label class="ce-field">
                  <span class="ce-label">要点标题 <i class="ce-req">必填</i></span>
                  <a-input v-model:value="feature.label" size="small" />
                </label>
                <label class="ce-field">
                  <span class="ce-label">正文</span>
                  <a-textarea
                    v-model:value="feature.text"
                    :auto-size="{ minRows: 2, maxRows: 10 }"
                  />
                </label>
                <label class="ce-field">
                  <span class="ce-label">配图地址 <i class="ce-opt">可选</i></span>
                  <a-input
                    v-model:value="feature.imageUrl"
                    size="small"
                    placeholder="https://… 或留空"
                  />
                </label>
              </div>
            </div>
          </a-collapse-panel>
        </a-collapse>
      </section>

      <p class="ce-foot">
        表单里没列出的字段会原样保留，不会被这次编辑弄丢。
      </p>
    </div>
  </div>
</template>

<script setup>
/**
 * 知识卡片（cardData/*.json）结构化编辑器
 *
 * 为什么只给卡片做表单：
 *   全库 275 个卡片文件的结构完全一致（pageData.header / introParagraph / drones[] / features[]），
 *   而 graph/ 目录下混了 5 种不同 schema、单文件最大 1MB / 3.2 万行 —— 那种只能靠 JSON 编辑器。
 *
 * 为什么可以直接在解析后的对象上改：
 *   src/utils/reviewTarget.js 的 computeContentVersion('card', payload) 走 hashContent，
 *   内部用 stableStringify 先对键排序，所以**键顺序不影响版本号**，只要对象深度相等，
 *   已审核的卡片就不会被误判成「内容已更新」。
 *
 * 数据安全：
 *   draft 是原文的深拷贝，只改动页面上出现的那几个字段，
 *   其余未知字段、未知层级原样保留 —— 万一将来卡片 schema 扩展，这里不会吞数据。
 */
import { ref, computed, watch } from 'vue'

const props = defineProps({
  /** 原始 JSON 字符串（父组件 editorContent） */
  content: { type: String, default: '' }
})
const emit = defineEmits(['update:content'])

/** 解析后的整棵树；null 表示不能进表单模式 */
const draft = ref(null)
/** 不能进表单的原因（展示给管理员） */
const problem = ref('')
/**
 * 最近一次由本组件写出去的字符串，用来避免 watch ↔ emit 死循环。
 *
 * ⚠️ 初值必须是 null，不能是 ''。
 * 否则打开一个空文件（props.content === ''）时，下面 immediate 的 watch
 * 会在 `text === lastEmitted` 处直接 return，loadContent 根本不执行，
 * 管理员看到一个空白面板却没有任何「这个文件是空的」提示。
 */
let lastEmitted = null
/** 展开的面板 */
const activeKeys = ref([])

const droneCount = computed(() => {
  const drones = draft.value?.pageData?.drones
  return Array.isArray(drones) ? drones.length : 0
})

const featureCount = computed(() => {
  const drones = draft.value?.pageData?.drones
  if (!Array.isArray(drones)) return 0
  return drones.reduce((sum, drone) => sum + ((drone.features || []).length), 0)
})

/** 每 3 个模块换一个颜色，和 TaskDetailCard 的分组配色呼应 */
const DRONE_COLORS = ['blue', 'green', 'orange', 'purple', 'cyan', 'magenta']
const droneColor = (index) => DRONE_COLORS[index % DRONE_COLORS.length]

const droneKey = (index) => `drone-${index}`

/**
 * 把 JSON 字符串解析成可编辑的 draft。
 * 结构不认识时返回 false，让 UI 显示提示，管理员可以切回 JSON 视图自己处理。
 */
function loadContent(text) {
  problem.value = ''
  const raw = String(text || '').trim()
  if (!raw) {
    draft.value = null
    problem.value = '这个文件是空的，请切到「JSON 视图」从零开始写。'
    return false
  }
  let parsed
  try {
    parsed = JSON.parse(raw)
  } catch (error) {
    draft.value = null
    problem.value = `JSON 解析失败（${error.message}），请切到「JSON 视图」修好后再回来。`
    return false
  }
  const pageData = parsed?.pageData
  if (!pageData || typeof pageData !== 'object' || Array.isArray(pageData)) {
    draft.value = null
    problem.value = '这个文件没有 pageData 节点，不像是知识卡片，请用「JSON 视图」编辑。'
    return false
  }
  if (pageData.drones !== undefined && !Array.isArray(pageData.drones)) {
    draft.value = null
    problem.value = 'pageData.drones 不是数组，无法用表单编辑，请用「JSON 视图」。'
    return false
  }

  // 补齐表单需要的容器（只在缺失时补，已有的一律不动）
  if (!pageData.header || typeof pageData.header !== 'object' || Array.isArray(pageData.header)) {
    pageData.header = {}
  }
  if (!Array.isArray(pageData.drones)) pageData.drones = []
  if (typeof pageData.introParagraph !== 'string') {
    pageData.introParagraph = pageData.introParagraph == null ? '' : String(pageData.introParagraph)
  }
  pageData.drones.forEach((drone) => {
    if (!drone || typeof drone !== 'object') return
    if (!Array.isArray(drone.features)) drone.features = []
  })

  draft.value = parsed
  baseline = serialize()
  lastEmitted = null
  activeKeys.value = droneKeys()
  return true
}

function droneKeys() {
  return (draft.value?.pageData?.drones || []).map((_, index) => droneKey(index))
}

/**
 * 序列化回字符串。
 *
 * ⚠️ 这里**刻意不做任何字段规整**（不删空串、不补默认值）。
 * 原因：computeContentVersion('card', payload) 是对整个对象做哈希，
 * 全库现有 142 个 drone 的 imageUrl 就是空串 ''，如果我顺手把空串删掉，
 * 这些卡片的对象结构就变了 —— 所有已审核的卡片会立刻变成「内容已更新」。
 * 空串也是原始数据的一部分，原样写回。
 */
function serialize() {
  if (!draft.value) return props.content
  return `${JSON.stringify(draft.value, null, 2)}\n`
}

/**
 * 打开时的基线：只点开看一眼、什么都没改就点保存时，
 * 不该把重新格式化后的文本写回去（内容没变却白白产生一个历史版本）。
 */
let baseline = ''

function push() {
  const text = serialize()
  // 和「上一次真正发出去的内容」比：用户改了又改回去时也要回写，
  // 否则父组件会残留中间状态。
  if (text === lastEmitted) return
  // 刚载入、一个字都没改：不 emit，避免把 2 空格缩进的格式化结果当成一次编辑
  if (!lastEmitted && text === baseline) return
  lastEmitted = text
  emit('update:content', text)
}

/* ── 增删 / 排序 ───────────────────────────────────── */

function addDrone() {
  const drones = draft.value.pageData.drones
  drones.push({
    iconClass: '',
    title: '',
    description: '',
    features: []
  })
  const index = drones.length - 1
  activeKeys.value = [...activeKeys.value, droneKey(index)]
  push()
}

function removeDrone(index) {
  draft.value.pageData.drones.splice(index, 1)
  activeKeys.value = droneKeys()
  push()
}

function moveDrone(index, offset) {
  const drones = draft.value.pageData.drones
  const target = index + offset
  if (target < 0 || target >= drones.length) return
  const [item] = drones.splice(index, 1)
  drones.splice(target, 0, item)
  activeKeys.value = droneKeys()
  push()
}

function addFeature(droneIndex) {
  const drone = draft.value.pageData.drones[droneIndex]
  if (!Array.isArray(drone.features)) drone.features = []
  drone.features.push({ label: '', text: '' })
  activeKeys.value = Array.from(new Set([...activeKeys.value, droneKey(droneIndex)]))
  push()
}

function removeFeature(droneIndex, featureIndex) {
  draft.value.pageData.drones[droneIndex].features.splice(featureIndex, 1)
  push()
}

function moveFeature(droneIndex, featureIndex, offset) {
  const features = draft.value.pageData.drones[droneIndex].features
  const target = featureIndex + offset
  if (target < 0 || target >= features.length) return
  const [item] = features.splice(featureIndex, 1)
  features.splice(target, 0, item)
  push()
}

/* ── 父 → 子 同步 ─────────────────────────────────── */

watch(
  () => props.content,
  (text) => {
    // 自己刚推上去的那份，不用再解析一遍；否则每敲一个字都会整棵树重建
    if (text === lastEmitted) return
    loadContent(text)
  },
  { immediate: true }
)

/** 表单里任何字段改动都立即回写（draft 是响应式的，这里 watch 深处） */
watch(
  draft,
  () => {
    if (!draft.value) return
    push()
  },
  { deep: true }
)

/* 供父组件点「保存」时做校验 */
defineExpose({
  /**
   * 强制把当前 draft 同步回父组件。
   *
   * 为什么需要：draft → editorContent 是走 watch(draft, …, { deep: true }) 的，
   * 而 Vue 的 watcher 默认异步（flush: 'pre'）。如果管理员改完最后一个字段
   * 立刻点「保存」，理论上存在「editorContent 还是上一版」的窗口期。
   * 点保存时先调这里同步刷一次，把这个竞态彻底消掉。
   */
  flush() {
    if (!draft.value) return
    lastEmitted = null
    push()
  },
  /** 表单视图下的问题列表；空数组 = 可以保存 */
  collectIssues() {
    const issues = []
    if (problem.value) {
      issues.push(problem.value)
      return issues
    }
    const pageData = draft.value?.pageData
    if (!pageData) {
      issues.push('页面结构缺失')
      return issues
    }
    const mainTitle = String(pageData.header?.mainTitle || '').trim()
    if (!mainTitle) issues.push('页头「主标题」不能为空')
    const drones = Array.isArray(pageData.drones) ? pageData.drones : []
    drones.forEach((drone, droneIndex) => {
      const prefix = `第 ${droneIndex + 1} 个模块`
      if (!String(drone?.title || '').trim()) issues.push(`${prefix} 的「模块标题」不能为空`)
      const features = Array.isArray(drone?.features) ? drone.features : []
      features.forEach((feature, featureIndex) => {
        if (!String(feature?.label || '').trim()) {
          issues.push(`${prefix} 第 ${featureIndex + 1} 个要点的「要点标题」不能为空`)
        }
      })
    })
    return issues
  }
})
</script>

<style scoped>
.card-editor {
  max-height: 62vh;
  overflow-y: auto;
  padding-right: 4px;
}

.ce-alert {
  margin-bottom: 12px;
}

.ce-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.ce-section {
  border: 1px solid #f0f0f0;
  border-radius: 8px;
  padding: 12px 14px 14px;
  background: #fff;
}

.ce-section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.ce-section-title {
  font-weight: 600;
  font-size: 13.5px;
  color: #1f2328;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.ce-section-sub {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 11.5px;
  color: #a0a4ab;
}

.ce-row {
  display: flex;
  gap: 10px;
}

.ce-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-bottom: 10px;
  flex: 1 1 auto;
  min-width: 0;
}

.ce-row .ce-field {
  margin-bottom: 10px;
}

.ce-field--narrow {
  flex: 0 0 160px;
}

.ce-label {
  font-size: 12px;
  color: #5c6370;
}

.ce-req {
  font-style: normal;
  color: #d4380d;
  font-size: 11px;
}

.ce-opt {
  font-style: normal;
  color: #a0a4ab;
  font-size: 11px;
}

.ce-collapse {
  background: transparent;
}

.ce-collapse :deep(.ant-collapse-item) {
  border: 1px solid #f0f0f0;
  border-radius: 8px;
  margin-bottom: 8px;
  background: #fafafa;
}

.ce-collapse :deep(.ant-collapse-header) {
  padding: 8px 12px !important;
  align-items: center !important;
}

.ce-collapse :deep(.ant-collapse-content-box) {
  padding: 12px !important;
  background: #fff;
}

.ce-panel-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.ce-panel-index {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 11.5px;
  color: #fff;
  background: #1f2328;
  border-radius: 4px;
  padding: 1px 6px;
}

.ce-panel-title {
  font-weight: 600;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ce-features {
  margin-top: 6px;
  border-top: 1px dashed #e8e8e8;
  padding-top: 10px;
}

.ce-features-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.ce-features-title {
  font-size: 12px;
  font-weight: 600;
  color: #5c6370;
}

.ce-features-empty {
  margin: 6px 0 0;
  padding: 0;
}

.ce-features-empty :deep(.ant-empty-description) {
  font-size: 12px;
  color: #a0a4ab;
}

.ce-feature {
  border: 1px solid #f0f0f0;
  border-radius: 6px;
  padding: 10px 12px;
  margin-bottom: 8px;
  background: #fcfcfd;
}

.ce-feature-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.ce-feature-index {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 11px;
  color: #8c929b;
}

.ce-foot {
  margin: 0;
  font-size: 11.5px;
  color: #a0a4ab;
}
</style>
