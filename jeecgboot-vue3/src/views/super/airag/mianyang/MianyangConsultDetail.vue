<template>
  <BasicDrawer @register="registerDrawer" title="会话详情" width="860px" :showFooter="false" destroyOnClose>
    <a-spin :spinning="loading">
      <a-empty v-if="!loading && !session" description="没有可展示的会话" />
      <template v-else-if="session">
        <div class="session-meta">
          <div>应用：{{ session.appName || '—' }}</div>
          <div>会话：{{ session.conversationId }}</div>
          <div>轮数：{{ session.turns?.length || 0 }}</div>
        </div>
        <div v-for="(turn, index) in session.turns" :key="turn.historyId" class="turn">
          <div class="turn-title">
            <span>第 {{ index + 1 }} 轮</span>
            <a-tag>{{ statusLabel(turn.status) }}</a-tag>
            <a-tag>召回{{ captureLabel(turn.retrievalCaptureStatus) }}</a-tag>
            <span class="turn-time">{{ turn.createTime || '—' }}</span>
          </div>
          <div v-if="turn.appName" class="turn-app">应用：{{ turn.appName }}</div>
          <div class="bubble question">
            <div class="bubble-label">问题</div>
            <div class="bubble-text">{{ turn.question }}</div>
          </div>
          <div class="bubble answer">
            <div class="bubble-label">回答</div>
            <div class="bubble-text">{{ turn.answer || '—' }}</div>
          </div>
          <div class="chunk-title">召回分片</div>
          <a-empty v-if="!turn.chunks?.length" description="无召回分片" />
          <a-table
            v-else
            :columns="chunkColumns"
            :data-source="turn.chunks"
            :pagination="false"
            row-key="id"
            size="small"
            :scroll="{ x: 760 }"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.dataIndex === 'score'">
                {{ record.score }}<span v-if="record.scoreMetric" class="metric">（{{ record.scoreMetric }}）</span>
              </template>
              <template v-else-if="column.dataIndex === 'usedInContext'">
                {{ contextLabel(record.usedInContext) }}
              </template>
              <template v-else-if="column.dataIndex === 'chunkText'">
                <div class="chunk-text">{{ record.chunkText }}</div>
              </template>
            </template>
          </a-table>
        </div>
      </template>
    </a-spin>
  </BasicDrawer>
</template>

<script lang="ts" setup>
  import { ref } from 'vue';
  import { BasicDrawer, useDrawerInner } from '/@/components/Drawer';
  import { detail, SessionDetail } from './mianyangConsult.api';
  import { captureLabel, chunkColumns, contextLabel, statusLabel } from './mianyangConsult.data';

  const session = ref<SessionDetail | null>(null);
  const loading = ref(false);

  const [registerDrawer] = useDrawerInner(async (data: { conversationId: string; appId?: string }) => {
    session.value = null;
    loading.value = true;
    try {
      const params: { conversationId: string; appId?: string } = { conversationId: data.conversationId };
      if (data.appId) {
        params.appId = data.appId;
      }
      session.value = await detail(params);
    } catch {
      session.value = null;
    } finally {
      loading.value = false;
    }
  });
</script>

<style lang="less" scoped>
  .session-meta {
    display: flex;
    flex-wrap: wrap;
    gap: 16px;
    margin-bottom: 16px;
    color: rgba(0, 0, 0, 0.65);
  }

  .turn {
    margin-bottom: 20px;
    padding-bottom: 12px;
    border-bottom: 1px solid #f0f0f0;
  }

  .turn-title {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    margin-bottom: 8px;
    font-weight: 600;
  }

  .turn-time,
  .turn-app {
    color: rgba(0, 0, 0, 0.45);
    font-weight: 400;
  }

  .bubble {
    margin-bottom: 8px;
    padding: 8px 12px;
    border-radius: 6px;
  }

  .question {
    background: #f5f7fb;
  }

  .answer {
    background: #f6ffed;
  }

  .bubble-label {
    margin-bottom: 4px;
    color: rgba(0, 0, 0, 0.45);
  }

  .bubble-text,
  .chunk-text {
    white-space: pre-wrap;
    word-break: break-word;
  }

  .chunk-text {
    max-height: 160px;
    overflow: auto;
  }

  .chunk-title {
    margin: 8px 0;
  }

  .metric {
    color: rgba(0, 0, 0, 0.45);
  }
</style>
