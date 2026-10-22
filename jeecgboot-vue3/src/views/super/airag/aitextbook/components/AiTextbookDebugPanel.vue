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
            <a-descriptions-item label="判定依据">
              {{ turn.intent?.reason || '-' }}
            </a-descriptions-item>
            <a-descriptions-item label="分类作用" :span="2">
              仅作路由提示，实际检索由模型自行决定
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
            {{ turn.answer || (turn.loading ? '思考中…' : '') }}
          </div>
        </div>

      </div>
    </div>

    <!-- 输入区：固定在底部，可多次发送 -->
    <div class="debug-input">
      <div class="input-tip">
        知识库：{{ knowledgeId || '未配置' }}
        <span v-if="!knowledgeId" class="warn">（请先在左侧添加知识库）</span>
      </div>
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
  import { ref, computed, watch, nextTick } from 'vue';
  import { textbookChat, textbookChunkDetail } from '../AiTextbook.api';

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

      const canAsk = computed(() => !!draft.value.trim() && !!props.knowledgeId && !!props.appId);

      // 切换 agent 时清空历史，避免把上一个 agent 的对话带过去
      watch(
        () => props.appId,
        () => {
          turns.value = [];
          draft.value = '';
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

        const turn: DebugTurn = {
          question,
          answer: '',
          error: '',
          intent: null,
          retrieval: null,
          tools: [],
          loading: true,
        };
        // 先按历史轮次组装，再把自己加入列表
        const history = buildHistory(turns.value);
        turns.value.push(turn);
        await scrollToBottom();

        try {
          const stream: any = await textbookChat({
            question,
            knowledgeId: props.knowledgeId,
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
        if (!props.knowledgeId) {
          hit.error = '未配置知识库，无法查询分片';
          return;
        }
        hit.loading = true;
        hit.error = '';
        try {
          const res: any = await textbookChunkDetail({
            knowledgeId: props.knowledgeId,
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
    font-size: 12px;
    color: #8f959e;
    margin-bottom: 6px;

    .warn {
      color: #e6a343;
    }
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
