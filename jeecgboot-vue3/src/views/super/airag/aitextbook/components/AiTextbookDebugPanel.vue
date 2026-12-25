<template>
  <div class="debug-panel">
    <!-- 会话身份：业务用户ID + 会话ID + 恢复 / 新建入口 -->
    <div class="session-bar">
      <div class="debug-heading">
        <h2>问答调试</h2>
        <a-button v-if="activeSession" size="small" type="text" :aria-expanded="sessionSettingsOpen" @click="sessionSettingsOpen = !sessionSettingsOpen">
          {{ sessionSettingsOpen ? '收起会话设置' : '会话设置' }}
        </a-button>
        <a-button size="small" :disabled="!canLoadSessionList" :aria-expanded="sessionListVisible" @click="toggleSessionList">
          历史会话<span v-if="sessionTotal > 0">（{{ sessionTotal }}）</span>
        </a-button>
      </div>
      <div v-show="!activeSession || sessionSettingsOpen" class="session-setup">
      <div class="session-fields">
        <label><span>业务用户 ID</span>
        <a-input
          v-model:value="userId"
          class="user-input"
          placeholder="输入业务用户 ID"
          aria-label="业务用户ID"
          :disabled="identityLocked"
          @blur="handleUserIdChange"
          @press-enter="handleUserIdChange"
        />
        </label>
        <label><span>会话 ID <small>选填</small></span>
        <a-tooltip title="留空由服务端生成；填自定义 ID 就用它。点「新建会话」时若这里仍是当前会话 ID，会自动改用服务端新生成的 ID。">
          <a-input
            v-model:value="sessionIdInput"
            class="session-input"
            placeholder="留空则自动生成"
            aria-label="会话ID"
            :disabled="identityLocked"
            @blur="handleSessionIdChange"
            @press-enter="handleSessionIdChange"
          />
        </a-tooltip>
        </label>
      </div>
      <div class="session-row">
        <a-button type="primary" :disabled="!canCreateSession" :loading="sessionBusy" @click="handleCreateSession">新建会话</a-button>
        <a-button :disabled="!canOpenSession" :loading="sessionBusy" @click="handleOpenSession()">恢复会话</a-button>
      </div>

      <div v-if="activeSession" class="session-info">
        <a-tooltip title="点击复制会话 ID">
          <button type="button" class="session-info-id" @click="copySessionId(activeSession.sessionId)">会话 {{ activeSession.sessionId }}</button>
        </a-tooltip>
        <span>业务用户 {{ activeSession.userId }}</span>
        <span>{{ activeSession.turnCount }} 轮</span>
        <span v-if="activeSession.lastActiveTime">最近 {{ formatTime(activeSession.lastActiveTime) }}</span>
        <span>知识库 {{ knowledgeLabel(activeSession.knowledgeId) }}</span>
        <span>已加载 {{ turns.length }} / {{ historyTotal }}</span>
        <a-button size="small" type="link" :loading="historyLoading" :disabled="!canRefreshHistory" @click="handleRefreshHistory">刷新最新</a-button>
      </div>
      </div>
      <div v-if="activeSession && !sessionSettingsOpen" class="session-summary">
        <strong>{{ activeSession.title || '当前会话' }}</strong> · {{ activeSession.turnCount }} 轮
        <a-button size="small" type="link" :loading="historyLoading" :disabled="!canRefreshHistory" @click="handleRefreshHistory">刷新最新</a-button>
      </div>

      <!-- 知识库 / 教材Agent 变更后不静默改旧会话，只提示显式新建 -->
      <a-alert v-if="sessionWarning" class="session-warning" type="warning" :message="sessionWarning" show-icon>
        <template #description>
          <div class="warning-body">
            <div>旧会话的绑定与历史都保持不变，随时可从「历史会话」列表切回；继续对话请显式新建会话。</div>
            <div class="warning-actions">
              <a-button size="small" type="primary" :disabled="!canCreateSession" :loading="sessionBusy" @click="handleCreateSession">
                用当前配置新建会话
              </a-button>
              <a-button v-if="canRestoreSessionBinding" size="small" :disabled="pendingBusy" @click="handleResetToSessionBinding">
                切回会话绑定的知识库
              </a-button>
            </div>
          </div>
        </template>
      </a-alert>

      <a-alert v-if="sessionError" class="session-error" type="error" :message="sessionError" show-icon closable @close="sessionError = ''" />
    </div>

    <!-- 历史会话列表：分页，只显示当前教材Agent + 当前业务用户 -->
    <div v-if="sessionListVisible" class="session-list">
      <div class="session-list-head">
        <span class="session-list-title">历史会话</span>
        <span class="session-list-tip">仅显示当前教材Agent下、业务用户 {{ userId || '-' }} 的会话</span>
        <a-button size="small" type="link" :disabled="pendingBusy || sessionListLoading" @click="handleRefreshSessionListClick">刷新列表</a-button>
      </div>
      <div v-if="sessionListLoading" class="session-list-loading">加载中…</div>
      <a-empty v-else-if="sessionRecords.length === 0" :description="sessionListEmptyText" />
      <template v-else>
        <div v-for="record in sessionRecords" :key="record.sessionId" class="session-item" :class="{ 'is-active': isActiveSession(record) }">
          <div class="session-item-main">
            <div class="session-item-title">
              <span class="session-item-name">{{ record.title || '未命名会话' }}</span>
              <a-tag v-if="isActiveSession(record)" color="blue">当前</a-tag>
            </div>
            <div class="session-item-meta">
              <span>{{ record.turnCount }} 轮</span>
              <span v-if="record.lastActiveTime">最近 {{ formatTime(record.lastActiveTime) }}</span>
              <span>知识库 {{ knowledgeLabel(record.knowledgeId) }}</span>
            </div>
            <div class="session-item-id">{{ record.sessionId }}</div>
          </div>
          <div class="session-item-actions">
            <a-button size="small" type="link" :disabled="pendingBusy" @click="restoreSessionRecord(record)">恢复</a-button>
            <a-button size="small" type="link" danger :disabled="pendingBusy" @click="handleDeleteSession(record)">删除</a-button>
          </div>
        </div>
      </template>
      <a-pagination
        v-if="sessionTotal > SESSION_LIST_PAGE_SIZE"
        class="session-pagination"
        size="small"
        :current="sessionPageNo"
        :page-size="SESSION_LIST_PAGE_SIZE"
        :total="sessionTotal"
        :show-size-changer="false"
        :disabled="pendingBusy"
        @change="handleSessionPageChange"
      />
    </div>

    <!-- 消息区：多轮对话，按轮次升序，可向前加载更早的消息 -->
    <div ref="scrollRef" class="debug-messages">
      <div v-if="historyHasMore" class="load-earlier">
        <a-button size="small" type="link" :loading="earlierLoading" :disabled="!canLoadEarlier" @click="loadEarlierTurns">加载更早消息</a-button>
      </div>
      <div v-if="turns.length === 0" class="conversation-empty">
        <svg aria-hidden="true" width="52" height="52" viewBox="0 0 52 52" fill="none">
          <rect x="1" y="1" width="50" height="50" rx="14" fill="#eff5ff" />
          <path d="M10 14c6-1 11 0 16 4 5-4 10-5 16-4v23c-6-1-11 0-16 3-5-3-10-4-16-3V14Z" fill="white" stroke="#42659a" stroke-width="1.8" stroke-linejoin="round" />
          <path d="M26 18v21m-11-18 6 2m-6 4 6 2m10-6 6-2m-6 8 6-2" stroke="#7498c8" stroke-width="1.8" stroke-linecap="round" />
        </svg>
        <h3>{{ activeSession ? '向教材提问' : '开始教材问答' }}</h3>
        <p>{{ emptyDescription }}</p>
      </div>

      <div v-for="turn in turns" :key="turn.rowKey" class="debug-turn">
        <div class="turn-head">
          <span class="turn-index">第 {{ turn.turnIndex ?? '-' }} 轮</span>
          <a-tag v-if="turn.status === 'generating'" color="processing">生成中</a-tag>
          <a-tag v-else-if="turn.status === 'completed'" color="green">已完成</a-tag>
          <a-tag v-else color="red">失败</a-tag>
          <a-tag v-if="turn.persisted === 'saved'" color="blue">已保存</a-tag>
          <a-tag v-else-if="turn.persisted === 'failed'" color="orange">未保存</a-tag>
          <a-tag v-if="turn.replayed" color="purple">幂等重放</a-tag>
          <span v-if="turn.createTime" class="turn-time">{{ formatTime(turn.createTime) }}</span>
          <span v-if="turn.status === 'generating' && !turn.streaming" class="turn-hint">
            服务端仍标记为生成中（多为上次中断），可点「刷新最新」查看最新状态
          </span>
        </div>

        <!-- 提问 -->
        <div class="turn-question">
          <div class="turn-role">我</div>
          <div class="turn-bubble">{{ turn.question || '仅使用提示词变量' }}</div>
        </div>

        <!-- 意图分类：仅作路由提示，原始对象展示 -->
        <details v-if="turn.intent" class="turn-meta"><summary>意图分类</summary>
          <a-descriptions size="small" :column="2" bordered>
            <a-descriptions-item label="意图">
              <a-tag :color="intentColor(turn.intent)">{{ intentText(turn.intent) }}</a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="分类说明">{{ turn.intent?.reason || '-' }}</a-descriptions-item>
            <a-descriptions-item label="依赖上下文" :span="2">
              {{ turn.intent?.contextDependent === true ? '是' : turn.intent?.contextDependent === false ? '否' : '未知' }}
              （仅记录，暂不参与处理）
            </a-descriptions-item>
            <a-descriptions-item label="分类作用" :span="2">
              {{ turn.intent?.status === 'failed' ? '分类失败，本轮不附加路由提示，继续回答' : '仅作路由提示，实际检索由模型自行决定' }}
            </a-descriptions-item>
          </a-descriptions>
        </details>

        <!-- 工具调用轨迹 -->
        <div v-if="turn.tools.length > 0" class="turn-tools">
          <details><summary class="tools-title">
            作业过程（{{ turn.tools.length }} 步）
            <span class="tools-tip">模型自主选择的检索步骤</span>
          </summary>
          <div v-for="(tool, tIndex) in turn.tools" :key="`${turn.rowKey}-tool-${tIndex}`" class="tool-block">
            <div class="tool-item">
              <span class="tool-step-number">步骤 {{ tIndex + 1 }}</span>
              <span class="tool-action">{{ tool.step?.action || tool.toolName }}</span>
              <a-tag color="geekblue">{{ tool.toolName }}</a-tag>
              <a-tag v-if="tool.step?.mode" color="cyan">{{ toolModeLabel(tool.step.mode) }}</a-tag>
            </div>
            <div class="tool-row">
              <span class="tool-row-label">输入 / 做了什么</span>
              <span class="tool-args">{{ formatArgs(tool.arguments) }}</span>
            </div>
            <div class="tool-row">
              <span class="tool-row-label">本步结果</span>
              <span class="tool-result">{{ toolSummary(tool) }}</span>
            </div>
            <div v-if="tool.step?.entities?.length" class="tool-row">
              <span class="tool-row-label">图谱实体</span>
              <div class="tool-entities">
                <a-tag v-for="(entity, entityIndex) in tool.step.entities" :key="entityIndex" color="purple">{{ entity }}</a-tag>
              </div>
            </div>
            <div v-if="tool.step?.relations?.length" class="tool-row">
              <span class="tool-row-label">图谱关系</span>
              <ul class="tool-evidence-list">
                <li v-for="(relation, relationIndex) in tool.step.relations" :key="relationIndex">{{ relation }}</li>
              </ul>
            </div>
            <div v-if="tool.step?.sections?.length" class="tool-row">
              <span class="tool-row-label">定位章节</span>
              <ul class="tool-evidence-list">
                <li v-for="(section, sectionIndex) in tool.step.sections" :key="sectionIndex">{{ section }}</li>
              </ul>
            </div>

            <!-- 检索类工具：列出分片标识，点开才拉正文 -->
            <div v-if="tool.hits && tool.hits.length > 0" class="tool-hits">
              <a-collapse :bordered="false" size="small" @change="(keys) => handleHitExpand(tool.hits || [], keys)">
                <a-collapse-panel v-for="hit in tool.hits" :key="hit.uiKey">
                  <template #header>
                    <div class="citation-header">
                      <a-tag color="blue">{{ formatScore(hit.score) }}</a-tag>
                      <span class="citation-title">{{ hit.titlePath || hit.chunkId }}</span>
                    </div>
                  </template>
                  <div class="citation-meta">
                    <span>分片：{{ hit.chunkId }}</span>
                    <span>章节：{{ hit.sectionId }}</span>
                    <span v-if="hit.importId">导入版本（importId）：{{ hit.importId }}</span>
                    <span v-if="hit.lessonRecordId">课时快照（lessonRecordId）：{{ hit.lessonRecordId }}</span>
                    <span v-if="hit.textbookId">教材（textbookId）：{{ hit.textbookId }}</span>
                    <span v-if="hit.unitId">单元（unitId）：{{ hit.unitId }}</span>
                    <span v-if="hit.lessonId">课时：{{ hit.lessonId }}</span>
                    <span v-if="hit.ref">标题引用（ref）：{{ hit.ref }}</span>
                  </div>
                  <div v-if="hit.loading" class="citation-content">加载中…</div>
                  <a-alert v-else-if="hit.error" type="error" :message="hit.error" show-icon />
                  <template v-else-if="hit.detail">
                    <div class="citation-meta">
                      <span v-if="hit.detail.filename">文件：{{ hit.detail.filename }}</span>
                      <span v-if="!hit.importId && hit.detail.importId">导入版本（importId）：{{ hit.detail.importId }}</span>
                      <span v-if="!hit.lessonRecordId && hit.detail.lessonRecordId">课时快照（lessonRecordId）：{{ hit.detail.lessonRecordId }}</span>
                      <span v-if="!hit.textbookId && hit.detail.textbookId">教材（textbookId）：{{ hit.detail.textbookId }}</span>
                      <span v-if="!hit.unitId && hit.detail.unitId">单元（unitId）：{{ hit.detail.unitId }}</span>
                      <span v-if="!hit.ref && hit.detail.ref">标题引用（ref）：{{ hit.detail.ref }}</span>
                      <span v-if="hit.detail.startOffset != null && hit.detail.endOffset != null">
                        章节正文范围：[{{ hit.detail.startOffset }}, {{ hit.detail.endOffset }})
                      </span>
                    </div>
                    <div class="citation-content">{{ hit.detail.content }}</div>
                    <div class="source-refs">
                      <div class="source-refs-title">原块来源（sourceRefs，块内 UTF-16 范围）</div>
                      <div v-for="(source, sourceIndex) in hit.detail.sourceRefs || []" :key="sourceIndex" class="source-ref">
                        <div class="citation-meta">
                          <span>blockId：{{ source.blockId }}</span>
                          <span>type：{{ source.type || '未返回' }}</span>
                          <span>ref：{{ source.ref || '无外部引用' }}</span>
                          <span>块内范围：[{{ source.startOffset }}, {{ source.endOffset }})</span>
                        </div>
                        <div v-if="source.text != null" class="citation-content source-ref-text">
                          <span>{{ sourceTextParts(source).before }}</span
                          ><mark v-if="sourceTextParts(source).match">{{ sourceTextParts(source).match }}</mark
                          ><span>{{ sourceTextParts(source).after }}</span>
                        </div>
                        <div v-else class="citation-content hint">未返回原块 text，仅展示来源标识与范围。</div>
                      </div>
                      <div v-if="!hit.detail.sourceRefs?.length" class="citation-content hint">
                        暂无原块来源（旧版本可能未保存 sourceRefs），仍可查看分片正文。
                      </div>
                    </div>
                  </template>
                  <div v-else class="citation-content hint">展开后加载分片正文</div>
                </a-collapse-panel>
              </a-collapse>
            </div>
          </div>
          </details>
        </div>

        <!-- 回答：失败时错误与已生成的部分正文同时展示 -->
        <div class="turn-answer">
          <div class="turn-role">教材助手</div>
          <a-alert v-if="turn.error" class="turn-error" type="error" show-icon :message="turn.error" :description="errorDescription(turn)">
            <template v-if="turn.errorCode === TEXTBOOK_ERROR_CODES.KNOWLEDGE_CHANGED" #action>
              <a-button size="small" :disabled="!canCreateSession" @click="handleCreateSession">新建会话</a-button>
            </template>
          </a-alert>
          <a-alert
            v-else-if="turn.persisted === 'failed'"
            class="turn-error"
            type="warning"
            show-icon
            message="回答尚未保存（persist=failed）"
            description="回答尚未保存，刷新后可能只看到问题或失败状态。"
          />
          <div v-if="turn.answer" class="turn-bubble answer-bubble">
            <MarkdownViewer :value="turn.answer" /><span v-if="turn.streaming" class="stream-caret">▍</span>
          </div>
          <div v-else-if="turn.streaming" class="turn-bubble answer-bubble">思考中…<span class="stream-caret">▍</span></div>
          <div v-if="answerCitations[turn.rowKey].length > 0" class="answer-citations">
            <div class="answer-citations-title">参考来源 / 溯源信息</div>
            <a-collapse :bordered="false" size="small">
              <a-collapse-panel key="citations" :header="`本轮回答溯源（${answerCitations[turn.rowKey].length} 条）`">
                <a-collapse :bordered="false" size="small" @change="(keys) => handleHitExpand(answerCitations[turn.rowKey], keys)">
                  <a-collapse-panel v-for="hit in answerCitations[turn.rowKey]" :key="hit.uiKey">
                    <template #header>
                      <div class="citation-header">
                        <a-tag color="blue">{{ formatScore(hit.score) }}</a-tag>
                        <span class="citation-title">{{ hit.titlePath || hit.chunkId }}</span>
                      </div>
                    </template>
                    <div class="citation-meta">
                      <span>分片：{{ hit.chunkId }}</span>
                      <span>章节：{{ hit.sectionId }}</span>
                      <span v-if="hit.importId">导入版本（importId）：{{ hit.importId }}</span>
                      <span v-if="hit.lessonRecordId">课时快照（lessonRecordId）：{{ hit.lessonRecordId }}</span>
                      <span v-if="hit.textbookId">教材（textbookId）：{{ hit.textbookId }}</span>
                      <span v-if="hit.unitId">单元（unitId）：{{ hit.unitId }}</span>
                      <span v-if="hit.lessonId">课时：{{ hit.lessonId }}</span>
                      <span v-if="hit.ref">标题引用（ref）：{{ hit.ref }}</span>
                    </div>
                    <div v-if="hit.loading" class="citation-content">加载中…</div>
                    <a-alert v-else-if="hit.error" type="error" :message="hit.error" show-icon />
                    <template v-else-if="hit.detail">
                      <div class="citation-meta">
                        <span v-if="hit.detail.filename">文件：{{ hit.detail.filename }}</span>
                        <span v-if="!hit.importId && hit.detail.importId">导入版本（importId）：{{ hit.detail.importId }}</span>
                        <span v-if="!hit.lessonRecordId && hit.detail.lessonRecordId"
                          >课时快照（lessonRecordId）：{{ hit.detail.lessonRecordId }}</span
                        >
                        <span v-if="!hit.textbookId && hit.detail.textbookId">教材（textbookId）：{{ hit.detail.textbookId }}</span>
                        <span v-if="!hit.unitId && hit.detail.unitId">单元（unitId）：{{ hit.detail.unitId }}</span>
                        <span v-if="!hit.ref && hit.detail.ref">标题引用（ref）：{{ hit.detail.ref }}</span>
                        <span v-if="hit.detail.startOffset != null && hit.detail.endOffset != null">
                          章节正文范围：[{{ hit.detail.startOffset }}, {{ hit.detail.endOffset }})
                        </span>
                      </div>
                      <div class="citation-content">{{ hit.detail.content }}</div>
                      <div class="source-refs">
                        <div class="source-refs-title">原块来源（sourceRefs，块内 UTF-16 范围）</div>
                        <div v-for="(source, sourceIndex) in hit.detail.sourceRefs || []" :key="sourceIndex" class="source-ref">
                          <div class="citation-meta">
                            <span>blockId：{{ source.blockId }}</span>
                            <span>type：{{ source.type || '未返回' }}</span>
                            <span>ref：{{ source.ref || '无外部引用' }}</span>
                            <span>块内范围：[{{ source.startOffset }}, {{ source.endOffset }})</span>
                          </div>
                          <div v-if="source.text != null" class="citation-content source-ref-text">
                            <span>{{ sourceTextParts(source).before }}</span
                            ><mark v-if="sourceTextParts(source).match">{{ sourceTextParts(source).match }}</mark
                            ><span>{{ sourceTextParts(source).after }}</span>
                          </div>
                          <div v-else class="citation-content hint">未返回原块 text，仅展示来源标识与范围。</div>
                        </div>
                        <div v-if="!hit.detail.sourceRefs?.length" class="citation-content hint">
                          暂无原块来源（旧版本可能未保存 sourceRefs），仍可查看分片正文。
                        </div>
                      </div>
                    </template>
                    <div v-else class="citation-content hint">展开后加载分片正文</div>
                  </a-collapse-panel>
                </a-collapse>
              </a-collapse-panel>
            </a-collapse>
          </div>
          <div v-else-if="turn.status !== 'generating'" class="answer-citations-empty">本轮回答未命中可展开的教材分片来源</div>
          <div v-if="turn.retryable && !pendingBusy" class="turn-actions">
            <a-button size="small" @click="handleRetryTurn(turn)">重试本次提问（复用同一 requestId）</a-button>
          </div>
        </div>
      </div>
    </div>

    <!-- 输入区：固定在底部 -->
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
          :disabled="identityLocked"
          @dropdown-visible-change="handleKnowledgeDropdownVisible"
          @change="handleKnowledgeChange"
        />
        <span v-if="!selectedKnowledgeId" class="warn">（请选择教材知识库后再调试）</span>
        <span v-else-if="selectedKnowledgeNotTextbook" class="warn">（该知识库不是教材知识库类型）</span>
      </div>
      <div class="input-tip-sub">仅用于本次调试，不修改 Agent 配置。切换知识库或 Agent 后，请新建会话。</div>
      <details class="prompt-vars input-tip-sub">
        <summary>提示词变量 · {{ hasVariables ? '已填写' : '选填' }}</summary>
        <a-radio-group v-model:value="variableMode" size="small" :disabled="pendingBusy" aria-label="变量输入方式">
          <a-radio-button value="form">表单</a-radio-button>
          <a-radio-button value="json">JSON</a-radio-button>
        </a-radio-group>
        <span> 仅发送当前模式的内容，清空后不传。</span>
        <div v-if="variableMode === 'form'" class="variable-fields">
          <div v-if="!variableNames.length">在应用提示词中添加 ${kp_list} 等变量，再保存配置。</div>
          <div v-else>直接粘贴多行原文，无需转义。修改提示词后请先保存配置。</div>
          <label v-for="name in variableNames" :key="name">
            {{ name }}
            <a-textarea
              :aria-label="name"
              :value="formValues.get(name) || ''"
              :rows="3"
              :disabled="pendingBusy"
              allow-clear
              placeholder="粘贴变量原文"
              @update:value="formValues.set(name, $event)"
            />
          </label>
        </div>
        <template v-else>
        <div>只填 biz_params 的 JSON 对象。</div>
        <a-textarea
          v-model:value="variableDraft"
          aria-label="提示词变量 JSON"
          :rows="3"
          allow-clear
          :disabled="pendingBusy"
          placeholder='{"kp_list": ["函数", "极限"]}'
        />
        </template>
      </details>
      <div class="input-row">
        <a-textarea
          v-model:value="draft"
          :rows="2"
          :placeholder="hasVariables ? '已提供提示词变量，问题可留空' : '输入问题，Enter 发送，Shift+Enter 换行'"
          :disabled="!sessionReady || pendingBusy"
          @press-enter="handleEnter"
        />
        <div class="input-actions">
          <a-button v-if="turns.length > 0" size="small" :disabled="pendingBusy" @click="handleClearView">清空显示</a-button>
          <a-button type="primary" :loading="streaming" :disabled="!canAsk" @click="handleAsk">{{ streaming ? '回答中' : '发送' }}</a-button>
        </div>
      </div>
      <div v-if="!sessionReady" class="input-block-tip">{{ sendBlockReason }}</div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import { Modal } from 'ant-design-vue';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { buildUUID } from '/@/utils/uuid';
  import { MarkdownViewer } from '/@/components/Markdown';
  import {
    TEXTBOOK_ERROR_CODES,
    TEXTBOOK_KNOWLEDGE_TYPE,
    isTextbookApiError,
    queryKnowledgeBathById,
    queryKnowledgeList,
    textbookChat,
    textbookChunkDetail,
    textbookSessionDelete,
    textbookSessionHistory,
    textbookSessionList,
    textbookSessionOpen,
  } from '../AiTextbook.api';
  import type { SourceRef, TextbookChunkDetail, TextbookHit, TextbookHistoryPage, TextbookSessionView, TextbookToolEvent } from '../AiTextbook.api';

  /** detail/loading/error 是展开状态，不写回业务数据。 */
  interface DebugHit extends TextbookHit {
    /** 折叠面板稳定 key：轮次 + 工具或最终来源 + 分片下标 */
    uiKey: string;
    detail: TextbookChunkDetail | null;
    loading: boolean;
    error: string;
  }

  /** 一次工具调用，字段与后端 SSE tool 事件一致。 */
  interface DebugTool extends TextbookToolEvent {
    hits?: DebugHit[];
  }

  /** 一轮问答的完整调试信息。 */
  interface DebugTurn {
    /** v-for key：本地轮次用 requestId，历史轮次用 turnId，不使用下标 */
    rowKey: string;
    turnId: string;
    turnIndex: number | null;
    /** 该轮所属会话，重试时用它校验仍是原会话 */
    sessionId: string;
    question: string;
    answer: string;
    status: 'generating' | 'completed' | 'failed';
    error: string;
    errorCode: number | null;
    intent: any;
    tools: DebugTool[];
    citations: DebugHit[] | null;
    /** 服务端终态或历史查询确认的保存状态 */
    persisted: 'unknown' | 'saved' | 'failed';
    replayed: boolean;
    streaming: boolean;
    /** 网络层失败、服务端未给出事件时可复用同一 requestId 重试 */
    retryable: boolean;
    /** 是否收到过 done：没收到就不能算成功 */
    doneReceived: boolean;
    requestId: string;
    /** 重试必须复用原请求的变量，而不是当前编辑框里的值。 */
    bizParams?: Record<string, unknown>;
    createTime: string;
  }

  /** 响应同时核对请求代数、业务用户和应用，拒绝迟到回写。 */
  interface RequestScope {
    epoch: number;
    userId: string;
    appId: string;
  }

  const props = withDefaults(defineProps<{ appId?: string; knowledgeId?: string; prompt?: string }>(), {
    prompt: '',
    appId: '',
    knowledgeId: '',
  });

  const route = useRoute();
  const router = useRouter();
  const { createMessage } = useMessage();

  /** 历史消息每页轮次，接口上限 100。 */
  const HISTORY_PAGE_SIZE = 20;
  /** 历史会话列表每页条数。 */
  const SESSION_LIST_PAGE_SIZE = 5;
  /** 距底部多少像素内才跟随流式输出滚动，避免打断回看。 */
  const NEAR_BOTTOM_PX = 80;
  /** 存原始报文用于非 SSE 兜底解析的上限，避免整段正文常驻内存。 */
  const RAW_BODY_LIMIT = 4000;
  /** URL 只存非秘密上下文；sessionStorage 按 appId 分区，历史仍从服务端恢复。 */
  const RESTORE_QUERY_KEYS = { userId: 'textbookUserId', sessionId: 'textbookSessionId', knowledgeId: 'textbookKnowledgeId' };
  const RESTORE_QUERY_KEY_LIST = Object.values(RESTORE_QUERY_KEYS);
  const RESTORE_STORAGE_KEY = 'jeecg-textbook-debug-context';

  // ==================== 会话身份 ====================

  /** 免登录调试的业务归属标识：用户手填，不使用 Jeecg 登录 ID。 */
  const userId = ref('');
  /** 会话 ID 输入：留空由服务端生成，也可自定义 */
  const sessionIdInput = ref('');
  const activeSession = ref<TextbookSessionView | null>(null);
  const sessionSettingsOpen = ref(false);
  watch(() => activeSession.value?.sessionId, () => { sessionSettingsOpen.value = false; });
  /** 会话级异步操作（恢复 / 新建 / 删除当前会话）进行中 */
  const sessionBusy = ref(false);
  /** 面板级错误（恢复 / 新建 / 列表 / 删除失败） */
  const sessionError = ref('');

  // ==================== 问答与历史 ====================

  const draft = ref('');
  const variableMode = ref<'form' | 'json'>('form');
  const formValues = reactive(new Map<string, string>());
  // 与 TextbookPromptBuilder 的占位符语法一致，重复变量只填写一次。
  const variableNames = computed(() => [...new Set(Array.from((props.prompt || '').matchAll(/\$\{([\p{L}_][\p{L}0-9_]*)\}/gu), (m) => m[1]))]);
  const filledNames = computed(() => variableNames.value.filter((name) => formValues.get(name)));
  const variableDraft = ref('');
  const variables = computed<{ params?: Record<string, unknown>; error?: string }>(() => {
    if (variableMode.value === 'form') {
      return { params: Object.fromEntries(filledNames.value.map((name) => [name, formValues.get(name)])) };
    }
    if (!variableDraft.value.trim()) return {};
    try {
      const parsed = JSON.parse(variableDraft.value);
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        return { error: '提示词变量应为 JSON 对象，例如 {"kp_list":["函数"]}' };
      }
      return { params: parsed };
    } catch {
      return { error: '提示词变量不是有效的 JSON，请检查双引号和逗号' };
    }
  });
  const hasVariables = computed(() => Object.keys(variables.value.params ?? {}).length > 0);
  watch([() => props.appId, () => activeSession.value?.sessionId], ([appId], [previousAppId, previousSessionId]) => {
    if (previousSessionId || appId !== previousAppId) {
      variableDraft.value = '';
      formValues.clear();
    }
  });
  const turns = ref<DebugTurn[]>([]);
  const answerCitations = computed(() => Object.fromEntries(turns.value.map((turn) => [turn.rowKey, collectTurnCitations(turn)])));
  /** 正在接收回答流：流中禁止切换会话、删除、切知识库 */
  const streaming = ref(false);
  const historyTotal = ref(0);
  const historyHasMore = ref(false);
  const historyNextBeforeTurnIndex = ref<number | null>(null);
  const historyLoading = ref(false);
  const earlierLoading = ref(false);

  // ==================== 历史会话列表 ====================

  const sessionListVisible = ref(false);
  const sessionListLoading = ref(false);
  const sessionRecords = ref<TextbookSessionView[]>([]);
  const sessionTotal = ref(0);
  const sessionPageNo = ref(1);

  // ==================== 知识库下拉 ====================

  const selectedKnowledgeId = ref('');
  const knowledgeOptions = ref<Array<{ label: string; value: string; type?: string }>>([]);
  const knowledgeLoading = ref(false);

  // ==================== 上下文代数与流释放 ====================

  /** 每次会话操作或身份变更递增，旧请求不得覆盖新状态。 */
  const contextEpoch = ref(0);
  /** 当前正在读的流 reader，放弃本轮或卸载时必须释放 */
  const activeReader = ref<any>(null);
  const scrollRef = ref<HTMLElement | null>(null);
  let disposed = false;
  let knowledgeRequest = 0;

  const knowledgeSelectOptions = computed(() => knowledgeOptions.value.map((item) => ({ label: item.label, value: item.value })));
  const selectedKnowledgeOption = computed(() => knowledgeOptions.value.find((item) => item.value === selectedKnowledgeId.value));

  /** 历史遗留知识库可能没有教材类型，选中时提示而不是直接不可用 */
  const selectedKnowledgeNotTextbook = computed(
    () => !!selectedKnowledgeOption.value?.type && selectedKnowledgeOption.value.type !== TEXTBOOK_KNOWLEDGE_TYPE
  );

  /** 配置变化只提示显式新建，旧会话及其绑定保持原样。 */
  const sessionWarning = computed(() => {
    const session = activeSession.value;
    if (!session) return '';
    if (session.appId !== props.appId) return '教材Agent已变更，请使用新的会话 ID';
    if (session.userId !== userId.value.trim()) return '业务用户ID已变更，请使用新的会话 ID';
    if (selectedKnowledgeId.value && session.knowledgeId !== selectedKnowledgeId.value) return '知识库已变更，请使用新的会话 ID';
    return '';
  });

  const sessionReady = computed(() => !!activeSession.value && !sessionWarning.value);
  /** 身份输入：会话操作或流进行中一律锁住，避免请求参数与界面值错位 */
  const identityLocked = computed(() => pendingBusy.value);
  /** 任何在途请求都禁止再次发起会改面板的操作 */
  const pendingBusy = computed(
    () => streaming.value || sessionBusy.value || historyLoading.value || earlierLoading.value || sessionListLoading.value
  );
  const canOpenSession = computed(() => !identityLocked.value && !!userId.value.trim() && !!props.appId);
  const canCreateSession = computed(() => canOpenSession.value && !!(selectedKnowledgeId.value || firstKnowledgeId(props.knowledgeId)));
  const canLoadSessionList = computed(() => !!userId.value.trim() && !pendingBusy.value);
  const ownsActiveSession = computed(() => activeSession.value?.appId === props.appId && activeSession.value?.userId === userId.value.trim());
  const canRefreshHistory = computed(() => ownsActiveSession.value && !pendingBusy.value);
  const canLoadEarlier = computed(() => canRefreshHistory.value && historyHasMore.value);
  const canAsk = computed(() => (!!draft.value.trim() || hasVariables.value) && sessionReady.value && !pendingBusy.value);
  /** 知识库被手动切走时，提供一键切回会话绑定知识库的入口 */
  const canRestoreSessionBinding = computed(
    () => !!activeSession.value && activeSession.value.appId === props.appId && activeSession.value.knowledgeId !== selectedKnowledgeId.value
  );

  const sendBlockReason = computed(() => {
    if (!userId.value.trim()) return '请先填写业务用户ID：当前为免登录调试，该值只作为会话归属标识。';
    if (!activeSession.value) return '请先恢复或新建会话，问答才会写入服务端历史。';
    if (sessionWarning.value) return `${sessionWarning.value}：旧会话保持不动，请显式新建会话后再提问。`;
    if (!selectedKnowledgeId.value) return '请先选择教材知识库。';
    return '';
  });

  const emptyDescription = computed(() => {
    if (!userId.value.trim()) return '填写业务用户ID 后，恢复已有会话或新建会话，即可开始多轮调试';
    if (!activeSession.value) return '从历史会话列表恢复，或新建会话后开始提问';
    return '输入问题开始调试；历史保存在服务端，刷新页面可按 URL 上的会话 ID 恢复';
  });

  const sessionListEmptyText = computed(() => (userId.value.trim() ? '当前教材Agent下还没有该业务用户的会话' : '填写业务用户ID 后查看历史会话'));

  /** 截断时间展示，只保留到分钟 */
  function formatTime(value: any) {
    const text = asText(value);
    return text ? text.replace('T', ' ').slice(0, 16) : '';
  }

  /** query / 响应字段可能是数组或数字，统一取字符串 */
  function asText(value: any): string {
    if (Array.isArray(value)) return value.length > 0 ? String(value[0]) : '';
    return value === null || value === undefined ? '' : String(value);
  }

  /** 逗号分隔的 ID 串拆成数组 */
  function splitIds(ids: any): string[] {
    return asText(ids)
      .split(',')
      .map((item) => item.trim())
      .filter(Boolean);
  }

  function uniqueIds(ids: string[]): string[] {
    return Array.from(new Set(ids.filter(Boolean)));
  }

  function firstKnowledgeId(ids: string) {
    return splitIds(ids)[0] || '';
  }

  function readErrorMessage(error: any, fallback: string) {
    const message = error?.message;
    return typeof message === 'string' && message ? message : fallback;
  }

  function readErrorCode(error: any): number | null {
    return isTextbookApiError(error) ? error.code : null;
  }

  function bumpContextEpoch() {
    contextEpoch.value += 1;
    return contextEpoch.value;
  }

  function isCurrentEpoch(epoch: number) {
    return !disposed && epoch === contextEpoch.value;
  }

  function knowledgeLabel(id: string) {
    return knowledgeOptions.value.find((item) => item.value === id)?.label || id || '-';
  }

  function isActiveSession(record: TextbookSessionView) {
    return activeSession.value?.sessionId === record.sessionId && activeSession.value?.userId === record.userId;
  }

  // ==================== 请求身份快照 ====================

  /** 取当前身份快照，不改变忙碌状态，适合刷新类请求 */
  function currentScope(): RequestScope {
    return { epoch: contextEpoch.value, userId: userId.value.trim(), appId: props.appId };
  }

  /** 在首个 await 前占用互斥状态，恢复、创建、删除和分页共用。 */
  function beginSessionRequest(): RequestScope | null {
    if (disposed || pendingBusy.value) return null;
    if (!userId.value.trim() || !props.appId) return null;
    const scope = currentScope();
    // 单调 +1 后，之前所有在途结果都失效
    scope.epoch = bumpContextEpoch();
    sessionBusy.value = true;
    return scope;
  }

  /** 归还忙碌标记：只有仍属于自己那一代才归还，避免旧的 finally 把新请求的状态清掉 */
  function endSessionRequest(scope: RequestScope) {
    if (isCurrentEpoch(scope.epoch)) {
      sessionBusy.value = false;
    }
  }

  /** 结果是否属于当前面板：代数、业务用户、教材Agent 三者都一致才算 */
  function isScopeAlive(scope: RequestScope) {
    return isCurrentEpoch(scope.epoch) && scope.userId === userId.value.trim() && scope.appId === props.appId;
  }

  /** 上下文失效时主动清状态；旧 finally 不能归还后来请求的锁。 */
  function invalidateInFlight() {
    bumpContextEpoch();
    releaseActiveReader();
    streaming.value = false;
    sessionBusy.value = false;
    sessionListLoading.value = false;
    historyLoading.value = false;
    earlierLoading.value = false;
  }

  // ==================== 知识库下拉 ====================

  /** 查询教材库，并补充配置中或历史会话绑定的未分类知识库。 */
  async function refreshKnowledgeOptions() {
    if (disposed || !props.appId) return;
    const appId = props.appId;
    const request = ++knowledgeRequest;
    const isCurrent = () => !disposed && appId === props.appId && request === knowledgeRequest;
    knowledgeLoading.value = true;
    try {
      const res: any = await queryKnowledgeList({ pageNo: 1, pageSize: 100, type: TEXTBOOK_KNOWLEDGE_TYPE, column: 'createTime', order: 'desc' });
      if (!isCurrent()) return;
      const records: any[] = res?.success ? res.result?.records || [] : [];
      knowledgeOptions.value = records.map((item) => ({ label: item.name, value: item.id, type: item.type }));
    } catch (error) {
      // 列表加载失败时保留已有选项，仍可用会话里记录的 knowledgeId 调试
    } finally {
      if (isCurrent()) knowledgeLoading.value = false;
    }
    if (!isCurrent()) return;
    await ensureKnowledgeOptions([...splitIds(props.knowledgeId), activeSession.value?.knowledgeId || '', selectedKnowledgeId.value]);
    if (isCurrent() && !selectedKnowledgeId.value && !activeSession.value) {
      selectedKnowledgeId.value = firstKnowledgeId(props.knowledgeId);
    }
  }

  /** 把不在教材知识库列表里的 ID 补进下拉框，名称查询失败时保留 ID 占位 */
  async function ensureKnowledgeOptions(ids: string[]) {
    if (disposed) return;
    const appId = props.appId;
    const request = knowledgeRequest;
    const missingIds = uniqueIds(ids).filter((id) => !knowledgeOptions.value.some((option) => option.value === id));
    if (missingIds.length === 0) return;
    const fallbackOptions = missingIds.map((id) => ({ label: `${id}（未分类为教材知识库）`, value: id, type: undefined as string | undefined }));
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
    } catch (error) {
      // 名称查询失败不影响选择
    }
    if (disposed || props.appId !== appId || request !== knowledgeRequest) return;
    knowledgeOptions.value = [
      ...fallbackOptions.filter((option) => !knowledgeOptions.value.some((existing) => existing.value === option.value)),
      ...knowledgeOptions.value,
    ];
  }

  function handleKnowledgeDropdownVisible(open: boolean) {
    if (open && !identityLocked.value) {
      refreshKnowledgeOptions();
    }
  }

  /** 仅记录选择，不改变旧会话绑定。 */
  function handleKnowledgeChange() {
    syncRestoreContext();
  }

  // ==================== 刷新恢复上下文 ====================

  /** 读取刷新恢复上下文：先看 URL query，再退回本标签页 sessionStorage */
  function readRestoreContext() {
    const fromQuery = {
      userId: asText(route.query[RESTORE_QUERY_KEYS.userId]),
      sessionId: asText(route.query[RESTORE_QUERY_KEYS.sessionId]),
      knowledgeId: asText(route.query[RESTORE_QUERY_KEYS.knowledgeId]),
    };
    if (fromQuery.userId) return fromQuery;
    try {
      const raw = window.sessionStorage.getItem(RESTORE_STORAGE_KEY);
      const stored = raw ? JSON.parse(raw) : null;
      const scoped = stored && props.appId ? stored[props.appId] : null;
      if (scoped?.userId) {
        return { userId: asText(scoped.userId), sessionId: asText(scoped.sessionId), knowledgeId: asText(scoped.knowledgeId) };
      }
    } catch (error) {
      // 隐私模式或历史数据损坏时忽略，退回空上下文
    }
    return { userId: '', sessionId: '', knowledgeId: '' };
  }

  function saveRestoreContext(context: { userId: string; sessionId: string; knowledgeId: string }) {
    if (!props.appId) return;
    try {
      const raw = window.sessionStorage.getItem(RESTORE_STORAGE_KEY);
      const stored = raw ? JSON.parse(raw) || {} : {};
      stored[props.appId] = context;
      window.sessionStorage.setItem(RESTORE_STORAGE_KEY, JSON.stringify(stored));
    } catch (error) {
      // sessionStorage 不可用时忽略，URL query 仍是恢复入口
    }
  }

  /** 只覆盖自己的三个 key，保留页面其它 query */
  function syncRestoreQuery(context: { userId: string; sessionId: string; knowledgeId: string }) {
    const nextQuery: Record<string, any> = { ...route.query };
    const values: Record<string, string> = {
      [RESTORE_QUERY_KEYS.userId]: context.userId,
      [RESTORE_QUERY_KEYS.sessionId]: context.sessionId,
      [RESTORE_QUERY_KEYS.knowledgeId]: context.knowledgeId,
    };
    for (const [key, value] of Object.entries(values)) {
      if (value) {
        nextQuery[key] = value;
      } else {
        delete nextQuery[key];
      }
    }
    const changed = RESTORE_QUERY_KEY_LIST.some((key) => asText(route.query[key]) !== asText(nextQuery[key]));
    if (!changed) return;
    const scope = currentScope();
    void router.replace({ query: nextQuery }).catch(() => {
      if (isScopeAlive(scope)) sessionError.value = 'URL 恢复参数更新失败，请保留业务用户ID及会话ID以便手动恢复';
    });
  }

  /** appId 未就绪时不得覆盖 URL 中的恢复参数。 */
  function syncRestoreContext() {
    if (disposed || !props.appId) return;
    const session = activeSession.value;
    const belongsToCurrentAgent = !!session && session.appId === props.appId && session.userId === userId.value.trim();
    const context = {
      userId: userId.value.trim(),
      sessionId: session ? (belongsToCurrentAgent ? session.sessionId : '') : sessionIdInput.value.trim(),
      knowledgeId: selectedKnowledgeId.value || '',
    };
    saveRestoreContext(context);
    syncRestoreQuery(context);
  }

  // ==================== 会话恢复 / 新建 ====================

  /** 同步应用会话与轮次，避免旧内容挂在新会话名下。 */
  function applySessionSnapshot(session: TextbookSessionView, page: TextbookHistoryPage | null, message: string) {
    activeSession.value = session;
    sessionIdInput.value = session.sessionId;
    if (session.knowledgeId) {
      // 以会话绑定的知识库为准，保证后续提问不会把旧会话绑到别的库上
      selectedKnowledgeId.value = session.knowledgeId;
    }
    sessionError.value = '';
    turns.value = (page?.turns || []).map((turn) => toDebugTurn(turn, session.sessionId));
    historyTotal.value = Number(page?.total ?? 0);
    historyHasMore.value = !!page?.hasMore;
    historyNextBeforeTurnIndex.value = page?.nextBeforeTurnIndex ?? null;
    if (message) {
      createMessage.success(message);
    }
  }

  /** 只清本地会话视图，服务端历史仍在，可从列表恢复 */
  function resetSessionView() {
    activeSession.value = null;
    turns.value = [];
    sessionIdInput.value = '';
    historyTotal.value = 0;
    historyHasMore.value = false;
    historyNextBeforeTurnIndex.value = null;
  }

  /** 失败提示：面板内展示，用户主动操作时再补一条 toast */
  function reportSessionFailure(message: string, code: number | null, notify: boolean) {
    sessionError.value = code === null ? message : `${message}（错误码 ${code}）`;
    if (notify) {
      createMessage.error(message);
    }
  }

  function validateSession(session: TextbookSessionView, scope: RequestScope, sessionId?: string) {
    if (!session?.sessionId || session.userId !== scope.userId || (sessionId && session.sessionId !== sessionId)) {
      throw new Error('会话响应与当前业务用户或请求的会话 ID 不一致');
    }
    if (session.appId !== scope.appId) throw new Error('该会话属于其它教材Agent，请在对应Agent页面恢复');
    if (!session.knowledgeId) throw new Error('会话缺少绑定的知识库');
  }

  /** 直接 history 恢复；不调用 open，不依赖列表，失败保留旧视图。 */
  async function restoreSessionById(sessionId: string, options: { notify: boolean; message?: string }) {
    const scope = beginSessionRequest();
    if (!scope) return;
    try {
      const page: TextbookHistoryPage = await textbookSessionHistory({ sessionId, userId: scope.userId, pageSize: HISTORY_PAGE_SIZE });
      if (!isScopeAlive(scope)) return;
      const session = page?.session;
      if (!session?.sessionId) {
        reportSessionFailure('该会话不存在或已被删除', TEXTBOOK_ERROR_CODES.SESSION_NOT_FOUND, options.notify);
        return;
      }
      validateSession(session, scope, sessionId);
      applySessionSnapshot(session, page, options.notify ? options.message || '会话已恢复' : '');
      syncRestoreContext();
      void ensureKnowledgeOptions([session.knowledgeId]);
    } catch (error) {
      if (!isScopeAlive(scope)) return;
      reportSessionFailure(readErrorMessage(error, '会话恢复失败'), readErrorCode(error), options.notify);
    } finally {
      endSessionRequest(scope);
    }
  }

  /** 输入仍为活动 ID 时交由服务端生成；不同的自定义 ID 原样提交。 */
  async function createSession() {
    const typedSessionId = sessionIdInput.value.trim();
    const scope = beginSessionRequest();
    if (!scope) return;
    const knowledgeId = selectedKnowledgeId.value || firstKnowledgeId(props.knowledgeId);
    if (!knowledgeId) {
      reportSessionFailure('请先选择教材知识库，再新建会话', null, true);
      endSessionRequest(scope);
      return;
    }
    const customSessionId = typedSessionId && typedSessionId !== activeSession.value?.sessionId ? typedSessionId : '';
    try {
      const session = await textbookSessionOpen({
        sessionId: customSessionId || undefined,
        userId: scope.userId,
        appId: scope.appId,
        knowledgeId,
      });
      if (!isScopeAlive(scope)) return;
      validateSession(session, scope, customSessionId || undefined);
      // 先清掉旧轮次再拉历史，中途出错也不会把旧内容留在新会话名下
      applySessionSnapshot(session, null, customSessionId ? '已按自定义会话 ID 打开会话' : '会话已新建');
      syncRestoreContext();
      await loadHistoryIntoSession(scope, session.sessionId, HISTORY_PAGE_SIZE);
      if (!isScopeAlive(scope)) return;
      void ensureKnowledgeOptions([session.knowledgeId]);
      if (sessionListVisible.value) await refreshSessionList(scope);
    } catch (error) {
      if (!isScopeAlive(scope)) return;
      reportSessionFailure(readErrorMessage(error, '新建会话失败'), readErrorCode(error), true);
    } finally {
      endSessionRequest(scope);
    }
  }

  /** 恢复按钮：按输入框里的会话 ID 恢复 */
  async function handleOpenSession() {
    if (!userId.value.trim()) {
      createMessage.warning('请先填写业务用户ID');
      return;
    }
    const sessionId = sessionIdInput.value.trim();
    if (!sessionId) {
      createMessage.warning('请输入会话 ID，或直接点「新建会话」');
      return;
    }
    await restoreSessionById(sessionId, { notify: true });
  }

  /** 新建按钮：输入框仍是当前会话 ID 时，由服务端生成新 ID */
  async function handleCreateSession() {
    if (!userId.value.trim()) {
      createMessage.warning('请先填写业务用户ID');
      return;
    }
    await createSession();
  }

  /** 列表里的恢复：走与「恢复会话」完全相同的 history 路径 */
  async function restoreSessionRecord(record: TextbookSessionView) {
    if (pendingBusy.value || record.userId !== userId.value.trim()) return;
    if (record.appId && record.appId !== props.appId) {
      createMessage.error('该会话属于其它教材Agent，请在对应Agent页面恢复');
      return;
    }
    await restoreSessionById(record.sessionId, { notify: true });
  }

  /** 切回当前会话绑定的知识库，恢复后即可继续提问；不改会话本身 */
  function handleResetToSessionBinding() {
    const session = activeSession.value;
    if (!session || pendingBusy.value || !ownsActiveSession.value) return;
    selectedKnowledgeId.value = session.knowledgeId;
    ensureKnowledgeOptions([session.knowledgeId]);
    syncRestoreContext();
    createMessage.success('已切回会话绑定的知识库');
  }

  /** 复制会话 ID：方便按提示“使用新的会话 ID” */
  async function copySessionId(sessionId: string) {
    try {
      await navigator.clipboard.writeText(sessionId);
      createMessage.success('会话 ID 已复制');
    } catch (error) {
      createMessage.warning(`当前环境无法自动复制，请手动选择文本：${sessionId}`);
    }
  }

  // ==================== 会话列表 ====================

  function toggleSessionList() {
    sessionListVisible.value = !sessionListVisible.value;
    if (sessionListVisible.value && !pendingBusy.value) {
      refreshSessionList();
    }
  }

  /** 刷新会话列表：按当前教材Agent + 业务用户过滤，迟到响应按快照丢弃 */
  async function refreshSessionList(parentScope?: RequestScope) {
    if (!userId.value.trim() || !props.appId) {
      sessionRecords.value = [];
      sessionTotal.value = 0;
      return;
    }
    const scope = parentScope || beginSessionRequest();
    if (!scope || !isScopeAlive(scope)) return;
    const pageNo = sessionPageNo.value;
    sessionListLoading.value = true;
    try {
      const page = await textbookSessionList({
        userId: scope.userId,
        appId: scope.appId,
        pageNo,
        pageSize: SESSION_LIST_PAGE_SIZE,
      });
      if (!isScopeAlive(scope) || sessionPageNo.value !== pageNo) return;
      sessionRecords.value = page?.records || [];
      sessionTotal.value = Number(page?.total || 0);
    } catch (error) {
      if (!isScopeAlive(scope)) return;
      sessionRecords.value = [];
      sessionTotal.value = 0;
      sessionError.value = readErrorMessage(error, '会话列表加载失败');
    } finally {
      if (isCurrentEpoch(scope.epoch)) {
        sessionListLoading.value = false;
      }
      if (!parentScope) endSessionRequest(scope);
    }
  }

  function handleRefreshSessionListClick() {
    if (pendingBusy.value) return;
    sessionError.value = '';
    refreshSessionList();
  }

  function handleSessionPageChange(pageNo: number) {
    if (pendingBusy.value || sessionListLoading.value) return;
    sessionPageNo.value = pageNo;
    refreshSessionList();
  }

  /** 身份失效由同步 watch 处理；失焦只持有输入，避免抢占紧随其后的恢复点击。 */
  function handleUserIdChange() {
    if (identityLocked.value) return;
    sessionError.value = '';
    syncRestoreContext();
  }

  function handleSessionIdChange() {
    syncRestoreContext();
  }

  // ==================== 删除会话 ====================

  /** 逻辑删除：删除后该会话不会再被查到，因此必须二次确认 */
  function handleDeleteSession(record: TextbookSessionView) {
    if (pendingBusy.value || record.userId !== userId.value.trim() || record.appId !== props.appId) {
      createMessage.warning('有正在进行的请求，暂不能删除会话');
      return;
    }
    const scope = currentScope();
    Modal.confirm({
      title: '确认删除会话',
      content: `删除后该会话及其历史消息将不再可查询，确定删除「${record.title || record.sessionId}」吗？`,
      okText: '确认删除',
      cancelText: '取消',
      onOk: () => {
        if (!isScopeAlive(scope) || pendingBusy.value) {
          createMessage.warning('当前会话上下文已变化或正在处理请求，请重新确认删除');
          return;
        }
        return removeSession(record);
      },
    });
  }

  async function removeSession(record: TextbookSessionView) {
    if (record.userId !== userId.value.trim() || record.appId !== props.appId) return;
    const scope = beginSessionRequest();
    if (!scope) return;
    const isActive = isActiveSession(record);
    try {
      await textbookSessionDelete({ sessionId: record.sessionId, userId: scope.userId });
      if (!isScopeAlive(scope)) return;
      createMessage.success('会话已删除');
      if (isActive) {
        resetSessionView();
      }
      if (sessionRecords.value.length === 1 && sessionPageNo.value > 1) {
        sessionPageNo.value -= 1;
      }
      syncRestoreContext();
      await refreshSessionList(scope);
    } catch (error) {
      if (!isScopeAlive(scope)) return;
      const message = readErrorMessage(error, '删除会话失败');
      sessionError.value = message;
      createMessage.error(message);
    } finally {
      endSessionRequest(scope);
    }
  }

  // ==================== 历史消息 ====================

  /** 把后端 TurnView 转成本地轮次；分片临时状态在这里初始化，不来自业务数据 */
  function toDebugTurn(view: any, sessionId: string): DebugTurn {
    const turnId = asText(view?.turnId);
    const rowKey = `turn-${turnId || asText(view?.turnIndex) || buildUUID()}`;
    const status = view?.status === 'completed' || view?.status === 'failed' || view?.status === 'generating' ? view.status : 'failed';
    const tools: DebugTool[] = Array.isArray(view?.tools)
      ? view.tools.map((tool: any, index: number) => attachHitUiState({ ...tool }, index, rowKey))
      : [];
    return reactive<DebugTurn>({
      rowKey,
      turnId,
      turnIndex: typeof view?.turnIndex === 'number' ? view.turnIndex : null,
      sessionId,
      question: asText(view?.question),
      answer: asText(view?.answer),
      status,
      error: asText(view?.error),
      errorCode: null,
      intent: view?.intent ?? null,
      tools,
      citations: Array.isArray(view?.citations) ? attachCitationUiState(view.citations, rowKey) : null,
      // 能查出来的轮次都已入库：失败轮次的问题与失败状态同样已存，只有 generating 状态未定
      persisted: status === 'generating' ? 'unknown' : 'saved',
      replayed: false,
      streaming: false,
      retryable: false,
      doneReceived: status === 'completed',
      requestId: '',
      createTime: asText(view?.createTime),
    });
  }

  /** 给分片挂稳定的 UI key 与展开状态（恢复时重新初始化） */
  function attachHitUiState(tool: any, toolIndex: number, rowKey: string): DebugTool {
    if (Array.isArray(tool?.hits)) {
      tool.hits = tool.hits.map((hit: any, hitIndex: number) => ({
        ...hit,
        ref: hit.ref || hit.dataHash,
        uiKey: `${rowKey}-tool${toolIndex}-hit${hitIndex}`,
        detail: null,
        loading: false,
        error: '',
      }));
      if (tool.hitCount === null || tool.hitCount === undefined) {
        tool.hitCount = tool.hits.length;
      }
    }
    return tool as DebugTool;
  }

  function attachCitationUiState(hits: TextbookHit[], rowKey: string): DebugHit[] {
    return hits.map((hit, index) => ({
      ...hit,
      ref: hit.ref || (hit as any).dataHash,
      uiKey: `${rowKey}-citation${index}`,
      detail: null,
      loading: false,
      error: '',
    }));
  }

  function collectTurnCitations(turn: DebugTurn): DebugHit[] {
    const hits = turn.citations ?? turn.tools.flatMap((tool) => tool.hits || []);
    const uniqueHits = new Map<string, DebugHit>();
    for (const hit of hits) {
      if (!hit.chunkId) continue;
      const key = JSON.stringify([hit.importId || '', hit.chunkId]);
      const previous = uniqueHits.get(key);
      if (!previous || hitScore(hit) > hitScore(previous)) uniqueHits.set(key, hit);
    }
    return Array.from(uniqueHits.values()).sort((first, second) => hitScore(second) - hitScore(first));
  }

  function hitScore(hit: TextbookHit): number {
    return typeof hit.score === 'number' && Number.isFinite(hit.score) ? hit.score : -Infinity;
  }

  /** 历史只应用到发起请求的活动会话。 */
  async function loadHistoryIntoSession(scope: RequestScope, sessionId: string, pageSize: number) {
    historyLoading.value = true;
    try {
      const page: TextbookHistoryPage = await textbookSessionHistory({ sessionId, userId: scope.userId, pageSize });
      if (!isScopeAlive(scope) || activeSession.value?.sessionId !== sessionId) return;
      validateSession(page.session, scope, sessionId);
      activeSession.value = page.session;
      turns.value = (page?.turns || []).map((turn) => toDebugTurn(turn, sessionId));
      historyTotal.value = Number(page?.total || 0);
      historyHasMore.value = !!page?.hasMore;
      historyNextBeforeTurnIndex.value = page?.nextBeforeTurnIndex ?? null;
    } catch (error) {
      if (!isScopeAlive(scope) || activeSession.value?.sessionId !== sessionId) return;
      sessionError.value = readErrorMessage(error, '历史消息加载失败');
    } finally {
      if (isCurrentEpoch(scope.epoch)) {
        historyLoading.value = false;
      }
    }
  }

  /** 刷新最近窗口，最多 100 轮；更早内容仍可继续向前分页。 */
  async function handleRefreshHistory() {
    const session = activeSession.value;
    if (!session || !canRefreshHistory.value) return;
    const scope = beginSessionRequest();
    if (!scope) return;
    const pageSize = Math.min(100, Math.max(HISTORY_PAGE_SIZE, turns.value.length));
    try {
      await loadHistoryIntoSession(scope, session.sessionId, pageSize);
      if (isScopeAlive(scope)) await scrollToBottom(true);
    } finally {
      endSessionRequest(scope);
    }
  }

  /** 按游标前插历史，并保持滚动视口。 */
  async function loadEarlierTurns() {
    const session = activeSession.value;
    const beforeTurnIndex = historyNextBeforeTurnIndex.value;
    if (!session || !canLoadEarlier.value || beforeTurnIndex === null) return;
    const scope = beginSessionRequest();
    if (!scope) return;
    const scroller = scrollRef.value;
    const previousHeight = scroller?.scrollHeight || 0;
    const previousTop = scroller?.scrollTop || 0;
    earlierLoading.value = true;
    try {
      const page: TextbookHistoryPage = await textbookSessionHistory({
        sessionId: session.sessionId,
        userId: scope.userId,
        beforeTurnIndex,
        pageSize: HISTORY_PAGE_SIZE,
      });
      if (!isScopeAlive(scope) || activeSession.value?.sessionId !== session.sessionId) return;
      validateSession(page.session, scope, session.sessionId);
      const olderTurns = (page?.turns || []).map((turn) => toDebugTurn(turn, session.sessionId));
      turns.value = [...olderTurns, ...turns.value];
      historyHasMore.value = !!page?.hasMore;
      historyNextBeforeTurnIndex.value = page?.nextBeforeTurnIndex ?? null;
      if (page?.total !== null && page?.total !== undefined) {
        historyTotal.value = Number(page.total);
      }
      await nextTick();
      if (scroller && isScopeAlive(scope)) {
        scroller.scrollTop = previousTop + (scroller.scrollHeight - previousHeight);
      }
    } catch (error) {
      if (!isScopeAlive(scope)) return;
      sessionError.value = readErrorMessage(error, '加载更早消息失败');
    } finally {
      if (isCurrentEpoch(scope.epoch)) {
        earlierLoading.value = false;
      }
      endSessionRequest(scope);
    }
  }

  // ==================== 提问与 SSE ====================

  function createTurn(question: string, requestId: string, sessionId: string): DebugTurn {
    return reactive<DebugTurn>({
      rowKey: `local-${requestId}`,
      turnId: '',
      turnIndex: null,
      sessionId,
      question,
      answer: '',
      status: 'generating',
      error: '',
      errorCode: null,
      intent: null,
      tools: [],
      citations: null,
      persisted: 'unknown',
      replayed: false,
      streaming: true,
      retryable: false,
      doneReceived: false,
      requestId,
      createTime: '',
    });
  }

  function handleEnter(event: KeyboardEvent) {
    if (event.shiftKey) return;
    event.preventDefault();
    handleAsk();
  }

  /** 发送一轮提问：每次新问题生成一个 requestId，服务端据此幂等 */
  async function handleAsk() {
    if (pendingBusy.value) {
      createMessage.warning('有正在进行的请求，请稍候再提问');
      return;
    }
    if (!userId.value.trim()) {
      createMessage.warning('请先填写业务用户ID');
      return;
    }
    if (!activeSession.value) {
      createMessage.warning('请先恢复或新建会话');
      return;
    }
    if (sessionWarning.value) {
      createMessage.warning(`${sessionWarning.value}：旧会话保持不动，请显式新建会话后再提问`);
      return;
    }
    const question = draft.value.trim();
    if (variables.value.error) {
      createMessage.warning(variables.value.error);
      return;
    }
    if (!question && !hasVariables.value) return;
    const bizParams = hasVariables.value ? variables.value.params : undefined;
    draft.value = '';
    await submitTurn(question, buildUUID(), bizParams);
  }

  /** 重试复用 requestId，但仍核对原会话及配置变更提示。 */
  async function handleRetryTurn(turn: DebugTurn) {
    if (pendingBusy.value) {
      createMessage.warning('有正在进行的请求，请稍候再重试');
      return;
    }
    const session = activeSession.value;
    if (!session) {
      createMessage.warning('请先恢复或新建会话');
      return;
    }
    if (sessionWarning.value) {
      createMessage.warning(`${sessionWarning.value}：旧会话保持不动，请显式新建会话后再提问`);
      return;
    }
    if (turn.sessionId !== session.sessionId) {
      createMessage.warning('该轮次属于其它会话，请重新提问');
      return;
    }
    if (!turn.requestId) {
      createMessage.warning('该轮次没有可复用的 requestId，请重新提问');
      return;
    }
    resetTurnForRetry(turn);
    await submitTurn(turn.question, turn.requestId, turn.bizParams, turn);
  }

  /** 重试前把本地状态恢复成“正在生成”，requestId 保持不变 */
  function resetTurnForRetry(turn: DebugTurn) {
    turn.answer = '';
    turn.error = '';
    turn.errorCode = null;
    turn.intent = null;
    turn.tools = [];
    turn.citations = null;
    turn.persisted = 'unknown';
    turn.replayed = false;
    turn.retryable = false;
    turn.doneReceived = false;
    turn.status = 'generating';
    turn.streaming = true;
  }

  /** streaming 在首次 await 前置位，避免双击或 Enter 重入。 */
  async function submitTurn(question: string, requestId: string, bizParams?: Record<string, unknown>, turn?: DebugTurn) {
    const session = activeSession.value;
    if (!session || pendingBusy.value || sessionWarning.value || (turn && turn.sessionId !== session.sessionId)) return;
    const scope = currentScope();
    const currentTurn = turn || createTurn(question, requestId, session.sessionId);
    if (!turn) {
      currentTurn.bizParams = bizParams;
      turns.value.push(currentTurn);
    }
    streaming.value = true;
    try {
      await scrollToBottom(true);
      if (!isScopeAlive(scope)) return;
      const stream: any = await textbookChat({
        sessionId: session.sessionId,
        userId: session.userId,
        appId: session.appId,
        knowledgeId: session.knowledgeId,
        ...(question && { question }),
        requestId,
        ...(bizParams && { input: { biz_params: bizParams } }),
      });
      // 迟到拿到的流：身份 / 会话已经变了，取消连接而不是继续读
      if (!isScopeAlive(scope) || activeSession.value?.sessionId !== session.sessionId) {
        cancelStream(stream);
        return;
      }
      if (!stream || typeof stream.getReader !== 'function') {
        failTurn(currentTurn, '请求失败，请查看后台日志', null, true);
        return;
      }
      currentTurn.retryable = false;
      await readStream(stream, currentTurn, scope);
    } catch (error) {
      if (!isScopeAlive(scope)) return;
      failTurn(currentTurn, readErrorMessage(error, '调试请求失败'), readErrorCode(error), true);
    } finally {
      currentTurn.streaming = false;
      if (isCurrentEpoch(scope.epoch)) {
        streaming.value = false;
        await scrollToBottom(false);
      }
    }
  }

  /** 保留跨 chunk 的尾部 CR，兼容 CRLF/LF/CR；最终正文与保存状态以终态事件为准。 */
  async function readStream(stream: any, turn: DebugTurn, scope: RequestScope) {
    const reader = stream.getReader();
    activeReader.value = reader;
    const decoder = new TextDecoder('UTF-8');
    let buffer = '';
    let rawBody = '';
    let sawSseEvent = false;
    let lines: string[] = [];
    const dispatch = () => {
      if (!turn.doneReceived && lines.some((line) => line === 'data' || line.startsWith('data:'))) {
        sawSseEvent = true;
        handleEvent(lines.join('\n'), turn);
      }
      lines = [];
    };
    const consume = (text: string, final = false) => {
      rawBody += text.slice(0, RAW_BODY_LIMIT - rawBody.length);
      buffer += text;
      const newline = /\r\n|\r|\n/g;
      let start = 0;
      let match: RegExpExecArray | null;
      while ((match = newline.exec(buffer))) {
        if (!final && match[0] === '\r' && newline.lastIndex === buffer.length) break;
        const line = buffer.slice(start, match.index);
        start = newline.lastIndex;
        if (line === '') dispatch();
        else lines.push(line);
      }
      buffer = buffer.slice(start);
      if (final) {
        if (buffer) lines.push(buffer);
        buffer = '';
        dispatch();
      }
    };
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (!isScopeAlive(scope)) {
          cancelReader(reader);
          return;
        }
        if (done) break;
        consume(decoder.decode(value, { stream: true }));
        if (turn.doneReceived) {
          cancelReader(reader);
          return;
        }
        await scrollToBottom(false);
      }
      consume(decoder.decode(), true);
    } catch (error) {
      cancelReader(reader);
      if (!isScopeAlive(scope)) return;
      if (!turn.doneReceived) failTurn(turn, `读取回答流失败：${readErrorMessage(error, '连接中断')}`, null, !turn.error);
      return;
    } finally {
      if (activeReader.value === reader) {
        activeReader.value = null;
      }
      try {
        reader.releaseLock();
      } catch (error) {
        // 流已被取消时释放会失败，忽略即可
      }
    }
    if (!sawSseEvent) {
      const failure = parseResultFailure(rawBody);
      failTurn(turn, failure?.message || '未收到有效的 SSE 事件，本轮未标记为成功', failure?.code ?? null, false);
      return;
    }
    if (!turn.doneReceived) {
      failTurn(turn, turn.error || '连接已中断，未收到 done 事件，本轮未标记为成功', turn.errorCode, !turn.error);
    }
  }

  /** 解析单个 SSE 事件块，形如 "event:message\ndata:xxx" */
  function handleEvent(block: string, turn: DebugTurn) {
    let eventName = 'message';
    const dataLines: string[] = [];
    for (const line of block.split('\n')) {
      if (line.startsWith('event:')) {
        eventName = line.slice(6).trim();
      } else if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).replace(/^ /, ''));
      } else if (line === 'data') {
        dataLines.push('');
      }
    }
    const raw = dataLines.join('\n');
    if (!dataLines.length) return;
    switch (eventName) {
      case 'session':
        applySessionEvent(turn, parsePayload(raw));
        break;
      case 'intent':
        turn.intent = parsePayload(raw);
        break;
      case 'tool': {
        const tool = parsePayload(raw);
        if (tool && typeof tool === 'object') {
          turn.tools.push(attachHitUiState(tool, turn.tools.length, turn.rowKey));
        }
        break;
      }
      case 'message':
        // message 始终是原始文本片段，不做 JSON 解析，避免正文被误判成对象而丢掉
        turn.answer += raw;
        break;
      case 'done':
        applyDoneEvent(turn, parsePayload(raw));
        break;
      case 'error':
        applyErrorEvent(turn, parsePayload(raw));
        break;
      default:
        break;
    }
  }

  /** session 事件：回填服务端分配的轮次标识 */
  function applySessionEvent(turn: DebugTurn, payload: any) {
    if (!payload || typeof payload !== 'object') return;
    if (asText(payload.turnId)) turn.turnId = asText(payload.turnId);
    if (typeof payload.turnIndex === 'number') {
      turn.turnIndex = payload.turnIndex;
      if (activeSession.value?.sessionId === turn.sessionId) {
        activeSession.value.turnCount = Math.max(activeSession.value.turnCount, payload.turnIndex);
        historyTotal.value = Math.max(historyTotal.value, payload.turnIndex);
      }
    }
  }

  /** 最终 answer 即使更短或为空也要替换累计片段，保证刷新前后正文一致。 */
  function applyDoneEvent(turn: DebugTurn, payload: any) {
    if (!payload || typeof payload !== 'object') {
      failTurn(turn, '收到无法解析的 done 事件，本轮未标记为成功', null, false);
      return;
    }
    turn.doneReceived = true;
    turn.streaming = false;
    applySessionEvent(turn, payload);
    if (typeof payload.answer === 'string') {
      turn.answer = payload.answer;
    }
    turn.citations = Array.isArray(payload.citations) ? attachCitationUiState(payload.citations, turn.rowKey) : null;
    if (payload.persist === 'saved' || payload.persist === 'failed') {
      turn.persisted = payload.persist;
    }
    turn.replayed = payload.replayed === true;
    if (payload.status === 'ok' && !turn.error) {
      turn.status = 'completed';
      return;
    }
    turn.status = 'failed';
    if (!turn.error) {
      turn.error = 'done 事件返回非 ok 状态，本轮未标记为成功';
    }
  }

  /** error 事件：兼容纯文本与 { code, message, persist, answer } 两种形态 */
  function applyErrorEvent(turn: DebugTurn, payload: any) {
    if (payload && typeof payload === 'object') {
      applySessionEvent(turn, payload);
      turn.errorCode = typeof payload.code === 'number' ? payload.code : null;
      turn.error = asText(payload.message) || asText(payload.error) || '本轮回答失败';
      // 失败时也保留最终 partial：它与服务端落库的正文一致
      if (typeof payload.answer === 'string') {
        turn.answer = payload.answer;
      }
      if (payload.persist === 'saved' || payload.persist === 'failed') {
        turn.persisted = payload.persist;
      }
    } else {
      turn.error = asText(payload) || '本轮回答失败';
      turn.errorCode = null;
    }
    turn.status = 'failed';
    turn.streaming = false;
  }

  /** 标记失败：错误提示只在首次写入，避免兜底文案覆盖真正的失败原因 */
  function failTurn(turn: DebugTurn, message: string, code: number | null, retryable: boolean) {
    if (!turn.error && message) {
      turn.error = message;
    }
    if (code !== null && code !== undefined) {
      turn.errorCode = code;
    }
    turn.retryable = retryable;
    turn.status = 'failed';
    turn.streaming = false;
  }

  /** data 可能是 JSON 对象 / 数组，也可能是纯文本，按需降级 */
  function parsePayload(raw: string) {
    const text = raw.trim();
    if (text.startsWith('{') || text.startsWith('[')) {
      try {
        return JSON.parse(text);
      } catch (error) {
        return text;
      }
    }
    return text;
  }

  /** 网关 JSON 错误只解析单份有界原文。 */
  function parseResultFailure(text: string): { code: number; message: string } | null {
    const trimmed = (text || '').trim();
    if (!trimmed.startsWith('{')) return null;
    try {
      const body = JSON.parse(trimmed);
      if (body && (body.success !== true || body.code !== 200)) {
        return { code: Number(body.code ?? -1), message: asText(body.message) || '接口返回业务失败' };
      }
    } catch (error) {
      return null;
    }
    return null;
  }

  function cancelReader(reader: any) {
    try {
      void Promise.resolve(reader.cancel())
        .catch(() => {})
        .finally(() => {
          try {
            reader.releaseLock();
          } catch {
            /* 已释放或仍有待读请求 */
          }
        });
    } catch (error) {
      // reader 已结束，取消失败不影响新上下文
    }
  }

  function releaseActiveReader() {
    const reader = activeReader.value;
    activeReader.value = null;
    if (reader) cancelReader(reader);
  }

  /** 取消一个还没开始读的流，避免连接悬挂 */
  function cancelStream(stream: any) {
    try {
      const reader = stream?.getReader?.();
      if (reader) cancelReader(reader);
    } catch (error) {
      // 流已结束或不可取消，忽略
    }
  }

  /** 放弃本地正在接收的流，并把该轮标记为未完成 */
  function abandonStream(message: string) {
    const turn = turns.value.find((item) => item.streaming);
    invalidateInFlight();
    if (turn) {
      failTurn(turn, message, null, false);
    }
  }

  /** 清空显示：只清本地视图，服务端历史仍在，可用「刷新最新」拉回 */
  function handleClearView() {
    if (pendingBusy.value) return;
    turns.value = [];
  }

  // ==================== 渲染辅助 ====================

  async function scrollToBottom(force: boolean) {
    await nextTick();
    const element = scrollRef.value;
    if (!element) return;
    const nearBottom = element.scrollHeight - element.scrollTop - element.clientHeight <= NEAR_BOTTOM_PX;
    if (force || nearBottom) {
      element.scrollTop = element.scrollHeight;
    }
  }

  /** 失败原因补充说明：给出下一步怎么做 */
  function errorDescription(turn: DebugTurn) {
    switch (turn.errorCode) {
      case TEXTBOOK_ERROR_CODES.KNOWLEDGE_CHANGED:
        return '会话仍绑定在原知识库上，旧会话没有被改动；请使用新的会话 ID 继续。';
      case TEXTBOOK_ERROR_CODES.AGENT_CHANGED:
        return '会话绑定的教材Agent与当前页面不一致，请在对应Agent页面下恢复该会话。';
      case TEXTBOOK_ERROR_CODES.CONCURRENT_TURN:
        return '同一会话同一时间只允许一轮生成，请等上一轮结束后再提问。';
      case TEXTBOOK_ERROR_CODES.REQUEST_ID_CONFLICT:
        return '同一个 requestId 已提交过不同内容，请重新提问（会生成新的 requestId）。';
      case TEXTBOOK_ERROR_CODES.SESSION_NOT_FOUND:
        return '会话可能已被删除或不属于当前业务用户，请从「历史会话」列表里恢复。';
      default:
        return '';
    }
  }

  function intentText(intent: any) {
    if (intent?.status === 'failed') return '未分类';
    const category = intent?.category;
    const names: Record<string, string> = {
      LOCAL_FACT: '局部事实',
      CHAPTER: '章节问题',
      GLOBAL: '全局问题',
      GENERAL: '通用',
    };
    return names[category] || category || '-';
  }

  function intentColor(intent: any) {
    const category = intent?.category;
    if (category === 'CHAPTER') return 'orange';
    if (category === 'GLOBAL') return 'purple';
    if (category === 'LOCAL_FACT') return 'green';
    return 'default';
  }

  function formatScore(score: any) {
    const num = Number(score);
    return Number.isFinite(num) ? num.toFixed(3) : '-';
  }

  function formatArgs(args: any) {
    let parsed = args;
    if (typeof args === 'string') {
      try {
        parsed = JSON.parse(args);
      } catch {
        return args || '未提供查询参数';
      }
    }
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return asText(parsed) || '未提供查询参数';
    const labels: Record<string, string> = { query: '查询', keyword: '关键词', sectionId: '章节' };
    const keys = [...Object.keys(labels).filter((key) => key in parsed), ...Object.keys(parsed).filter((key) => !(key in labels))];
    return (
      keys.map((key) => `${labels[key] || key}：${typeof parsed[key] === 'string' ? parsed[key] : JSON.stringify(parsed[key])}`).join('\n') ||
      '未提供查询参数'
    );
  }

  function toolModeLabel(mode: string) {
    const labels: Record<string, string> = {
      graph_guided: '图谱精准缩圈',
      graph_plus_global: '图谱+全库兜底',
      global_fallback: '全库兜底',
      search: '子树召回',
      sequential: '顺序通读',
    };
    return labels[mode] || mode;
  }

  function toolSummary(tool: DebugTool) {
    if (tool.step?.summary) return tool.step.summary;
    if (tool.hitCount != null) return `命中 ${tool.hitCount} 条分片`;
    if (tool.resultPreview) return tool.resultPreview;
    if (tool.resultLength != null) return `返回 ${tool.resultLength} 字节结果`;
    return '工具已完成，未返回结果摘要';
  }

  /** 分片正文使用活动会话的绑定知识库，不使用临时选择。 */
  async function loadHitDetail(hit: DebugHit) {
    if (!hit || hit.detail || hit.loading || !hit.chunkId) return;
    const scope = currentScope();
    const knowledgeId = activeSession.value?.knowledgeId || selectedKnowledgeId.value;
    if (!knowledgeId) {
      hit.error = '未确定会话知识库，无法查询分片';
      return;
    }
    hit.loading = true;
    hit.error = '';
    try {
      const detail = await textbookChunkDetail({ knowledgeId, chunkId: hit.chunkId, ...(hit.importId ? { importId: hit.importId } : {}) });
      if (isScopeAlive(scope)) hit.detail = detail;
    } catch (error) {
      if (isScopeAlive(scope)) hit.error = readErrorMessage(error, '查询分片失败');
    } finally {
      hit.loading = false;
    }
  }

  /** 折叠面板展开时，为刚展开的分片拉正文，已加载过的会跳过 */
  function handleHitExpand(hits: DebugHit[], keys: any) {
    const expanded = new Set((Array.isArray(keys) ? keys : [keys]).map((key) => String(key)));
    return Promise.all(hits.filter((hit) => expanded.has(hit.uiKey)).map((hit) => loadHitDetail(hit)));
  }

  function sourceTextParts(source: SourceRef) {
    const text = source.text ?? '';
    const { startOffset, endOffset } = source;
    const isBoundary = (offset: number) => {
      const previous = text.charCodeAt(offset - 1);
      const current = text.charCodeAt(offset);
      return !(previous >= 0xd800 && previous <= 0xdbff && current >= 0xdc00 && current <= 0xdfff);
    };
    if (
      !Number.isInteger(startOffset) ||
      !Number.isInteger(endOffset) ||
      startOffset < 0 ||
      startOffset >= endOffset ||
      endOffset > text.length ||
      !isBoundary(startOffset) ||
      !isBoundary(endOffset)
    ) {
      return { before: text, match: '', after: '' };
    }
    let previewStart = Math.max(0, startOffset - 80);
    let previewEnd = Math.min(text.length, endOffset + 80);
    if (!isBoundary(previewStart)) previewStart--;
    if (!isBoundary(previewEnd)) previewEnd++;
    return {
      before: (previewStart > 0 ? '…' : '') + text.slice(previewStart, startOffset),
      match: text.slice(startOffset, endOffset),
      after: text.slice(endOffset, previewEnd) + (previewEnd < text.length ? '…' : ''),
    };
  }

  // ==================== 生命周期与外部变化 ====================

  let initialRestorePending = true;
  /** appId 非空后才读取作用域内持有信息；初始化没有先查列表/知识库的异步前置链。 */
  async function onAgentIdReady(appId: string) {
    if (streaming.value) abandonStream('页面已切换到其它教材Agent，本轮回答未完成');
    else invalidateInFlight();
    sessionRecords.value = [];
    sessionTotal.value = 0;
    sessionPageNo.value = 1;
    if (!appId) return;
    if (initialRestorePending) {
      initialRestorePending = false;
      const restore = readRestoreContext();
      userId.value = restore.userId;
      sessionIdInput.value = restore.sessionId;
      selectedKnowledgeId.value = restore.knowledgeId || firstKnowledgeId(props.knowledgeId);
      void refreshKnowledgeOptions();
      if (restore.userId && restore.sessionId) await restoreSessionById(restore.sessionId, { notify: false });
      else if (restore.userId) {
        sessionListVisible.value = true;
        await refreshSessionList();
      }
      return;
    }
    sessionError.value = '';
    if (!activeSession.value) selectedKnowledgeId.value = firstKnowledgeId(props.knowledgeId);
    void refreshKnowledgeOptions();
    syncRestoreContext();
    if (sessionListVisible.value) await refreshSessionList();
  }

  onBeforeUnmount(() => {
    disposed = true;
    invalidateInFlight();
  });

  watch(
    userId,
    () => {
      if (streaming.value) abandonStream('业务用户已变更，本轮回答未完成');
      else invalidateInFlight();
      sessionRecords.value = [];
      sessionTotal.value = 0;
      sessionPageNo.value = 1;
    },
    { flush: 'sync' }
  );

  watch(() => props.appId, onAgentIdReady, { immediate: true, flush: 'sync' });

  // 左侧配置增删知识库后刷新下拉框；已有会话不会被自动改绑
  watch(
    () => props.knowledgeId,
    () => {
      refreshKnowledgeOptions();
    }
  );
</script>

<style scoped lang="less">
  .debug-panel {
    height: 100%;
    display: flex;
    flex-direction: column;
    min-height: 0;
  }

  .debug-heading {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
    h2 { margin: 0 auto 0 0; font-size: 18px; font-weight: 600; }
  }

  .session-setup {
    margin-top: 14px;
    padding: 12px 14px;
    background: #f5f7fb;
    border-radius: 8px;
  }

  .session-fields {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(150px, 100%), 1fr));
    gap: 8px 14px;
    margin-bottom: 10px;
    label { min-width: 0; }
    label > span:first-child { display: block; margin-bottom: 4px; font-size: 12px; color: #526277; }
    small { color: #647286; }
  }

  .session-summary { margin-top: 6px; font-size: 12px; color: #526277; overflow-wrap: anywhere; }
  .conversation-empty {
    min-height: 100%;
    display: flex;
    flex-direction: column;
    justify-content: center;
    align-items: center;
    padding: 18px;
    text-align: center;
    h3 { margin: 12px 0 5px; font-size: 18px; font-weight: 600; }
    p { margin: 0; max-width: 32em; color: #647286; line-height: 1.7; }
  }
  summary { cursor: pointer; color: #526277; font-size: 12px; }
  details[open] > summary { margin-bottom: 8px; }

  .session-bar {
    flex-shrink: 0;
    padding-bottom: 10px;
    border-bottom: 1px solid #f0f0f0;
  }

  .session-row {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
  }


  .session-info {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 12px;
    margin-top: 8px;
    font-size: 12px;
    color: #8f959e;

    &.empty {
      color: #b0b4bb;
    }
  }

  .session-info-id {
    max-width: 100%;
    padding: 0;
    border: 0;
    background: transparent;
    text-align: left;
    overflow-wrap: anywhere;
    font-family: 'Menlo', 'Consolas', monospace;
    color: #3370ff;
    cursor: pointer;
  }

  .session-warning {
    margin-top: 8px;
  }

  .session-error {
    margin-top: 8px;
  }

  .warning-body {
    font-size: 12px;
    line-height: 1.8;
  }

  .warning-actions {
    margin-top: 6px;
    display: flex;
    gap: 8px;
  }

  .session-list {
    flex-shrink: 0;
    max-height: 220px;
    overflow-y: auto;
    margin-top: 8px;
    padding: 8px;
    background: #fafbfc;
    border: 1px solid #f0f0f0;
    border-radius: 6px;
  }

  .session-list-head {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 12px;
    color: #8f959e;
    margin-bottom: 4px;
  }

  .session-list-title {
    font-weight: 600;
    color: #1d2025;
  }

  .session-list-tip {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .session-list-loading {
    font-size: 12px;
    color: #8f959e;
    padding: 6px 0;
  }

  .session-item {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 6px 8px;
    border-radius: 6px;
    background: #fff;
    border: 1px solid #f0f0f0;
    margin-bottom: 6px;

    &:last-of-type {
      margin-bottom: 0;
    }

    &.is-active {
      border-color: #91caff;
      background: #f2f6ff;
    }
  }

  .session-item-main {
    flex: 1;
    min-width: 0;
  }

  .session-item-title {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 13px;
    color: #1d2025;
  }

  .session-item-name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .session-item-meta {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
    font-size: 12px;
    color: #8f959e;
    margin-top: 2px;
  }

  .session-item-id {
    font-family: 'Menlo', 'Consolas', monospace;
    font-size: 12px;
    color: #b0b4bb;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .session-item-actions {
    flex-shrink: 0;
  }

  .session-pagination {
    margin-top: 6px;
    text-align: right;
  }

  .debug-messages {
    flex: 1;
    min-height: 135px;
    overflow-y: auto;
    padding-right: 4px;
    padding-top: 10px;
  }

  .load-earlier {
    text-align: center;
    margin-bottom: 8px;
  }

  .debug-turn {
    margin-bottom: 20px;
    padding-bottom: 16px;
    border-bottom: 1px dashed #f0f0f0;

    &:last-child {
      border-bottom: none;
    }
  }

  .turn-head {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
    margin-bottom: 8px;
  }

  .turn-index {
    font-size: 12px;
    font-weight: 600;
    color: #1d2025;
  }

  .turn-time {
    font-size: 12px;
    color: #b0b4bb;
  }

  .turn-hint {
    font-size: 12px;
    color: #e6a343;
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
      background: white;
      border-left: 2px solid #c4d7ee;
      color: #1d2025;
      min-height: 40px;
      margin-bottom: 8px;
      // 答案由 MarkdownViewer 渲染成 HTML，这里不能再保留 pre-wrap，否则标签之间的换行会被当成空白展示
      white-space: normal;
    }

    // MarkdownViewer 内部用 vditor-reset 排版，这里对齐问题气泡的字号与行高
    :deep(.markdown-viewer) {
      font-size: 14px;
      line-height: 1.8;
    }
  }

  .turn-error {
    margin-bottom: 8px;
  }

  .turn-actions {
    display: flex;
    gap: 8px;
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
    flex-wrap: wrap;
    gap: 8px;
    margin-bottom: 10px;
    font-size: 12px;
    min-width: 0;

    :deep(.ant-tag) {
      margin-inline-end: 0;
    }
  }

  .tool-step-number {
    padding: 2px 8px;
    border-radius: 4px;
    background: #f0f5ff;
    color: #2f54eb;
    font-weight: 600;
  }

  .tool-action {
    color: #1d2025;
    font-size: 13px;
    font-weight: 600;
    overflow-wrap: anywhere;
  }

  .tool-row {
    display: flex;
    align-items: flex-start;
    gap: 12px;
    margin-top: 8px;
    font-size: 12px;
    line-height: 1.8;
    overflow-wrap: anywhere;
  }

  .tool-row-label {
    flex: 0 0 96px;
    color: #8f959e;
  }

  .tool-entities {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    min-width: 0;

    :deep(.ant-tag) {
      max-width: 100%;
      margin-inline-end: 0;
      white-space: normal;
      overflow-wrap: anywhere;
    }
  }

  .tool-evidence-list {
    min-width: 0;
    margin: 0;
    padding-left: 16px;
    color: #475467;
  }

  .tool-block {
    padding: 12px;
    margin-bottom: 8px;
    border: 1px solid #e8edf3;
    border-radius: 6px;
    background: #fff;
  }

  .tool-block:last-child {
    margin-bottom: 0;
  }

  .tool-hits {
    margin-top: 12px;
    border-top: 1px solid #f0f0f0;
  }

  .tool-args,
  .tool-result {
    color: #475467;
    white-space: pre-wrap;
    flex: 1;
    min-width: 0;
  }

  .answer-citations {
    margin-bottom: 8px;
    border: 1px solid #e8edf3;
    border-radius: 6px;
  }

  .answer-citations-title {
    padding: 8px 12px 0;
    font-size: 12px;
    font-weight: 600;
    color: #475467;
  }

  .answer-citations-empty {
    margin: 4px 0 8px;
    font-size: 12px;
    line-height: 1.8;
    color: #8f959e;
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
    overflow-wrap: anywhere;
  }

  .source-refs {
    margin-top: 12px;
  }

  .source-refs-title {
    margin-bottom: 8px;
    font-size: 12px;
    font-weight: 600;
  }

  .source-ref {
    margin-bottom: 8px;
    padding-left: 8px;
    border-left: 2px solid #d6e4ff;
  }

  .source-ref-text mark {
    color: #1d2025;
    background: #fff1b8;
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
    max-width: 100%;
  }

  .input-tip-sub {
    font-size: 12px;
    color: #647286;
    margin-bottom: 8px;
  }

  .variable-fields {
    max-height: min(24vh, 210px);
    overflow-y: auto;
    overflow-wrap: anywhere;
    label { display: block; margin-top: 4px; }
  }

  .prompt-vars summary {
    cursor: pointer;
    color: var(--j-global-primary-color, #1677ff);
    font-weight: 500;
    line-height: 24px;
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

  .input-block-tip {
    margin-top: 6px;
    font-size: 12px;
    color: #e6a343;
  }
</style>
