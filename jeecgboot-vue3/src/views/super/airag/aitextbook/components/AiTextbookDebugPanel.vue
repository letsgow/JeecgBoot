<template>
  <div class="debug-panel">
    <!-- 消息区：多轮对话，自动滚到底部 -->
    <div ref="scrollRef" class="debug-messages">
      <a-empty v-if="turns.length === 0" description="输入问题开始调试，支持多轮追问" />

      <div v-for="(turn, index) in turns" :key="index" class="debug-turn">
        <!-- 提问 -->
        <div class="turn-question">
          <div class="turn-role">我</div>
          <div class="turn-bubble">{{ turn.question }}</div>
        </div>

        <!-- 意图与检索摘要 -->
        <div v-if="turn.intent || turn.retrieval" class="turn-meta">
          <a-descriptions size="small" :column="2" bordered>
            <a-descriptions-item label="意图">
              <a-tag :color="intentColor(turn.intent)">{{ intentText(turn.intent) }}</a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="分类说明">
              {{ turn.intent?.reason || '-' }}
            </a-descriptions-item>
            <a-descriptions-item label="依赖上下文" :span="2">
              {{ turn.intent?.contextDependent === true ? '是' : turn.intent?.contextDependent === false ? '否' : '未知' }}
              （仅记录，暂不参与处理）
            </a-descriptions-item>
            <a-descriptions-item label="分类作用" :span="2">
              {{ turn.intent?.status === 'failed' ? '分类失败，本轮不附加路由提示，继续回答' : '仅作路由提示，实际检索由模型自行决定' }}
            </a-descriptions-item>
          </a-descriptions>
        </div>

        <!-- 工具调用轨迹 -->
        <div v-if="turn.tools.length > 0" class="turn-tools">
          <div class="tools-title">
            工具调用（{{ turn.tools.length }}）
            <span class="tools-tip">模型自主选择的检索步骤</span>
          </div>
          <div v-for="(tool, tIndex) in turn.tools" :key="tIndex" class="tool-block">
            <div class="tool-item">
              <a-tag color="geekblue">{{ tool.toolName }}</a-tag>
              <span class="tool-args">{{ formatArgs(tool.arguments) }}</span>
              <span class="tool-result">
                {{ tool.hitCount != null ? tool.hitCount + ' 条分片' : tool.resultLength + ' 字节' }}
              </span>
            </div>

            <!-- 检索类工具：列出分片标识，点开才拉正文 -->
            <div v-if="tool.hits && tool.hits.length > 0" class="tool-hits">
              <a-collapse :bordered="false" size="small" @change="(keys) => handleHitExpand(tool, keys)">
                <a-collapse-panel v-for="(hit, hIndex) in tool.hits" :key="hitKey(tool, hIndex)">
                  <template #header>
                    <div class="citation-header">
                      <a-tag color="blue">{{ formatScore(hit.score) }}</a-tag>
                      <span class="citation-title">{{ hit.titlePath }}</span>
                    </div>
                  </template>
                  <div class="citation-meta">
                    <span>分片：{{ hit.chunkId }}</span>
                    <span>章节：{{ hit.sectionId }}</span>
                    <span v-if="hit.lessonId">课时：{{ hit.lessonId }}</span>
                    <span v-if="hit.dataHash">锚点：{{ hit.dataHash }}</span>
                  </div>
                  <div v-if="hit.loading" class="citation-content">加载中…</div>
                  <a-alert v-else-if="hit.error" type="error" :message="hit.error" show-icon />
                  <template v-else-if="hit.detail">
                    <div class="citation-meta">
                      <span v-if="hit.detail.filename">文件：{{ hit.detail.filename }}</span>
                      <span v-if="hit.detail.startOffset != null">
                        位置：{{ hit.detail.startOffset }}-{{ hit.detail.endOffset }}
                      </span>
                    </div>
                    <div class="citation-content">{{ hit.detail.content }}</div>
                  </template>
                  <div v-else class="citation-content hint">展开后加载分片正文</div>
                </a-collapse-panel>
              </a-collapse>
            </div>

            <!-- 失败或空结果：直接显示提示文本 -->
            <div v-else-if="tool.resultPreview" class="tool-preview">
              <span class="tool-preview-name">{{ tool.toolName }} →</span>
              <span class="tool-preview-text">{{ tool.resultPreview }}</span>
            </div>
          </div>
        </div>

        <!-- 回答 -->
        <div class="turn-answer">
          <div class="turn-role">教材助手</div>
          <a-alert v-if="turn.error" type="error" :message="turn.error" show-icon />
          <div v-else class="turn-bubble answer-bubble">
            {{ turn.answer || (turn.loading ? '思考中…' : '') }}<span v-if="turn.loading && turn.answer" class="stream-caret">▍</span>
          </div>
        </div>

      </div>
    </div>

    <!-- 输入区：固定在底部，可多次发送 -->
    <div class="debug-input">
      <div class="input-tip">
        <span>知识库：</span>
        <a-select
          v-model:value="selectedKnowledgeId"
          class="knowledge-select"
          size="small"
          show-search
          option-filter-prop="label"
          placeholder="请选择教材知识库"
          :options="knowledgeSelectOptions"
          :loading="knowledgeLoading"
          :disabled="loading"
          @dropdown-visible-change="handleKnowledgeDropdownVisible"
          @change="handleKnowledgeChange"
        />
        <span v-if="!selectedKnowledgeId" class="warn">（请选择教材知识库后再调试）</span>
        <span v-else-if="selectedKnowledgeNotTextbook" class="warn">（该知识库不是教材知识库类型）</span>
      </div>
      <div class="input-tip-sub">仅作用于本页调试，不会修改左侧已保存的配置；切换知识库会清空上方对话。</div>
      <div class="input-row">
        <a-textarea
          v-model:value="draft"
          :rows="2"
          placeholder="输入问题，Enter 发送，Shift+Enter 换行"
          :disabled="loading"
          @pressEnter="handleEnter"
        />
        <div class="input-actions">
          <a-button v-if="turns.length > 0" size="small" :disabled="loading" @click="handleClear">清空</a-button>
          <a-button type="primary" :loading="loading" :disabled="!canAsk" @click="handleAsk">
            {{ loading ? '回答中' : '发送' }}
          </a-button>
        </div>
      </div>
    </div>
  </div>
</template>

<script lang="ts">
  import { ref, reactive, computed, watch, nextTick, onMounted } from 'vue';
  import {
    textbookChat,
    textbookChunkDetail,
    queryKnowledgeBathById,
    queryKnowledgeList,
    TEXTBOOK_KNOWLEDGE_TYPE,
  } from '../AiTextbook.api';

  /** 单轮对话的完整调试信息。 */
  interface DebugTurn {
    question: string;
    answer: string;
    error: string;
    intent: any;
    retrieval: any;
    tools: any[];
    loading: boolean;
  }

  export default {
    name: 'AiTextbookDebugPanel',
    props: {
      appId: { type: String, default: '' },
      knowledgeId: { type: String, default: '' },
    },
    setup(props) {
      const draft = ref<string>('');
      const loading = ref<boolean>(false);
      const turns = ref<DebugTurn[]>([]);
      const scrollRef = ref<HTMLElement>();

      // 调试用的知识库：默认取左侧配置的第一个，也可以在面板里临时切换
      const selectedKnowledgeId = ref<string>('');
      // 下拉选项，元素形如 { label, value, type }
      const knowledgeOptions = ref<any[]>([]);
      const knowledgeLoading = ref<boolean>(false);

      const knowledgeSelectOptions = computed(() =>
        knowledgeOptions.value.map((item) => ({ label: item.label, value: item.value }))
      );

      const selectedKnowledgeOption = computed(() =>
        knowledgeOptions.value.find((item) => item.value === selectedKnowledgeId.value)
      );

      /** 选中的知识库不是教材知识库时给出提示（多为历史数据） */
      const selectedKnowledgeNotTextbook = computed(
        () => !!selectedKnowledgeOption.value && selectedKnowledgeOption.value.type !== TEXTBOOK_KNOWLEDGE_TYPE
      );

      const canAsk = computed(() => !!draft.value.trim() && !!selectedKnowledgeId.value && !!props.appId);

      /**
       * 取逗号分隔知识库串里的第一个 id
       *
       * 调试面板一次只查一个知识库，左侧配置了多个时取第一个作为默认值。
       *
       * @param ids 逗号分隔的知识库 id
       */
      function firstKnowledgeId(ids: string) {
        return (
          (ids || '')
            .split(',')
            .map((item) => item.trim())
            .filter(Boolean)[0] || ''
        );
      }

      /**
       * 刷新可选的教材知识库。
       *
       * 只查 type=textbook 的知识库；左侧配置的库若还是旧数据（类型不是教材知识库），
       * 列表里查不到它，需要额外补上，避免调试面板直接不可用。
       */
      async function refreshKnowledgeOptions() {
        knowledgeLoading.value = true;
        try {
          const res: any = await queryKnowledgeList({
            pageNo: 1,
            pageSize: 100,
            type: TEXTBOOK_KNOWLEDGE_TYPE,
            column: 'createTime',
            order: 'desc',
          });
          const records: any[] = res?.success ? res.result?.records || [] : [];
          knowledgeOptions.value = records.map((item) => ({
            label: item.name,
            value: item.id,
            type: item.type,
          }));
          await appendConfiguredKnowledgeOptions();
        } finally {
          knowledgeLoading.value = false;
        }
        // 还没选过就跟随左侧配置，保证打开页面即可调试
        if (!selectedKnowledgeId.value) {
          selectedKnowledgeId.value = firstKnowledgeId(props.knowledgeId);
        }
      }

      /**
       * 把左侧已绑定、但不在教材知识库列表里的知识库补进下拉框
       *
       * 这些多是未重新分类的历史知识库，补进来后仍可选中调试，
       * 只是名称后会标注未分类。
       */
      async function appendConfiguredKnowledgeOptions() {
        const configuredIds = (props.knowledgeId || '')
          .split(',')
          .map((item) => item.trim())
          .filter(Boolean);
        const missingIds = configuredIds.filter((id) => !knowledgeOptions.value.some((option) => option.value === id));
        if (missingIds.length === 0) return;
        const fallbackOptions = missingIds.map((id) => ({
          label: `${id}（未分类为教材知识库）`,
          value: id,
          type: undefined,
        }));
        try {
          const res: any = await queryKnowledgeBathById({ ids: missingIds.join(',') });
          const records: any[] = res?.success ? res.result || [] : [];
          for (const option of fallbackOptions) {
            const matched = records.find((item) => item.id === option.value);
            if (matched) {
              option.label = `${matched.name}（未分类为教材知识库）`;
              option.type = matched.type;
            } else {
              option.label = `${option.value}（知识库已删除）`;
            }
          }
        } catch (e) {
          // 名称查询失败不影响教材知识库的下拉选择
        }
        knowledgeOptions.value = [...fallbackOptions, ...knowledgeOptions.value];
      }

      /** 打开下拉框时刷新一次，新建教材知识库后无需刷新页面 */
      function handleKnowledgeDropdownVisible(open: boolean) {
        if (open) {
          refreshKnowledgeOptions();
        }
      }

      /** 切换知识库时清空历史，避免把别的教材的回答混进当前会话 */
      function handleKnowledgeChange() {
        turns.value = [];
        draft.value = '';
      }

      onMounted(() => {
        refreshKnowledgeOptions();
      });

      // 切换 agent 时清空历史，避免把上一个 agent 的对话带过去
      watch(
        () => props.appId,
        () => {
          turns.value = [];
          draft.value = '';
        }
      );

      // 左侧配置增删知识库后刷新下拉框，若当前没选中则自动跟随
      watch(
        () => props.knowledgeId,
        () => {
          refreshKnowledgeOptions();
        }
      );

      /**
       * Enter 发送，Shift+Enter 换行
       *
       * @param e 键盘事件
       */
      function handleEnter(e: KeyboardEvent) {
        if (e.shiftKey) return;
        e.preventDefault();
        handleAsk();
      }

      /**
       * 发送一轮提问。
       *
       * 后端不保存会话，历史由前端回传，因此每轮都带上之前的问题与回答。
       */
      async function handleAsk() {
        if (!canAsk.value || loading.value) return;
        const question = draft.value.trim();
        draft.value = '';
        loading.value = true;

        // 必须用 reactive 包一层：普通对象 push 进数组后仍是原始对象，
        // 直接改它的字段不会触发重渲染，流式回答会攒到结束时才一次性显示。
        const turn = reactive<DebugTurn>({
          question,
          answer: '',
          error: '',
          intent: null,
          retrieval: null,
          tools: [],
          loading: true,
        });
        // 先按历史轮次组装，再把自己加入列表
        const history = buildHistory(turns.value);
        turns.value.push(turn);
        await scrollToBottom();

        try {
          const stream: any = await textbookChat({
            question,
            knowledgeId: selectedKnowledgeId.value,
            appId: props.appId,
            history,
          });
          if (!stream) {
            turn.error = '请求失败，请查看后台日志';
            return;
          }
          await readStream(stream, turn);
        } catch (e: any) {
          turn.error = e?.message || '调试请求失败';
        } finally {
          turn.loading = false;
          loading.value = false;
          await scrollToBottom();
        }
      }

      /**
       * 组装历史对话：把已完成轮次按时间顺序展开成 user / assistant 交替。
       *
       * @param allTurns 已完成的轮次（不含本轮）
       */
      function buildHistory(allTurns: DebugTurn[]) {
        const history: Array<{ role: string; content: string }> = [];
        for (const item of allTurns) {
          if (!item.answer) continue;
          history.push({ role: 'user', content: item.question });
          history.push({ role: 'assistant', content: item.answer });
        }
        return history;
      }

      /**
       * 按 SSE 协议读取流，逐事件更新当前轮次
       *
       * @param stream ReadableStream
       * @param turn 当前轮次
       */
      async function readStream(stream: any, turn: DebugTurn) {
        const reader = stream.getReader();
        const decoder = new TextDecoder('UTF-8');
        let buffer = '';
        while (true) {
          const { done, value } = await reader.read();
          if (done) break;
          buffer += decoder.decode(value, { stream: true });
          // SSE 以空行分隔事件，最后一段可能不完整，留在 buffer 等下一批
          const blocks = buffer.split('\n\n');
          buffer = blocks.pop() || '';
          for (const block of blocks) {
            handleEvent(block, turn);
          }
          await scrollToBottom();
        }
        if (buffer.trim()) {
          handleEvent(buffer, turn);
        }
      }

      /**
       * 解析单个 SSE 事件块
       *
       * @param block 形如 "event:message\ndata:xxx"
       * @param turn 当前轮次
       */
      function handleEvent(block: string, turn: DebugTurn) {
        let eventName = 'message';
        const dataLines: string[] = [];
        for (const line of block.split('\n')) {
          if (line.startsWith('event:')) {
            eventName = line.slice(6).trim();
          } else if (line.startsWith('data:')) {
            dataLines.push(line.slice(5).replace(/^ /, ''));
          }
        }
        const raw = dataLines.join('\n');
        if (!raw) return;
        const payload = parsePayload(raw);
        switch (eventName) {
          case 'intent':
            turn.intent = payload;
            break;
          case 'retrieval':
            turn.retrieval = payload;
            break;
          case 'message':
            // 需要澄清时后端直接下发提示文案，此时不追加到回答里
            if (typeof payload === 'string') {
              if (turn.retrieval?.status && turn.retrieval.status !== 'ok') {
                turn.error = payload;
              } else {
                turn.answer += payload;
              }
            }
            break;
          case 'tool':
            // 模型每次调用检索工具都会下发一条，用于观察它的检索思路。
            // hits 里只有分片标识，正文在展开时才按 chunkId 拉取。
            if (payload && typeof payload === 'object') {
              if (Array.isArray(payload.hits)) {
                payload.hits = payload.hits.map((hit: any) => ({
                  ...hit,
                  detail: null,
                  loading: false,
                  error: '',
                }));
              }
              turn.tools.push(payload);
            }
            break;
          case 'error':
            turn.error = typeof payload === 'string' ? payload : JSON.stringify(payload);
            break;
          case 'done':
            // 后端明确结束，立即解除 loading，不依赖流关闭时机
            turn.loading = false;
            loading.value = false;
            break;
          default:
            break;
        }
      }

      /**
       * data 可能是 JSON 对象、数组，也可能是纯文本，按需降级
       *
       * @param raw 原始 data 内容
       */
      function parsePayload(raw: string) {
        const text = raw.trim();
        if (text.startsWith('{') || text.startsWith('[')) {
          try {
            return JSON.parse(text);
          } catch (e) {
            return text;
          }
        }
        return text;
      }

      /** 清空全部对话 */
      function handleClear() {
        turns.value = [];
        draft.value = '';
      }

      /** 滚动到底部，让最新回答可见 */
      async function scrollToBottom() {
        await nextTick();
        const el = scrollRef.value;
        if (el) {
          el.scrollTop = el.scrollHeight;
        }
      }

      /**
       * 意图分类中文名
       *
       * @param intent 意图对象
       */
      function intentText(intent: any) {
        if (intent?.status === 'failed') return '未分类';
        const category = intent?.category;
        const map: Record<string, string> = {
          LOCAL_FACT: '局部事实',
          CHAPTER: '章节问题',
          GLOBAL: '全局问题',
          GENERAL: '通用',
        };
        return map[category] || category || '-';
      }

      /**
       * 意图标签颜色
       *
       * @param intent 意图对象
       */
      function intentColor(intent: any) {
        const category = intent?.category;
        if (category === 'CHAPTER') return 'orange';
        if (category === 'GLOBAL') return 'purple';
        if (category === 'LOCAL_FACT') return 'green';
        return 'default';
      }

      /**
       * 相似度保留三位小数
       *
       * @param score 相似度
       */
      function formatScore(score: any) {
        const num = Number(score);
        return Number.isFinite(num) ? num.toFixed(3) : '-';
      }

      /**
       * 工具入参可能很长，截断后展示
       *
       * @param args 原始 arguments 字符串
       */
      function formatArgs(args: any) {
        const text = String(args || '');
        return text.length > 120 ? text.slice(0, 120) + '…' : text;
      }

      /**
       * 分片行的唯一 key
       *
       * @param tool   所属工具调用
       * @param hIndex 分片下标
       */
      function hitKey(tool: any, hIndex: number) {
        return `${tool.toolName}-${tool.hits[hIndex].chunkId}-${hIndex}`;
      }

      /**
       * 展开分片时按需拉取正文。
       *
       * SSE 事件里只带分片标识，正文由 /airag/textbook/chunk 单独查询，
       * 这样 SSE 事件不会因为正文而变得很大。
       *
       * @param hit 分片（含 chunkId）
       */
      async function loadHitDetail(hit: any) {
        if (!hit || hit.detail || hit.loading || !hit.chunkId) return;
        if (!selectedKnowledgeId.value) {
          hit.error = '未选择知识库，无法查询分片';
          return;
        }
        hit.loading = true;
        hit.error = '';
        try {
          const res: any = await textbookChunkDetail({
            knowledgeId: selectedKnowledgeId.value,
            chunkId: hit.chunkId,
          });
          if (res && res.success === false) {
            hit.error = res.message || '查询分片失败';
          } else {
            hit.detail = res?.result ?? res;
          }
        } catch (e: any) {
          hit.error = e?.message || '查询分片失败';
        } finally {
          hit.loading = false;
        }
      }

      /**
       * 折叠面板展开时，为刚展开的分片拉取正文。
       *
       * 折叠面板的 key 形如 `${toolName}-${chunkId}-${index}`，
       * 这里按下标反查对应的分片，已加载过的会直接跳过。
       *
       * @param tool 所属工具调用
       * @param keys 当前展开的 key 列表
       */
      function handleHitExpand(tool: any, keys: any) {
        const expanded: string[] = Array.isArray(keys) ? keys : [keys];
        for (const key of expanded) {
          const lastDash = String(key).lastIndexOf('-');
          const hIndex = Number(String(key).slice(lastDash + 1));
          if (!Number.isInteger(hIndex) || hIndex < 0) continue;
          const hit = tool.hits?.[hIndex];
          if (hit) {
            loadHitDetail(hit);
          }
        }
      }

      return {
        draft,
        loading,
        turns,
        scrollRef,
        canAsk,
        selectedKnowledgeId,
        knowledgeSelectOptions,
        knowledgeLoading,
        selectedKnowledgeNotTextbook,
        handleKnowledgeDropdownVisible,
        handleKnowledgeChange,
        handleAsk,
        handleEnter,
        handleClear,
        intentText,
        intentColor,
        formatScore,
        formatArgs,
        hitKey,
        loadHitDetail,
        handleHitExpand,
      };
    },
  };
</script>

<style scoped lang="less">
  .debug-panel {
    height: 100%;
    display: flex;
    flex-direction: column;
    min-height: 0;
  }

  .debug-messages {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    padding-right: 4px;
  }

  .debug-turn {
    margin-bottom: 20px;
    padding-bottom: 16px;
    border-bottom: 1px dashed #f0f0f0;

    &:last-child {
      border-bottom: none;
    }
  }

  .turn-role {
    font-size: 12px;
    color: #8f959e;
    margin-bottom: 4px;
  }

  .turn-bubble {
    padding: 10px 12px;
    border-radius: 6px;
    font-size: 13px;
    line-height: 1.8;
    white-space: pre-wrap;
    word-break: break-word;
  }

  .turn-question {
    margin-bottom: 12px;

    .turn-bubble {
      background: #f2f6ff;
      color: #1d2025;
    }
  }

  .turn-answer {
    .answer-bubble {
      background: #fafbfc;
      border: 1px solid #f0f0f0;
      color: #1d2025;
      min-height: 40px;
    }
  }

  .stream-caret {
    margin-left: 2px;
    color: #1677ff;
    animation: stream-caret-blink 1s steps(2, start) infinite;
  }

  @keyframes stream-caret-blink {
    to {
      visibility: hidden;
    }
  }

  .turn-meta {
    margin-bottom: 12px;
  }

  .turn-tools {
    margin-bottom: 12px;
  }

  .tools-title {
    font-size: 12px;
    font-weight: 600;
    color: #1d2025;
    margin-bottom: 6px;
  }

  .tools-tip {
    font-weight: 400;
    color: #8f959e;
    margin-left: 6px;
  }

  .tool-item {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 4px 0;
    font-size: 12px;
    min-width: 0;
  }

  .tool-block {
    margin-bottom: 8px;
  }

  .tool-block:last-child {
    margin-bottom: 0;
  }

  .tool-hits {
    margin: 2px 0 4px 4px;
  }

  .tool-args {
    color: #475467;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    flex: 1;
    min-width: 0;
  }

  .tool-result {
    color: #8f959e;
    flex-shrink: 0;
  }

  .tool-preview {
    display: flex;
    gap: 6px;
    margin-top: 4px;
    padding: 6px 8px;
    background: #f7f8fa;
    border-radius: 4px;
    font-size: 12px;
    line-height: 1.6;
  }

  .tool-preview-name {
    color: #8f959e;
    flex-shrink: 0;
  }

  .tool-preview-text {
    color: #475467;
    word-break: break-all;
  }

  .citation-content.hint {
    color: #8f959e;
  }

  .citation-header {
    display: flex;
    align-items: center;
    gap: 8px;
    min-width: 0;
  }

  .citation-title {
    font-size: 12px;
    color: #1d2025;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .citation-meta {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    font-size: 12px;
    color: #8f959e;
    margin-bottom: 8px;
  }

  .citation-content {
    font-size: 12px;
    line-height: 1.8;
    color: #475467;
    white-space: pre-wrap;
    word-break: break-word;
    max-height: 200px;
    overflow-y: auto;
    padding: 8px;
    background: #fafbfc;
    border-radius: 4px;
  }

  .debug-input {
    flex-shrink: 0;
    padding-top: 12px;
    border-top: 1px solid #f0f0f0;
  }

  .input-tip {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
    font-size: 12px;
    color: #8f959e;
    margin-bottom: 4px;

    .warn {
      color: #e6a343;
    }
  }

  .knowledge-select {
    width: 240px;
  }

  .input-tip-sub {
    font-size: 12px;
    color: #b0b4bb;
    margin-bottom: 8px;
  }

  .input-row {
    display: flex;
    gap: 8px;
    align-items: flex-end;
  }

  .input-actions {
    display: flex;
    flex-direction: column;
    gap: 6px;
    flex-shrink: 0;
  }
</style>
