<template>
  <div class="tca-page">
    <!-- 顶部页头 -->
    <div class="tca-header">
      <div class="tca-header-left">
        <h1 class="tca-title">教材内容管理</h1>
        <p class="tca-subtitle">
          统一管理教材的课程思政、知识点 (KP)、播客台词、知识卡片与全书知识图谱；每次保存自动归档历史版本并实时同步至教师用户端。
        </p>
      </div>
      <div class="tca-header-actions">
        <a-button @click="goReviewAdmin">
          <template #icon><AuditOutlined /></template>
          内容审核记录
        </a-button>
        <a-button type="primary" ghost @click="goUserPortal">
          <template #icon><ExportOutlined /></template>
          打开用户端
        </a-button>
      </div>
    </div>

    <!-- 教材切换 + 五大模块统计卡片 -->
    <div class="tca-panel tca-book-panel">
      <div class="tca-book-bar">
        <div class="tca-book-picker">
          <span class="tca-field-label">当前教材</span>
          <a-select
            v-model:value="bookId"
            class="tca-book-select"
            show-search
            option-filter-prop="label"
            :options="bookOptions"
            placeholder="搜索并选择教材"
            @change="handleBookChange"
          />
          <a-tag v-if="currentBook?.category" color="blue" class="tca-cat-tag">{{ currentBook.category }}</a-tag>
        </div>
        <a-space>
          <a-button size="small" :disabled="!bookId" @click="openModulesModal">
            <template #icon><AppstoreOutlined /></template>
            AI模块开关
          </a-button>
          <a-button size="small" :disabled="!bookId" @click="openBookModal(false)">
            <template #icon><EditOutlined /></template>
            维护教材
          </a-button>
          <a-button size="small" type="dashed" @click="openBookModal(true)">
            <template #icon><PlusOutlined /></template>
            新增教材
          </a-button>
          <a-button size="small" :loading="loading" @click="reloadCurrent">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </a-space>
      </div>

      <div class="tca-module-grid">
        <button
          v-for="t in tabList"
          :key="t.key"
          type="button"
          class="tca-module-tile"
          :class="{ 'is-active': activeTab === t.key }"
          @click="switchTab(t.key)"
        >
          <div class="tca-tile-top">
            <span class="tca-tile-dot" :style="{ background: t.color }"></span>
            <span class="tca-tile-label">{{ t.label }}</span>
          </div>
          <div class="tca-tile-metric">
            <span class="tca-tile-num">{{ tileCount(t.key) }}</span>
            <span class="tca-tile-unit">{{ t.unit }}</span>
          </div>
        </button>
      </div>

      <!-- 对外上线 AI 模块概览条（库里有数据 + 开关打开 = 已上线） -->
      <div v-if="currentBook" class="tca-online-bar">
        <div class="tca-online-bar-left">
          <span class="tca-online-title">对外上线模块</span>
          <a-tag v-if="!currentBook.enabled" color="red">教材已停用（全部下线）</a-tag>
          <template v-else>
            <a-tooltip
              v-for="m in currentModuleStates"
              :key="m.code"
              :title="moduleStatusTooltip(m)"
            >
              <a-tag
                :color="m.online ? 'success' : m.hasData && !m.switchEnabled ? 'warning' : 'default'"
                class="tca-online-tag"
              >
                {{ m.name }}
                <span class="tca-online-sub">
                  {{ m.online ? '已上线' : m.hasData && !m.switchEnabled ? '已关' : '无数据' }}
                </span>
              </a-tag>
            </a-tooltip>
          </template>
        </div>
        <div class="tca-online-bar-right">
          <a-tooltip title="复制外部电子书平台查询本教材上线模块的接口地址">
            <a-button size="small" type="link" @click="copyExternalModulesUrl">复制消费端接口</a-button>
          </a-tooltip>
          <a-button size="small" type="link" @click="openModulesModal">配置开关</a-button>
        </div>
      </div>
    </div>

    <!-- 主内容区 -->
    <div class="tca-panel tca-main-panel">
      <!-- 五类文档视图 -->
      <template v-if="activeTab !== 'graph'">
        <div class="tca-toolbar">
          <div class="tca-toolbar-left">
            <a-input-search
              v-model:value="searchKeyword"
              placeholder="搜索单元、课时名称或文档 ID"
              allow-clear
              style="width: 280px"
            />
            <a-segmented
              v-model:value="reviewFilter"
              :options="[
                { label: `全部 (${files.length})`, value: 'all' },
                { label: `待审核 (${reviewCounts.pending})`, value: 'pending' },
                { label: `已通过 (${reviewCounts.approved})`, value: 'approved' },
                { label: `需修改 (${reviewCounts.revision})`, value: 'revision_required' },
              ]"
            />
          </div>

          <div class="tca-toolbar-right">
            <a-button :disabled="!bookId" :loading="uploading" @click="triggerBatchUpload">
              <template #icon><CloudUploadOutlined /></template>
              批量上传 (.md / .json)
            </a-button>
            <a-button type="primary" :disabled="!bookId" @click="openNewModal">
              <template #icon><PlusOutlined /></template>
              新增文档
            </a-button>
            <input
              ref="batchInputRef"
              type="file"
              multiple
              accept=".md,.json,.txt"
              style="display: none"
              @change="handleBatchFiles"
            />
          </div>
        </div>

        <a-table
          class="tca-table"
          :columns="activeColumns"
          :data-source="treeTableData"
          :loading="loading"
          v-model:expandedRowKeys="expandedRowKeys"
          row-key="rowKey"
          size="middle"
          :pagination="false"
          :row-class-name="(record: any) => (record.isGroup ? 'tca-group-row' : '')"
          :locale="{ emptyText: bookId ? '当前筛选下暂无内容，可点击右上角新增或批量上传' : '请先选择教材' }"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="record.isGroup">
              <template v-if="column.key === 'id'">
                <div class="tca-group-cell">
                  <span class="tca-group-name">{{ record.title }}</span>
                  <span class="tca-group-count">{{ record.children?.length || 0 }} 项</span>
                </div>
              </template>
              <template v-else-if="column.key === 'review'">
                <span v-if="record.groupSummary" class="tca-group-summary">{{ record.groupSummary }}</span>
              </template>
            </template>
            <template v-else>
              <template v-if="column.key === 'id'">
                <div v-if="activeTab === 'podcast'" class="tca-podcast-cell">
                  <img
                    v-if="record.coverUrl"
                    :src="record.coverUrl"
                    :alt="record.lessonTitle"
                    class="tca-podcast-cover"
                    loading="lazy"
                  />
                  <div v-else class="tca-podcast-cover tca-podcast-cover-empty">播</div>
                  <div class="tca-doc-cell">
                    <div class="tca-doc-title-row">
                      <span class="tca-doc-name">{{ record.lessonTitle }}</span>
                      <span v-if="record.duration" class="tca-duration-pill">{{ record.duration }}</span>
                      <span v-if="record.srtfile" class="tca-srt-pill">字幕</span>
                    </div>
                    <span class="tca-doc-id">EP #{{ record.id }}</span>
                  </div>
                </div>
                <div v-else class="tca-doc-cell">
                  <span class="tca-doc-name">{{ record.lessonTitle }}</span>
                  <span class="tca-doc-id">{{ record.id }}</span>
                </div>
              </template>
              <template v-else-if="column.key === 'audio'">
                <audio
                  v-if="record.audioPlayUrl"
                  controls
                  preload="none"
                  class="tca-audio-player"
                  :src="record.audioPlayUrl"
                />
                <span v-else class="tca-muted">未配置音频</span>
              </template>
              <template v-else-if="column.key === 'rev'">
                <span class="tca-rev-badge">v{{ record.rev }}</span>
              </template>
              <template v-else-if="column.key === 'size'">
                <span class="tca-num-text">{{ formatSize(record.size) }}</span>
              </template>
              <template v-else-if="column.key === 'review'">
                <span class="tca-status-pill" :class="`is-${reviewBadge(record.id).state}`">
                  <span class="tca-status-dot"></span>
                  {{ reviewBadge(record.id).label }}
                </span>
              </template>
              <template v-else-if="column.key === 'updatedBy'">
                <span class="tca-muted">{{ record.updatedBy || '-' }}</span>
              </template>
              <template v-else-if="column.key === 'updatedAt'">
                <span class="tca-muted tca-num-text">{{ formatTime(record.updatedAt) }}</span>
              </template>
              <template v-else-if="column.key === 'action'">
                <div class="tca-row-actions">
                  <a-button v-if="activeTab === 'podcast'" size="small" type="link" @click="openPodcastMediaModal(record.id)">
                    媒体
                  </a-button>
                  <a-button size="small" type="link" @click="openEditModal(record.id)">
                    {{ activeTab === 'podcast' ? '台词' : '编辑' }}
                  </a-button>
                  <a-button size="small" type="link" @click="openVersions(record.id)">历史</a-button>
                  <a-button size="small" type="link" @click="openReview(record.id)">审核</a-button>
                  <a-popconfirm title="确认删除该文档？（会先归档历史版本）" @confirm="handleDelete(record.id)">
                    <a-button size="small" type="link" danger>删除</a-button>
                  </a-popconfirm>
                </div>
              </template>
            </template>
          </template>
        </a-table>
      </template>

      <!-- 全书知识图谱治理视图 -->
      <template v-else>
        <div class="tca-toolbar">
          <div class="tca-toolbar-left">
            <span class="tca-section-heading">全书知识图谱概览与快照恢复</span>
          </div>
          <div class="tca-toolbar-right">
            <a-button @click="openUserGraph">
              <template #icon><ExportOutlined /></template>
              在用户端查看 2D/3D 图谱
            </a-button>
            <a-button type="primary" :disabled="!bookId" :loading="uploading" @click="triggerGraphUpload">
              <template #icon><CloudUploadOutlined /></template>
              导入 graph.json
            </a-button>
            <input
              ref="graphInputRef"
              type="file"
              accept=".json"
              style="display: none"
              @change="handleGraphUpload"
            />
          </div>
        </div>

        <div class="tca-graph-stats">
          <div class="tca-stat-card">
            <div class="tca-stat-label">当前协同版本</div>
            <div class="tca-stat-value">v{{ graphData?.docVersion ?? 0 }}</div>
          </div>
          <div class="tca-stat-card">
            <div class="tca-stat-label">图谱实体数</div>
            <div class="tca-stat-value">{{ graphData?.entities?.length ?? 0 }}</div>
          </div>
          <div class="tca-stat-card">
            <div class="tca-stat-label">图谱关系数</div>
            <div class="tca-stat-value">{{ graphData?.relations?.length ?? 0 }}</div>
          </div>
          <div class="tca-stat-card">
            <div class="tca-stat-label">可恢复快照</div>
            <div class="tca-stat-value">{{ snapshots.length }}</div>
          </div>
        </div>

        <div class="tca-sub-heading">整书快照列表（恢复前会自动留存 pre-restore 备份）</div>
        <a-table
          class="tca-table"
          :columns="snapshotColumns"
          :data-source="snapshots"
          :loading="loading"
          row-key="id"
          size="middle"
          :pagination="false"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'label'">
              <a-tag :color="record.label === 'initial' ? 'blue' : 'default'">{{ record.label }}</a-tag>
            </template>
            <template v-else-if="column.key === 'createdAt'">
              <span class="tca-muted tca-num-text">{{ formatTime(record.createdAt) }}</span>
            </template>
            <template v-else-if="column.key === 'action'">
              <a-popconfirm
                :title="`确认恢复到快照「${record.label}」？（恢复前会自动备份当前图谱）`"
                @confirm="handleRestoreSnapshot(record.label)"
              >
                <a-button size="small" type="link">恢复此快照</a-button>
              </a-popconfirm>
            </template>
          </template>
        </a-table>

        <div class="tca-sub-heading">最近协同修改记录（graph_ops）</div>
        <a-table
          class="tca-table"
          :columns="graphOpColumns"
          :data-source="graphOps"
          :loading="loading"
          row-key="id"
          size="small"
          :pagination="{ pageSize: 10 }"
          :locale="{ emptyText: '暂无协同编辑记录' }"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'docVersion'">
              <span class="tca-rev-badge">v{{ record.docVersion }}</span>
            </template>
            <template v-else-if="column.key === 'op'">
              <span class="tca-muted">{{ describeGraphOp(record.op) }}</span>
            </template>
            <template v-else-if="column.key === 'createdAt'">
              <span class="tca-muted tca-num-text">{{ formatTime(record.createdAt) }}</span>
            </template>
          </template>
        </a-table>
      </template>
    </div>

    <!-- 文档编辑弹窗 -->
    <a-modal
      v-model:open="editModal.open"
      :title="editModal.isNew ? `新增${tabLabel(activeTab)}` : `编辑 — ${docDisplayTitle(editModal.id)}`"
      width="860px"
      :confirm-loading="editModal.saving"
      ok-text="保存修改"
      @ok="handleSaveEdit(false)"
    >
      <a-form layout="vertical">
        <a-form-item label="文档 ID（通常为课时 ID）" required>
          <a-input v-model:value="editModal.id" :disabled="!editModal.isNew" placeholder="例如 7989338958046233662" />
        </a-form-item>
        <a-form-item label="正文内容（Markdown 或 JSON）" required>
          <a-textarea
            v-model:value="editModal.content"
            :rows="18"
            style="font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 13px"
          />
        </a-form-item>
      </a-form>
      <a-alert
        v-if="editModal.conflict"
        type="warning"
        show-icon
        message="检测到版本冲突：其他人已更新此文档"
        description="您可以点击「强制覆盖」保存当前内容，或取消后重新打开查看最新内容。"
      >
        <template #action>
          <a-button size="small" danger @click="handleSaveEdit(true)">强制覆盖</a-button>
        </template>
      </a-alert>
    </a-modal>

    <TextbookVersionModal
      v-model:open="versionModal.open"
      :book-id="bookId"
      :type="activeTab === 'graph' ? 'kp' : activeTab"
      :doc-id="versionModal.docId"
      @rolled-back="reloadCurrent"
    />

    <TextbookReviewDrawer
      v-model:open="reviewDrawer.open"
      :book-id="bookId"
      :content-type="reviewDrawer.contentType"
      :content-id="reviewDrawer.contentId"
      :content-title="reviewDrawer.contentTitle"
      @updated="loadReviewSummary"
    />

    <!-- 播客音频 / 封面 / 字幕管理弹窗 -->
    <a-modal
      v-model:open="podcastModal.open"
      width="700px"
      :confirm-loading="podcastModal.saving"
      ok-text="保存媒体配置"
      cancel-text="取消"
      @ok="handleSavePodcastMedia"
    >
      <template #title>
        <div class="tca-modal-head">
          <span class="tca-modal-title">播客媒体与剧集配置</span>
          <span class="tca-modal-desc">剧集 ID：{{ podcastModal.form.id }}（上传音频、封面或字幕将立即同步至用户端）</span>
        </div>
      </template>

      <div class="tca-modal-body">
        <div class="tca-form-section">
          <div class="tca-form-section-title">剧集信息</div>
          <a-form layout="vertical" class="tca-compact-form">
            <div class="tca-form-grid-2">
              <a-form-item label="播客标题" required>
                <a-input v-model:value="podcastModal.form.title" placeholder="输入剧集标题" />
              </a-form-item>
              <a-form-item label="所属项目 / 单元">
                <a-input v-model:value="podcastModal.form.category" placeholder="例如：项目一 了解民用航空运输常识" />
              </a-form-item>
            </div>
            <div class="tca-form-grid-2">
              <a-form-item label="音频时长">
                <a-input v-model:value="podcastModal.form.duration" placeholder="例如：03:15" />
              </a-form-item>
              <a-form-item label="发布日期">
                <a-input v-model:value="podcastModal.form.publishDate" placeholder="例如：2026-11-26" />
              </a-form-item>
            </div>
            <a-form-item label="内容简介" style="margin-bottom: 0">
              <a-textarea v-model:value="podcastModal.form.description" :rows="2" />
            </a-form-item>
          </a-form>
        </div>

        <div class="tca-form-section">
          <div class="tca-form-section-title">媒体文件（音频 / 封面 / 字幕）</div>
          <div class="tca-media-stack">
            <!-- 音频 -->
            <div class="tca-media-row">
              <div class="tca-media-info">
                <div class="tca-upload-title">播客音频 (.mp3 / .wav)</div>
                <a-input v-model:value="podcastModal.form.audioUrl" size="small" placeholder="音频 URL 或相对路径" />
                <audio
                  v-if="resolvePodcastMediaUrl(podcastModal.form.audioUrl)"
                  controls
                  preload="none"
                  class="tca-audio-player-wide"
                  :src="resolvePodcastMediaUrl(podcastModal.form.audioUrl)"
                />
              </div>
              <a-button size="small" :loading="podcastModal.uploading === 'audio'" @click="triggerPodcastMediaUpload('audio')">
                <template #icon><CloudUploadOutlined /></template>
                上传音频
              </a-button>
            </div>

            <!-- 封面 -->
            <div class="tca-media-row">
              <div class="tca-media-cover-wrap">
                <img
                  v-if="resolvePodcastMediaUrl(podcastModal.form.cover)"
                  :src="resolvePodcastMediaUrl(podcastModal.form.cover)"
                  class="tca-podcast-cover-lg"
                />
                <div v-else class="tca-podcast-cover-lg tca-podcast-cover-empty">无封面</div>
              </div>
              <div class="tca-media-info">
                <div class="tca-upload-title">播客封面 (.png / .jpg / .webp)</div>
                <a-input v-model:value="podcastModal.form.cover" size="small" placeholder="封面 URL 或相对路径" />
              </div>
              <a-button size="small" :loading="podcastModal.uploading === 'cover'" @click="triggerPodcastMediaUpload('cover')">
                <template #icon><CloudUploadOutlined /></template>
                上传封面
              </a-button>
            </div>

            <!-- 字幕 -->
            <div class="tca-media-row">
              <div class="tca-media-info">
                <div class="tca-upload-title">字幕文件 (.srt)</div>
                <a-input v-model:value="podcastModal.form.srtfile" size="small" placeholder="字幕 URL 或相对路径" />
              </div>
              <a-button size="small" :loading="podcastModal.uploading === 'srt'" @click="triggerPodcastMediaUpload('srt')">
                <template #icon><CloudUploadOutlined /></template>
                上传字幕
              </a-button>
            </div>
          </div>

          <input ref="podcastAudioInputRef" type="file" accept=".mp3,.wav,.m4a,.ogg" style="display: none" @change="handlePodcastMediaFile('audio', $event)" />
          <input ref="podcastCoverInputRef" type="file" accept="image/*" style="display: none" @change="handlePodcastMediaFile('cover', $event)" />
          <input ref="podcastSrtInputRef" type="file" accept=".srt,.vtt,.txt" style="display: none" @change="handlePodcastMediaFile('srt', $event)" />
        </div>
      </div>
    </a-modal>

    <!-- 新增/维护教材弹窗 -->
    <a-modal
      v-model:open="bookModal.open"
      width="740px"
      :confirm-loading="bookModal.saving"
      ok-text="保存教材"
      cancel-text="取消"
      @ok="handleSaveBook"
    >
      <template #title>
        <div class="tca-modal-head">
          <span class="tca-modal-title">{{ bookModal.isNew ? '新增教材' : '维护教材信息' }}</span>
          <span class="tca-modal-desc">
            {{ bookModal.isNew ? '录入基础信息并可选上传目录/播客配置文件' : `教材 ID：${bookModal.form.bookId}` }}
          </span>
        </div>
      </template>

      <div class="tca-modal-body">
        <!-- 分区一：基础信息 -->
        <div class="tca-form-section">
          <div class="tca-form-section-title">基础信息</div>
          <a-form layout="vertical" class="tca-compact-form">
            <div class="tca-form-grid-2">
              <a-form-item label="教材 ID" required>
                <a-input
                  v-model:value="bookModal.form.bookId"
                  :disabled="!bookModal.isNew"
                  placeholder="19位数字或唯一标识，如 8521729778211954688"
                />
              </a-form-item>
              <a-form-item label="教材名称" required>
                <a-input v-model:value="bookModal.form.title" placeholder="例如：民航旅客运输（第2版）" />
              </a-form-item>
            </div>

            <div class="tca-form-grid-3">
              <a-form-item label="所属分类">
                <a-input v-model:value="bookModal.form.category" placeholder="如：民航 / 无人机" />
              </a-form-item>
              <a-form-item label="作者 / 编著">
                <a-input v-model:value="bookModal.form.author" placeholder="选填" />
              </a-form-item>
              <a-form-item label="用户端可见">
                <div class="tca-switch-row">
                  <a-switch v-model:checked="bookModal.form.enabled" />
                  <span class="tca-switch-label">{{ bookModal.form.enabled ? '已开放' : '暂不开放' }}</span>
                </div>
              </a-form-item>
            </div>

            <a-form-item label="教材简介" style="margin-bottom: 0">
              <a-textarea
                v-model:value="bookModal.form.description"
                :rows="2"
                placeholder="简要说明本教材的适用专业与核心内容"
              />
            </a-form-item>
          </a-form>
        </div>

        <!-- 分区二：目录与播客配置 -->
        <div class="tca-form-section">
          <div class="tca-form-section-head">
            <span class="tca-form-section-title">目录与播客配置（可选）</span>
            <span class="tca-form-section-tip">支持直接导入 JSON 文件，留空则保留现有配置</span>
          </div>

          <div class="tca-upload-grid">
            <div class="tca-upload-card" :class="{ 'is-loaded': !!bookModal.form.catalog.trim() }">
              <div class="tca-upload-card-top">
                <div>
                  <div class="tca-upload-title">课程目录 (catalog.json)</div>
                  <div class="tca-upload-meta">{{ catalogStatusText }}</div>
                </div>
                <a-space :size="4">
                  <a-button size="small" @click="triggerBookJson('catalog')">
                    <template #icon><CloudUploadOutlined /></template>
                    导入文件
                  </a-button>
                  <a-button
                    v-if="bookModal.form.catalog.trim()"
                    size="small"
                    type="text"
                    danger
                    @click="bookModal.form.catalog = ''"
                  >
                    清空
                  </a-button>
                </a-space>
              </div>
              <a-button
                size="small"
                type="link"
                class="tca-toggle-raw"
                @click="bookModal.showCatalogRaw = !bookModal.showCatalogRaw"
              >
                {{ bookModal.showCatalogRaw ? '收起 JSON 源码' : '手动粘贴 / 查看 JSON' }}
              </a-button>
              <a-textarea
                v-if="bookModal.showCatalogRaw"
                v-model:value="bookModal.form.catalog"
                :rows="5"
                placeholder="粘贴 catalog.json 内容"
                style="font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; margin-top: 8px"
              />
            </div>

            <div class="tca-upload-card" :class="{ 'is-loaded': !!bookModal.form.podcasts.trim() }">
              <div class="tca-upload-card-top">
                <div>
                  <div class="tca-upload-title">播客清单 (podcasts.json)</div>
                  <div class="tca-upload-meta">{{ podcastsStatusText }}</div>
                </div>
                <a-space :size="4">
                  <a-button size="small" @click="triggerBookJson('podcasts')">
                    <template #icon><CloudUploadOutlined /></template>
                    导入文件
                  </a-button>
                  <a-button
                    v-if="bookModal.form.podcasts.trim()"
                    size="small"
                    type="text"
                    danger
                    @click="bookModal.form.podcasts = ''"
                  >
                    清空
                  </a-button>
                </a-space>
              </div>
              <a-button
                size="small"
                type="link"
                class="tca-toggle-raw"
                @click="bookModal.showPodcastsRaw = !bookModal.showPodcastsRaw"
              >
                {{ bookModal.showPodcastsRaw ? '收起 JSON 源码' : '手动粘贴 / 查看 JSON' }}
              </a-button>
              <a-textarea
                v-if="bookModal.showPodcastsRaw"
                v-model:value="bookModal.form.podcasts"
                :rows="5"
                placeholder="粘贴 podcasts.json 内容"
                style="font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; margin-top: 8px"
              />
            </div>
          </div>

          <input
            ref="catalogFileInputRef"
            type="file"
            accept=".json"
            style="display: none"
            @change="handleBookJsonUpload('catalog', $event)"
          />
          <input
            ref="podcastsFileInputRef"
            type="file"
            accept=".json"
            style="display: none"
            @change="handleBookJsonUpload('podcasts', $event)"
          />
        </div>
      </div>
    </a-modal>

    <!-- AI 资源上线模块开关弹窗 -->
    <a-modal
      v-model:open="modulesModal.open"
      width="680px"
      :confirm-loading="modulesModal.saving"
      ok-text="保存开关配置"
      cancel-text="取消"
      @ok="handleSaveModules"
    >
      <template #title>
        <div class="tca-modal-head">
          <span class="tca-modal-title">AI 资源上线模块开关</span>
          <span class="tca-modal-desc">
            {{ currentBook?.title || '' }}（{{ bookId }}）· 判定规则：库里有数据 + 开关打开 = 对外已上线
          </span>
        </div>
      </template>

      <div class="tca-modal-body">
        <a-alert
          v-if="currentBook && !currentBook.enabled"
          type="warning"
          show-icon
          style="margin-bottom: 12px"
          message="当前教材处于「暂不开放」状态，外部电子书平台查询时所有模块均视为未上线；如需开放请先在「维护教材」中开启用户端可见。"
        />

        <div class="tca-mod-switch-list">
          <div v-for="m in currentModuleStates" :key="m.code" class="tca-mod-switch-row">
            <div class="tca-mod-switch-info">
              <div class="tca-mod-switch-name-row">
                <span class="tca-mod-switch-name">{{ m.name }}</span>
                <span class="tca-mod-switch-code">{{ m.code }}</span>
                <a-tag
                  :color="
                    currentBook?.enabled && m.hasData && modulesModal.selected.includes(m.code)
                      ? 'success'
                      : m.hasData
                        ? 'warning'
                        : 'default'
                  "
                >
                  {{
                    currentBook?.enabled && m.hasData && modulesModal.selected.includes(m.code)
                      ? '对外上线'
                      : m.hasData
                        ? '有数据未上线'
                        : '库里暂无数据'
                  }}
                </a-tag>
              </div>
              <div class="tca-mod-switch-meta">
                <template v-if="m.code === 'self-learning'">
                  <span v-if="currentBook?.boundChatApp">
                    已绑定伴学应用：{{ currentBook.boundChatApp.appName || currentBook.boundChatApp.appId }}
                    （appId: {{ currentBook.boundChatApp.appId }}，knowledgeId: {{ currentBook.boundChatApp.knowledgeId }}）
                  </span>
                  <span v-else>尚未完成教材索引构建或未绑定启用中的教材伴学应用</span>
                </template>
                <template v-else>
                  库内资源数：{{ m.count }}
                </template>
              </div>
            </div>
            <a-switch
              :checked="modulesModal.selected.includes(m.code)"
              @change="(checked: boolean) => toggleModuleSwitch(m.code, checked)"
            />
          </div>
        </div>

        <div class="tca-mod-api-hint">
          <div class="tca-mod-api-title">外部电子书平台消费端检查接口：</div>
          <code>GET /jeecg-boot/airag/textbook/content/modules/check?bookId={{ bookId }}&amp;includeLessons=true</code>
          <div style="margin-top: 4px">
            <code>GET /jeecg-boot/airag/textbook/content/modules/batch?bookIds={{ bookId }}</code>
          </div>
        </div>
      </div>
    </a-modal>
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, reactive, ref, watch } from 'vue';
  import { useRouter } from 'vue-router';
  import { message } from 'ant-design-vue';
  import {
    AppstoreOutlined,
    AuditOutlined,
    CloudUploadOutlined,
    EditOutlined,
    ExportOutlined,
    PlusOutlined,
    ReloadOutlined,
  } from '@ant-design/icons-vue';
  import {
    batchImportTextbookFiles,
    deleteTextbookFile,
    fetchGraphData,
    fetchGraphOps,
    fetchGraphSnapshots,
    fetchReviewSummary,
    fetchTextbookBookDetail,
    fetchTextbookBooks,
    fetchTextbookFile,
    fetchTextbookFiles,
    importGraphJson,
    restoreGraphSnapshot,
    saveTextbookBook,
    saveTextbookFile,
    saveTextbookModules,
    TEXTBOOK_AI_MODULE_DEFS,
    type ContentFileItem,
    type GraphData,
    type ReviewContentType,
    type ReviewRecord,
    type TextbookAiModuleCode,
    type TextbookBookDetail,
    type TextbookBookItem,
    type TextbookContentType,
    type TextbookModuleState,
  } from '../TextbookPortal.api';
  import { useUserStore } from '/@/store/modules/user';
  import { uploadUrl } from '/@/api/common/api';
  import { getFileAccessHttpUrl } from '/@/utils/common/compUtils';
  import { resolvePodcastAssetUrl } from '../user-portal/utils/podcastAsset';
  import TextbookVersionModal from './components/TextbookVersionModal.vue';
  import TextbookReviewDrawer from './components/TextbookReviewDrawer.vue';

  const router = useRouter();
  const userStore = useUserStore();
  const books = ref<TextbookBookItem[]>([]);
  const bookId = ref('');
  const bookDetail = ref<TextbookBookDetail | null>(null);
  const activeTab = ref<TextbookContentType | 'graph'>('ideology');
  const loading = ref(false);
  const uploading = ref(false);
  const files = ref<ContentFileItem[]>([]);
  const graphData = ref<GraphData | null>(null);
  const snapshots = ref<any[]>([]);
  const graphOps = ref<any[]>([]);
  const reviewMap = ref<Record<string, ReviewRecord>>({});
  const searchKeyword = ref('');
  const reviewFilter = ref<'all' | 'pending' | 'approved' | 'revision_required'>('all');
  const expandedRowKeys = ref<string[]>([]);

  const batchInputRef = ref<HTMLInputElement | null>(null);
  const graphInputRef = ref<HTMLInputElement | null>(null);
  const catalogFileInputRef = ref<HTMLInputElement | null>(null);
  const podcastsFileInputRef = ref<HTMLInputElement | null>(null);
  const podcastAudioInputRef = ref<HTMLInputElement | null>(null);
  const podcastCoverInputRef = ref<HTMLInputElement | null>(null);
  const podcastSrtInputRef = ref<HTMLInputElement | null>(null);

  const tabList: { key: TextbookContentType | 'graph'; label: string; unit: string; color: string }[] = [
    { key: 'ideology', label: '课程思政', unit: '篇', color: '#ec4899' },
    { key: 'kp', label: '知识点 (KP)', unit: '课', color: '#6366f1' },
    { key: 'podcast', label: '教材播客', unit: '集', color: '#10b981' },
    { key: 'card', label: '知识卡片', unit: '组', color: '#06b6d4' },
    { key: 'graph', label: '全书知识图谱', unit: '节点', color: '#3b82f6' },
  ];

  const fileColumns = [
    { title: '课时 / 文档名称', dataIndex: 'id', key: 'id' },
    { title: '版本', dataIndex: 'rev', key: 'rev', width: 84 },
    { title: '字数', dataIndex: 'size', key: 'size', width: 96 },
    { title: '审核状态', key: 'review', width: 112 },
    { title: '更新人', dataIndex: 'updatedBy', key: 'updatedBy', width: 110 },
    { title: '更新时间', dataIndex: 'updatedAt', key: 'updatedAt', width: 168 },
    { title: '操作', key: 'action', width: 204, align: 'right' as const },
  ];

  const podcastColumns = [
    { title: '剧集 / 封面', dataIndex: 'id', key: 'id' },
    { title: '音频试听', key: 'audio', width: 240 },
    { title: '台词版本', dataIndex: 'rev', key: 'rev', width: 84 },
    { title: '审核状态', key: 'review', width: 106 },
    { title: '更新时间', dataIndex: 'updatedAt', key: 'updatedAt', width: 158 },
    { title: '操作', key: 'action', width: 230, align: 'right' as const },
  ];

  const activeColumns = computed(() => (activeTab.value === 'podcast' ? podcastColumns : fileColumns));

  function resolvePodcastMediaUrl(path?: string) {
    if (!path) return '';
    const oss = resolvePodcastAssetUrl(path);
    if (oss) return oss;
    return getFileAccessHttpUrl(path);
  }

  const snapshotColumns = [
    { title: '快照标识', dataIndex: 'label', key: 'label', width: 160 },
    { title: '说明', dataIndex: 'note', key: 'note' },
    { title: '实体数', dataIndex: 'entityCount', key: 'entityCount', width: 96 },
    { title: '关系数', dataIndex: 'relationCount', key: 'relationCount', width: 96 },
    { title: '创建人', dataIndex: 'createdBy', key: 'createdBy', width: 110 },
    { title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: 170 },
    { title: '操作', key: 'action', width: 120, align: 'right' as const },
  ];

  const graphOpColumns = [
    { title: '版本', dataIndex: 'docVersion', key: 'docVersion', width: 84 },
    { title: '操作人', dataIndex: 'actorName', key: 'actorName', width: 120 },
    { title: '变更摘要', dataIndex: 'op', key: 'op' },
    { title: '操作时间', dataIndex: 'createdAt', key: 'createdAt', width: 170 },
  ];

  function describeGraphOp(op: any) {
    if (!op || typeof op !== 'object') return '-';
    const kind = String(op.kind || '');
    const targetName = op.entity?.text || op.relation?.label || op.id || '';
    if (kind === 'entity.upsert') return `新增/修改实体：${targetName}`;
    if (kind === 'entity.delete') return `删除实体：${targetName}`;
    if (kind === 'relation.upsert') return `新增/修改关系：${targetName}`;
    if (kind === 'relation.delete') return `删除关系：${targetName}`;
    if (kind === 'import') return `全量导入（实体 ${op.entityCount ?? 0} / 关系 ${op.relationCount ?? 0}）`;
    if (kind.startsWith('restore:')) return `恢复快照 ${kind.slice(8)}`;
    return `${kind} ${targetName}`.trim() || JSON.stringify(op).slice(0, 80);
  }

  const bookOptions = computed(() =>
    books.value.map((b) => ({
      value: b.bookId,
      label: `${b.title || b.bookId} (${b.bookId})`,
    }))
  );

  const currentBook = computed(() => books.value.find((b) => b.bookId === bookId.value));

  function tileCount(key: string) {
    if (key === 'graph') return currentBook.value?.graphEntityCount ?? 0;
    return currentBook.value?.counts?.[key] ?? 0;
  }

  function tabLabel(key: string) {
    return tabList.find((t) => t.key === key)?.label || key;
  }

  const docMetaMap = computed(() => {
    const map: Record<string, { unit: string; lesson: string }> = {};
    const cat: any = bookDetail.value?.catalog;
    const units = Array.isArray(cat?.unitList) ? cat.unitList : [];
    for (const u of units) {
      const uName =
        [u.serialName, u.title].map((s: any) => String(s || '').trim()).filter(Boolean).join(' ') ||
        String(u.name || '').trim();
      for (const l of u.lessonList || []) {
        const lName =
          [l.serialName, l.title].map((s: any) => String(s || '').trim()).filter(Boolean).join(' ') ||
          String(l.name || '').trim();
        if (l.id) map[String(l.id)] = { unit: uName, lesson: lName || String(l.id) };
      }
    }
    const pods: any = bookDetail.value?.podcasts;
    const podList = Array.isArray(pods) ? pods : pods?.podcasts || [];
    for (const p of podList) {
      if (p?.id && p?.title) {
        map[`podcast:${p.id}`] = { unit: p.category || p.unitTitle || '', lesson: p.title };
      }
    }
    return map;
  });

  function docMeta(id: string) {
    if (activeTab.value === 'podcast' && docMetaMap.value[`podcast:${id}`]) {
      return docMetaMap.value[`podcast:${id}`];
    }
    return docMetaMap.value[id] || { unit: '', lesson: id };
  }

  function docDisplayTitle(id: string) {
    const m = docMeta(id);
    return m.unit ? `${m.unit} · ${m.lesson}` : m.lesson;
  }

  const reviewCounts = computed(() => {
    let pending = 0;
    let approved = 0;
    let revision = 0;
    for (const f of files.value) {
      const rec = reviewMap.value[f.id];
      if (!rec) pending++;
      else if (rec.status === 'approved') approved++;
      else revision++;
    }
    return { pending, approved, revision };
  });

  const filteredFiles = computed(() => {
    const q = searchKeyword.value.trim().toLowerCase();
    return files.value.filter((f) => {
      if (reviewFilter.value !== 'all') {
        const rec = reviewMap.value[f.id];
        if (reviewFilter.value === 'pending' && rec) return false;
        if (reviewFilter.value !== 'pending' && rec?.status !== reviewFilter.value) return false;
      }
      if (!q) return true;
      const meta = docMeta(f.id);
      return (
        f.id.toLowerCase().includes(q) ||
        meta.unit.toLowerCase().includes(q) ||
        meta.lesson.toLowerCase().includes(q)
      );
    });
  });

  function buildGroupSummary(children: ContentFileItem[]) {
    let approved = 0;
    let revision = 0;
    for (const c of children) {
      const r = reviewMap.value[c.id];
      if (r?.status === 'approved') approved++;
      else if (r?.status === 'revision_required') revision++;
    }
    const parts: string[] = [];
    if (approved) parts.push(`通过 ${approved}`);
    if (revision) parts.push(`需改 ${revision}`);
    return parts.join(' · ');
  }

  /** 按教材目录 unitList / podcasts 顺序构建树形表格数据 */
  const treeTableData = computed(() => {
    const fileMap = new Map<string, ContentFileItem>();
    for (const f of filteredFiles.value) fileMap.set(f.id, f);
    const used = new Set<string>();
    const rows: any[] = [];

    if (activeTab.value === 'podcast') {
      const pods: any = bookDetail.value?.podcasts;
      const podList = Array.isArray(pods) ? pods : pods?.podcasts || [];
      const unitBuckets = new Map<string, any[]>();
      for (const p of podList) {
        const id = String(p?.id || '');
        const file = fileMap.get(id);
        if (!file || used.has(id)) continue;
        used.add(id);
        const uName = String(p.category || p.unitTitle || '精选播客').trim() || '精选播客';
        if (!unitBuckets.has(uName)) unitBuckets.set(uName, []);
        unitBuckets.get(uName)!.push({
          ...file,
          rowKey: `doc:${file.id}`,
          lessonTitle: p.title || file.id,
          duration: p.duration || '',
          srtfile: p.srtfile || '',
          coverUrl: resolvePodcastMediaUrl(p.cover),
          audioPlayUrl: resolvePodcastMediaUrl(p.audioUrl),
        });
      }
      for (const [uName, children] of unitBuckets.entries()) {
        rows.push({
          rowKey: `unit:${uName}`,
          isGroup: true,
          title: uName,
          groupSummary: buildGroupSummary(children),
          children,
        });
      }
    } else {
      const cat: any = bookDetail.value?.catalog;
      const units = Array.isArray(cat?.unitList) ? cat.unitList : [];
      for (const u of units) {
        const uName =
          [u.serialName, u.title].map((s: any) => String(s || '').trim()).filter(Boolean).join(' ') ||
          String(u.name || '').trim() ||
          `单元 ${u.id}`;
        const children: any[] = [];
        for (const l of u.lessonList || []) {
          const lid = String(l.id || '');
          const file = fileMap.get(lid);
          if (!file || used.has(lid)) continue;
          used.add(lid);
          const lName =
            [l.serialName, l.title].map((s: any) => String(s || '').trim()).filter(Boolean).join(' ') ||
            String(l.name || '').trim() ||
            lid;
          children.push({
            ...file,
            rowKey: `doc:${file.id}`,
            lessonTitle: lName,
          });
        }
        if (children.length) {
          rows.push({
            rowKey: `unit:${u.id || uName}`,
            isGroup: true,
            title: uName,
            groupSummary: buildGroupSummary(children),
            children,
          });
        }
      }
    }

    const leftovers = filteredFiles.value
      .filter((f) => !used.has(f.id))
      .map((f) => ({
        ...f,
        rowKey: `doc:${f.id}`,
        lessonTitle: docMeta(f.id).lesson,
      }));
    if (leftovers.length) {
      if (rows.length) {
        rows.push({
          rowKey: 'unit:__other__',
          isGroup: true,
          title: '未归类文档',
          groupSummary: buildGroupSummary(leftovers),
          children: leftovers,
        });
      } else {
        rows.push(...leftovers);
      }
    }
    return rows;
  });

  watch(
    treeTableData,
    (rows) => {
      expandedRowKeys.value = rows.filter((r) => r.isGroup).map((r) => r.rowKey);
    },
    { immediate: true }
  );

  const podcastModal = reactive({
    open: false,
    saving: false,
    uploading: '' as '' | 'audio' | 'cover' | 'srt',
    form: {
      id: '',
      title: '',
      category: '',
      duration: '',
      publishDate: '',
      description: '',
      audioUrl: '',
      cover: '',
      srtfile: '',
    },
  });

  function openPodcastMediaModal(id: string) {
    const pods: any = bookDetail.value?.podcasts;
    const list: any[] = Array.isArray(pods) ? pods : pods?.podcasts || [];
    const existing = list.find((p) => String(p?.id) === String(id)) || {};
    podcastModal.form = {
      id: String(id),
      title: String(existing.title || docDisplayTitle(id)),
      category: String(existing.category || existing.unitTitle || ''),
      duration: String(existing.duration || ''),
      publishDate: String(existing.publishDate || ''),
      description: String(existing.description || ''),
      audioUrl: String(existing.audioUrl || ''),
      cover: String(existing.cover || ''),
      srtfile: String(existing.srtfile || ''),
    };
    podcastModal.open = true;
  }

  function triggerPodcastMediaUpload(kind: 'audio' | 'cover' | 'srt') {
    if (kind === 'audio') podcastAudioInputRef.value?.click();
    else if (kind === 'cover') podcastCoverInputRef.value?.click();
    else podcastSrtInputRef.value?.click();
  }

  async function handlePodcastMediaFile(kind: 'audio' | 'cover' | 'srt', event: Event) {
    const input = event.target as HTMLInputElement;
    const f = input.files?.[0];
    input.value = '';
    if (!f) return;
    podcastModal.uploading = kind;
    try {
      const fd = new FormData();
      fd.append('file', f);
      fd.append('biz', `textbook-podcast/${bookId.value || 'common'}`);
      const headers: Record<string, string> = {};
      if (userStore.getToken) headers['X-Access-Token'] = String(userStore.getToken);
      const res = await fetch(uploadUrl, { method: 'POST', headers, body: fd });
      const data = await res.json();
      if (!res.ok || data?.success === false || !data?.message) {
        throw new Error(data?.message || `上传失败（HTTP ${res.status}）`);
      }
      if (kind === 'audio') podcastModal.form.audioUrl = data.message;
      else if (kind === 'cover') podcastModal.form.cover = data.message;
      else podcastModal.form.srtfile = data.message;
      message.success(`已上传 ${f.name}`);
    } catch (e: any) {
      message.error(e?.message || '上传失败');
    } finally {
      podcastModal.uploading = '';
    }
  }

  async function handleSavePodcastMedia() {
    if (!podcastModal.form.title.trim()) {
      message.warning('播客标题不能为空');
      return;
    }
    if (!currentBook.value) return;
    podcastModal.saving = true;
    try {
      const rawPods: any = bookDetail.value?.podcasts;
      const list: any[] = Array.isArray(rawPods)
        ? rawPods.map((p: any) => ({ ...p }))
        : Array.isArray(rawPods?.podcasts)
          ? rawPods.podcasts.map((p: any) => ({ ...p }))
          : [];
      const idx = list.findIndex((p) => String(p?.id) === String(podcastModal.form.id));
      const updated = {
        ...(idx >= 0 ? list[idx] : { id: Number(podcastModal.form.id) || podcastModal.form.id }),
        title: podcastModal.form.title.trim(),
        category: podcastModal.form.category.trim(),
        duration: podcastModal.form.duration.trim(),
        publishDate: podcastModal.form.publishDate.trim(),
        description: podcastModal.form.description.trim(),
        audioUrl: podcastModal.form.audioUrl.trim(),
        cover: podcastModal.form.cover.trim(),
        srtfile: podcastModal.form.srtfile.trim(),
      };
      if (idx >= 0) list[idx] = updated;
      else list.push(updated);

      const nextPodcastsPayload = Array.isArray(rawPods) || !rawPods ? list : { ...rawPods, podcasts: list };
      await saveTextbookBook({
        bookId: currentBook.value.bookId,
        title: currentBook.value.title,
        category: currentBook.value.category,
        author: currentBook.value.author,
        description: currentBook.value.description,
        enabled: currentBook.value.enabled,
        podcasts: nextPodcastsPayload,
      });
      message.success('播客媒体配置已保存');
      podcastModal.open = false;
      await reloadCurrent();
    } catch (e: any) {
      message.error(e?.message || '保存失败');
    } finally {
      podcastModal.saving = false;
    }
  }

  const bookModal = reactive({
    open: false,
    isNew: true,
    saving: false,
    showCatalogRaw: false,
    showPodcastsRaw: false,
    form: { bookId: '', title: '', category: '', author: '', description: '', enabled: true, catalog: '', podcasts: '' },
  });

  const catalogStatusText = computed(() => {
    const raw = bookModal.form.catalog.trim();
    if (!raw) return bookModal.isNew ? '未导入（可稍后补充）' : '留空将保留现有目录';
    try {
      const parsed = JSON.parse(raw);
      const units = Array.isArray(parsed?.unitList) ? parsed.unitList : Array.isArray(parsed) ? parsed : [];
      const lessons = units.reduce((sum: number, u: any) => sum + (Array.isArray(u?.lessonList) ? u.lessonList.length : 0), 0);
      return `已解析：${units.length} 个单元 · ${lessons} 个课时`;
    } catch {
      return 'JSON 格式有误，请检查';
    }
  });

  const podcastsStatusText = computed(() => {
    const raw = bookModal.form.podcasts.trim();
    if (!raw) return bookModal.isNew ? '未导入（可稍后补充）' : '留空将保留现有播客清单';
    try {
      const parsed = JSON.parse(raw);
      const list = Array.isArray(parsed) ? parsed : Array.isArray(parsed?.podcasts) ? parsed.podcasts : [];
      return `已解析：${list.length} 集播客`;
    } catch {
      return 'JSON 格式有误，请检查';
    }
  });

  function triggerBookJson(kind: 'catalog' | 'podcasts') {
    if (kind === 'catalog') catalogFileInputRef.value?.click();
    else podcastsFileInputRef.value?.click();
  }

  async function handleBookJsonUpload(kind: 'catalog' | 'podcasts', event: Event) {
    const input = event.target as HTMLInputElement;
    const f = input.files?.[0];
    input.value = '';
    if (!f) return;
    try {
      const text = await f.text();
      JSON.parse(text);
      bookModal.form[kind] = text;
      message.success(`已导入 ${f.name}`);
    } catch {
      message.error(`${f.name} 不是合法的 JSON 文件`);
    }
  }

  function openBookModal(isNew: boolean) {
    bookModal.isNew = isNew;
    bookModal.showCatalogRaw = false;
    bookModal.showPodcastsRaw = false;
    if (isNew || !currentBook.value) {
      bookModal.form = { bookId: '', title: '', category: '', author: '', description: '', enabled: true, catalog: '', podcasts: '' };
    } else {
      const b = currentBook.value;
      bookModal.form = {
        bookId: b.bookId,
        title: b.title || '',
        category: b.category || '',
        author: b.author || '',
        description: b.description || '',
        enabled: b.enabled !== false,
        catalog: '',
        podcasts: '',
      };
    }
    bookModal.open = true;
  }

  async function handleSaveBook() {
    if (!bookModal.form.bookId.trim() || !bookModal.form.title.trim()) {
      message.warning('教材 ID 与名称不能为空');
      return;
    }
    bookModal.saving = true;
    try {
      await saveTextbookBook({
        bookId: bookModal.form.bookId.trim(),
        title: bookModal.form.title.trim(),
        category: bookModal.form.category.trim(),
        author: bookModal.form.author.trim(),
        description: bookModal.form.description.trim(),
        enabled: bookModal.form.enabled,
        catalog: bookModal.form.catalog.trim() || undefined,
        podcasts: bookModal.form.podcasts.trim() || undefined,
      });
      message.success('教材信息已保存');
      bookModal.open = false;
      const targetId = bookModal.form.bookId.trim();
      await loadBooks();
      bookId.value = targetId;
      await reloadCurrent();
    } catch (e: any) {
      message.error(e?.message || '保存教材失败');
    } finally {
      bookModal.saving = false;
    }
  }

  const currentModuleStates = computed<TextbookModuleState[]>(() => {
    if (currentBook.value?.modules?.length) {
      return currentBook.value.modules;
    }
    return TEXTBOOK_AI_MODULE_DEFS.map((d) => ({
      code: d.code,
      name: d.name,
      scope: d.scope,
      hasData: false,
      switchEnabled: true,
      online: false,
      count: 0,
    }));
  });

  function moduleStatusTooltip(m: TextbookModuleState): string {
    if (m.online) {
      return m.code === 'self-learning' && m.appId
        ? `已上线 · appId: ${m.appId} / knowledgeId: ${m.knowledgeId}`
        : `已上线 · 库内 ${m.count} 条数据`;
    }
    if (m.hasData && !m.switchEnabled) {
      return `库内有 ${m.count} 条数据，但开关已关闭（对外未上线）`;
    }
    return m.switchEnabled ? '开关已打开，但库内暂无数据（对外未上线）' : '开关关闭且库内无数据';
  }

  const modulesModal = reactive({
    open: false,
    saving: false,
    selected: [] as TextbookAiModuleCode[],
  });

  function openModulesModal() {
    if (!currentBook.value) return;
    const enabled = currentBook.value.enabledModules;
    modulesModal.selected = Array.isArray(enabled)
      ? [...enabled]
      : TEXTBOOK_AI_MODULE_DEFS.map((d) => d.code);
    modulesModal.open = true;
  }

  function toggleModuleSwitch(code: TextbookAiModuleCode, checked: boolean) {
    if (checked) {
      if (!modulesModal.selected.includes(code)) {
        modulesModal.selected = [...modulesModal.selected, code];
      }
    } else {
      modulesModal.selected = modulesModal.selected.filter((c) => c !== code);
    }
  }

  async function handleSaveModules() {
    if (!bookId.value) return;
    modulesModal.saving = true;
    try {
      await saveTextbookModules({
        bookId: bookId.value,
        enabledModules: modulesModal.selected,
      });
      message.success('AI 模块上线开关已保存');
      modulesModal.open = false;
      await loadBooks();
      await reloadCurrent();
    } catch (e: any) {
      message.error(e?.message || '保存 AI 模块开关失败');
    } finally {
      modulesModal.saving = false;
    }
  }

  async function copyExternalModulesUrl() {
    if (!bookId.value) return;
    const url = `${window.location.origin}/jeecgboot/airag/textbook/content/modules/check?bookId=${bookId.value}&includeLessons=true`;
    try {
      await navigator.clipboard.writeText(url);
      message.success('已复制消费端检查接口地址');
    } catch {
      message.info(url);
    }
  }

  const editModal = reactive({
    open: false,
    isNew: false,
    id: '',
    content: '',
    rev: null as number | null,
    saving: false,
    conflict: false,
  });

  const versionModal = reactive({ open: false, docId: '' });
  const reviewDrawer = reactive({
    open: false,
    contentType: 'ideology' as ReviewContentType,
    contentId: '',
    contentTitle: '',
  });

  async function loadBooks() {
    books.value = (await fetchTextbookBooks()) || [];
    if (!bookId.value && books.value.length) {
      bookId.value = books.value[0].bookId;
    }
  }

  function switchTab(key: TextbookContentType | 'graph') {
    if (activeTab.value === key) return;
    activeTab.value = key;
    searchKeyword.value = '';
    reviewFilter.value = 'all';
    reloadCurrent();
  }

  async function reloadCurrent() {
    if (!bookId.value) return;
    loading.value = true;
    try {
      bookDetail.value = await fetchTextbookBookDetail(bookId.value).catch(() => null);
      if (activeTab.value === 'graph') {
        const [g, snaps, ops] = await Promise.all([
          fetchGraphData(bookId.value),
          fetchGraphSnapshots(bookId.value),
          fetchGraphOps(bookId.value, 30).catch(() => []),
        ]);
        graphData.value = g;
        snapshots.value = Array.isArray(snaps) ? snaps : [];
        graphOps.value = Array.isArray(ops) ? ops : [];
      } else {
        files.value = (await fetchTextbookFiles(bookId.value, activeTab.value)) || [];
        await loadReviewSummary();
      }
    } catch (e: any) {
      message.error(e?.message || '加载数据失败');
    } finally {
      loading.value = false;
    }
  }

  async function loadReviewSummary() {
    if (!bookId.value || activeTab.value === 'graph') {
      reviewMap.value = {};
      return;
    }
    try {
      const res = await fetchReviewSummary(bookId.value, activeTab.value as ReviewContentType);
      const map: Record<string, ReviewRecord> = {};
      for (const item of res?.items || []) map[item.contentId] = item;
      reviewMap.value = map;
    } catch {
      reviewMap.value = {};
    }
  }

  function reviewBadge(docId: string) {
    const rec = reviewMap.value[docId];
    if (!rec) return { state: 'pending', label: '待审核' };
    return rec.status === 'approved'
      ? { state: 'approved', label: '已通过' }
      : { state: 'revision', label: '需修改' };
  }

  async function handleBookChange() {
    searchKeyword.value = '';
    reviewFilter.value = 'all';
    await reloadCurrent();
  }

  function openNewModal() {
    editModal.open = true;
    editModal.isNew = true;
    editModal.id = '';
    editModal.content = activeTab.value === 'card' || activeTab.value === 'podcast' ? '{}' : '';
    editModal.rev = null;
    editModal.conflict = false;
  }

  async function openEditModal(id: string) {
    if (activeTab.value === 'graph') return;
    try {
      const doc = await fetchTextbookFile(bookId.value, activeTab.value, id);
      editModal.open = true;
      editModal.isNew = false;
      editModal.id = doc.id;
      editModal.content = doc.content;
      editModal.rev = doc.rev;
      editModal.conflict = false;
    } catch (e: any) {
      message.error(e?.message || '读取文档失败');
    }
  }

  async function handleSaveEdit(force: boolean) {
    if (activeTab.value === 'graph') return;
    if (!editModal.id.trim()) {
      message.warning('请填写文档 ID');
      return;
    }
    editModal.saving = true;
    try {
      const res: any = await saveTextbookFile({
        bookId: bookId.value,
        type: activeTab.value,
        id: editModal.id.trim(),
        content: editModal.content,
        rev: editModal.rev,
        force,
      });
      if (res && res.code === 409) {
        editModal.conflict = true;
        return;
      }
      if (res && res.success === false) {
        message.error(res.message || '保存失败');
        return;
      }
      message.success('保存成功');
      editModal.open = false;
      await loadBooks();
      await reloadCurrent();
    } catch (e: any) {
      message.error(e?.message || '保存失败');
    } finally {
      editModal.saving = false;
    }
  }

  function triggerBatchUpload() {
    batchInputRef.value?.click();
  }

  async function handleBatchFiles(event: Event) {
    const input = event.target as HTMLInputElement;
    const fileList = Array.from(input.files || []);
    input.value = '';
    if (!fileList.length || activeTab.value === 'graph') return;
    uploading.value = true;
    try {
      const payloadFiles: { type: TextbookContentType; id: string; content: string }[] = [];
      for (const f of fileList) {
        const text = await f.text();
        const docId = f.name.replace(/\.(md|json|txt)$/i, '');
        payloadFiles.push({ type: activeTab.value, id: docId, content: text });
      }
      const res: any = await batchImportTextbookFiles({ bookId: bookId.value, files: payloadFiles });
      message.success(`批量导入完成：成功 ${res?.saved ?? payloadFiles.length} 条，失败 ${res?.failed ?? 0} 条`);
      await loadBooks();
      await reloadCurrent();
    } catch (e: any) {
      message.error(e?.message || '批量导入失败');
    } finally {
      uploading.value = false;
    }
  }

  function triggerGraphUpload() {
    graphInputRef.value?.click();
  }

  async function handleGraphUpload(event: Event) {
    const input = event.target as HTMLInputElement;
    const f = input.files?.[0];
    input.value = '';
    if (!f) return;
    uploading.value = true;
    try {
      const text = await f.text();
      await importGraphJson({ bookId: bookId.value, graph: text });
      message.success('知识图谱导入成功');
      await loadBooks();
      await reloadCurrent();
    } catch (e: any) {
      message.error(e?.message || '知识图谱导入失败');
    } finally {
      uploading.value = false;
    }
  }

  async function handleDelete(id: string) {
    if (activeTab.value === 'graph') return;
    try {
      await deleteTextbookFile(bookId.value, activeTab.value, id);
      message.success('已删除');
      await loadBooks();
      await reloadCurrent();
    } catch (e: any) {
      message.error(e?.message || '删除失败');
    }
  }

  async function handleRestoreSnapshot(label: string) {
    try {
      await restoreGraphSnapshot({ bookId: bookId.value, label });
      message.success(`已恢复到快照 ${label}`);
      await reloadCurrent();
    } catch (e: any) {
      message.error(e?.message || '恢复快照失败');
    }
  }

  function openVersions(id: string) {
    versionModal.docId = id;
    versionModal.open = true;
  }

  function openReview(id: string) {
    if (activeTab.value === 'graph') return;
    reviewDrawer.contentType = activeTab.value;
    reviewDrawer.contentId = id;
    reviewDrawer.contentTitle = docDisplayTitle(id);
    reviewDrawer.open = true;
  }

  function goUserPortal() {
    const target = bookId.value ? `/textbook-portal/home/${bookId.value}` : '/textbook-portal';
    window.open(target, '_blank', 'noopener,noreferrer');
  }

  function openUserGraph() {
    if (!bookId.value) return;
    window.open(`/textbook-portal/knowledge-graph/${bookId.value}`, '_blank', 'noopener,noreferrer');
  }

  function goReviewAdmin() {
    router.push('/super/airag/aitextbook/portal/TextbookReviewAdmin');
  }

  function formatSize(size?: number) {
    if (!size) return '0 字';
    return `${size.toLocaleString('zh-CN')} 字`;
  }

  function formatTime(iso?: string) {
    if (!iso) return '-';
    const d = new Date(iso);
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
  }

  onMounted(async () => {
    await loadBooks();
    await reloadCurrent();
  });
</script>

<style scoped>
  .tca-page {
    padding: 20px 24px 36px;
    background: #f5f7fb;
    min-height: calc(100vh - 84px);
    display: flex;
    flex-direction: column;
    gap: 16px;
  }

  .tca-header {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 16px;
    flex-wrap: wrap;
  }

  .tca-title {
    margin: 0;
    font-size: 22px;
    font-weight: 700;
    color: #0f172a;
    letter-spacing: -0.01em;
  }

  .tca-subtitle {
    margin: 4px 0 0;
    font-size: 13px;
    color: #64748b;
  }

  .tca-header-actions {
    display: flex;
    align-items: center;
    gap: 10px;
  }

  .tca-panel {
    background: #ffffff;
    border: 1px solid #e2e8f0;
    border-radius: 12px;
    box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
  }

  .tca-book-panel {
    padding: 16px 20px 18px;
    display: flex;
    flex-direction: column;
    gap: 14px;
  }

  .tca-book-bar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    flex-wrap: wrap;
  }

  .tca-book-picker {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
  }

  .tca-field-label {
    font-size: 13px;
    font-weight: 600;
    color: #334155;
  }

  .tca-book-select {
    width: 360px;
  }

  .tca-cat-tag {
    margin: 0;
    border-radius: 999px;
    padding: 0 10px;
  }

  .tca-module-grid {
    display: grid;
    grid-template-columns: repeat(5, minmax(0, 1fr));
    gap: 12px;
  }

  .tca-module-tile {
    text-align: left;
    background: #f8fafc;
    border: 1px solid #e2e8f0;
    border-radius: 10px;
    padding: 12px 14px;
    cursor: pointer;
    transition: all 0.16s ease;
  }

  .tca-module-tile:hover {
    background: #ffffff;
    border-color: #93c5fd;
    transform: translateY(-1px);
  }

  .tca-module-tile.is-active {
    background: #eff6ff;
    border-color: #2563eb;
    box-shadow: 0 0 0 1px rgba(37, 99, 235, 0.14);
  }

  .tca-tile-top {
    display: flex;
    align-items: center;
    gap: 7px;
    margin-bottom: 6px;
  }

  .tca-tile-dot {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    flex-shrink: 0;
  }

  .tca-tile-label {
    font-size: 13px;
    font-weight: 600;
    color: #334155;
  }

  .tca-module-tile.is-active .tca-tile-label {
    color: #1d4ed8;
  }

  .tca-tile-metric {
    display: flex;
    align-items: baseline;
    gap: 4px;
  }

  .tca-tile-num {
    font-size: 22px;
    font-weight: 700;
    color: #0f172a;
    font-variant-numeric: tabular-nums;
    line-height: 1.1;
  }

  .tca-tile-unit {
    font-size: 12px;
    color: #64748b;
  }

  .tca-online-bar {
    margin-top: 12px;
    padding-top: 12px;
    border-top: 1px dashed #e2e8f0;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    flex-wrap: wrap;
  }

  .tca-online-bar-left {
    display: flex;
    align-items: center;
    gap: 6px;
    flex-wrap: wrap;
  }

  .tca-online-bar-right {
    display: flex;
    align-items: center;
    gap: 4px;
  }

  .tca-online-title {
    font-size: 12px;
    font-weight: 600;
    color: #475569;
    margin-right: 4px;
  }

  .tca-online-tag {
    margin-inline-end: 0;
  }

  .tca-online-sub {
    opacity: 0.78;
    font-size: 11px;
    margin-left: 3px;
  }

  .tca-mod-switch-list {
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .tca-mod-switch-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 10px 12px;
    border: 1px solid #e2e8f0;
    border-radius: 8px;
    background: #f8fafc;
  }

  .tca-mod-switch-info {
    display: flex;
    flex-direction: column;
    gap: 4px;
    min-width: 0;
  }

  .tca-mod-switch-name-row {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
  }

  .tca-mod-switch-name {
    font-size: 14px;
    font-weight: 600;
    color: #0f172a;
  }

  .tca-mod-switch-code {
    font-size: 12px;
    color: #64748b;
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  }

  .tca-mod-switch-meta {
    font-size: 12px;
    color: #64748b;
    word-break: break-all;
  }

  .tca-mod-api-hint {
    margin-top: 14px;
    padding: 10px 12px;
    border-radius: 8px;
    background: #f1f5f9;
    font-size: 12px;
    color: #334155;
  }

  .tca-mod-api-title {
    font-weight: 600;
    margin-bottom: 4px;
  }

  .tca-main-panel {
    padding: 16px 20px 20px;
  }

  .tca-toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    flex-wrap: wrap;
    margin-bottom: 14px;
  }

  .tca-toolbar-left,
  .tca-toolbar-right {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
  }

  .tca-section-heading {
    font-size: 15px;
    font-weight: 600;
    color: #0f172a;
  }

  .tca-sub-heading {
    font-size: 13px;
    font-weight: 600;
    color: #475569;
    margin: 16px 0 10px;
  }

  .tca-doc-cell {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }

  .tca-table :deep(.tca-group-row > td) {
    background: #f8fafc !important;
    font-weight: 600;
  }

  .tca-group-cell {
    display: inline-flex;
    align-items: center;
    gap: 8px;
  }

  .tca-group-name {
    font-size: 14px;
    font-weight: 600;
    color: #0f172a;
  }

  .tca-group-count {
    font-size: 11px;
    font-weight: 500;
    color: #475569;
    background: #e2e8f0;
    padding: 1px 8px;
    border-radius: 999px;
  }

  .tca-group-summary {
    font-size: 12px;
    color: #64748b;
    font-weight: 400;
  }

  .tca-doc-title-row {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
  }

  .tca-unit-pill {
    font-size: 11px;
    font-weight: 500;
    color: #1d4ed8;
    background: #eff6ff;
    padding: 1px 8px;
    border-radius: 999px;
    max-width: 240px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .tca-doc-name {
    font-size: 14px;
    font-weight: 600;
    color: #0f172a;
  }

  .tca-doc-id {
    font-size: 11px;
    color: #94a3b8;
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  }

  .tca-rev-badge {
    display: inline-block;
    font-size: 12px;
    font-weight: 600;
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    color: #1d4ed8;
    background: #eff6ff;
    border: 1px solid #bfdbfe;
    padding: 1px 8px;
    border-radius: 6px;
  }

  .tca-status-pill {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    font-size: 12px;
    font-weight: 500;
    padding: 2px 10px;
    border-radius: 999px;
  }

  .tca-status-dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
  }

  .tca-status-pill.is-pending {
    background: #f1f5f9;
    color: #475569;
  }
  .tca-status-pill.is-pending .tca-status-dot {
    background: #94a3b8;
  }

  .tca-status-pill.is-approved {
    background: #ecfdf5;
    color: #047857;
  }
  .tca-status-pill.is-approved .tca-status-dot {
    background: #10b981;
  }

  .tca-status-pill.is-revision {
    background: #fff7ed;
    color: #c2410c;
  }
  .tca-status-pill.is-revision .tca-status-dot {
    background: #f97316;
  }

  .tca-muted {
    color: #64748b;
    font-size: 13px;
  }

  .tca-num-text {
    font-variant-numeric: tabular-nums;
  }

  .tca-row-actions {
    display: inline-flex;
    align-items: center;
    gap: 2px;
  }

  .tca-graph-stats {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 12px;
  }

  .tca-stat-card {
    background: #f8fafc;
    border: 1px solid #e2e8f0;
    border-radius: 10px;
    padding: 14px 16px;
  }

  .tca-stat-label {
    font-size: 12px;
    color: #64748b;
    margin-bottom: 4px;
  }

  .tca-stat-value {
    font-size: 24px;
    font-weight: 700;
    color: #0f172a;
    font-variant-numeric: tabular-nums;
  }

  .tca-modal-head {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }

  .tca-modal-title {
    font-size: 16px;
    font-weight: 700;
    color: #0f172a;
  }

  .tca-modal-desc {
    font-size: 12px;
    font-weight: 400;
    color: #64748b;
  }

  .tca-modal-body {
    display: flex;
    flex-direction: column;
    gap: 14px;
    padding-top: 4px;
  }

  .tca-form-section {
    background: #f8fafc;
    border: 1px solid #e2e8f0;
    border-radius: 10px;
    padding: 14px 16px;
  }

  .tca-form-section-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    margin-bottom: 10px;
  }

  .tca-form-section-title {
    font-size: 13px;
    font-weight: 600;
    color: #0f172a;
    margin-bottom: 10px;
  }

  .tca-form-section-head .tca-form-section-title {
    margin-bottom: 0;
  }

  .tca-form-section-tip {
    font-size: 12px;
    color: #64748b;
  }

  .tca-form-grid-2 {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px;
  }

  .tca-form-grid-3 {
    display: grid;
    grid-template-columns: 1fr 1fr 140px;
    gap: 12px;
  }

  .tca-compact-form :deep(.ant-form-item) {
    margin-bottom: 12px;
  }

  .tca-switch-row {
    height: 32px;
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .tca-switch-label {
    font-size: 13px;
    color: #475569;
  }

  .tca-upload-grid {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px;
  }

  .tca-upload-card {
    background: #ffffff;
    border: 1px dashed #cbd5e1;
    border-radius: 8px;
    padding: 12px;
    transition: border-color 0.16s ease, background 0.16s ease;
  }

  .tca-upload-card.is-loaded {
    border-style: solid;
    border-color: #93c5fd;
    background: #eff6ff;
  }

  .tca-upload-card-top {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 8px;
  }

  .tca-upload-title {
    font-size: 13px;
    font-weight: 600;
    color: #0f172a;
  }

  .tca-upload-meta {
    font-size: 12px;
    color: #64748b;
    margin-top: 2px;
  }

  .tca-upload-card.is-loaded .tca-upload-meta {
    color: #1d4ed8;
    font-weight: 500;
  }

  .tca-toggle-raw {
    padding: 0;
    height: auto;
    margin-top: 6px;
    font-size: 12px;
  }

  .tca-podcast-cell {
    display: flex;
    align-items: center;
    gap: 12px;
  }

  .tca-podcast-cover {
    width: 44px;
    height: 44px;
    border-radius: 8px;
    object-fit: cover;
    flex-shrink: 0;
    border: 1px solid #e2e8f0;
  }

  .tca-podcast-cover-lg {
    width: 60px;
    height: 60px;
    border-radius: 8px;
    object-fit: cover;
    flex-shrink: 0;
    border: 1px solid #e2e8f0;
  }

  .tca-podcast-cover-empty {
    display: flex;
    align-items: center;
    justify-content: center;
    background: linear-gradient(135deg, #10b981, #06b6d4);
    color: #fff;
    font-size: 13px;
    font-weight: 600;
  }

  .tca-duration-pill {
    font-size: 11px;
    font-variant-numeric: tabular-nums;
    color: #047857;
    background: #ecfdf5;
    padding: 1px 7px;
    border-radius: 999px;
  }

  .tca-srt-pill {
    font-size: 11px;
    color: #4f46e5;
    background: #eef2ff;
    padding: 1px 7px;
    border-radius: 999px;
  }

  .tca-audio-player {
    width: 220px;
    height: 32px;
  }

  .tca-audio-player-wide {
    width: 100%;
    height: 34px;
    margin-top: 6px;
  }

  .tca-media-stack {
    display: flex;
    flex-direction: column;
    gap: 12px;
  }

  .tca-media-row {
    background: #ffffff;
    border: 1px solid #e2e8f0;
    border-radius: 8px;
    padding: 10px 12px;
    display: flex;
    align-items: flex-start;
    gap: 12px;
  }

  .tca-media-info {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 6px;
  }

  @media (max-width: 1100px) {
    .tca-module-grid {
      grid-template-columns: repeat(2, minmax(0, 1fr));
    }
    .tca-graph-stats {
      grid-template-columns: repeat(2, minmax(0, 1fr));
    }
  }
</style>
