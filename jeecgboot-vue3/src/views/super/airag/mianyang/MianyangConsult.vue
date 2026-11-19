<template>
  <div class="mianyang-consult">
    <div class="jeecg-basic-table-form-container">
      <a-form :model="query" @keyup.enter="handleSearch">
        <a-row :gutter="16">
          <a-col :xl="8" :lg="10" :md="12" :sm="24">
            <a-form-item label="起止日期">
              <a-range-picker v-model:value="query.range" value-format="YYYY-MM-DD" allow-clear style="width: 100%" />
            </a-form-item>
          </a-col>
          <a-col :xl="6" :lg="8" :md="12" :sm="24">
            <a-form-item label="应用 ID">
              <a-input v-model:value="query.appId" allow-clear placeholder="可空，筛选包含该应用的会话" />
            </a-form-item>
          </a-col>
          <a-col :xl="6" :lg="6" :md="12" :sm="24">
            <a-form-item>
              <a-button type="primary" preIcon="ant-design:search-outlined" @click="handleSearch">查询</a-button>
              <a-button preIcon="ant-design:reload-outlined" style="margin-left: 8px" @click="handleReset">重置</a-button>
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </div>

    <div class="daily-bar">
      <span class="daily-label">按天统计</span>
      <a-spin :spinning="dailyLoading" size="small" />
      <span v-if="!dailyLoading && !dailyList.length" class="daily-empty">所选范围内没有会话</span>
      <a-button
        v-for="item in dailyList"
        :key="item.date"
        size="small"
        :type="selectedDate === item.date ? 'primary' : 'default'"
        @click="selectDay(item.date)"
      >
        {{ item.date }} · {{ item.sessionCount }}
      </a-button>
      <span class="daily-hint">{{ selectedDate ? `列表只看 ${selectedDate}，再次点击该天可看全部日期` : '未选择日期时，列表包含全部日期' }}</span>
    </div>

    <BasicTable @register="registerTable">
      <template #action="{ record }">
        <TableAction :actions="getActions(record)" />
      </template>
    </BasicTable>
    <MianyangConsultDetail @register="registerDrawer" />
  </div>
</template>

<script lang="ts" name="mianyang-consult" setup>
  import { onMounted, reactive, ref } from 'vue';
  import { BasicTable, TableAction } from '/@/components/Table';
  import { useDrawer } from '/@/components/Drawer';
  import { useListPage } from '/@/hooks/system/useListPage';
  import MianyangConsultDetail from './MianyangConsultDetail.vue';
  import { columns, toSortParams } from './mianyangConsult.data';
  import { daily, DailyCount, list, SessionSummary } from './mianyangConsult.api';

  const query = reactive<{ range?: [string, string]; appId?: string }>({});
  const selectedDate = ref('');
  const dailyList = ref<DailyCount[]>([]);
  const dailyLoading = ref(false);

  const { tableContext } = useListPage({
    tableProps: {
      title: '绵阳招生咨询',
      api: list,
      columns,
      rowKey: 'conversationId',
      useSearchForm: false,
      showIndexColumn: true,
      canResize: true,
      defSort: {
        column: 'firstTime',
        order: 'desc',
      },
      pagination: {
        pageSize: 20,
        pageSizeOptions: ['10', '20', '50', '100'],
      },
      actionColumn: {
        width: 80,
      },
      beforeFetch(params) {
        const sort = toSortParams(params.column, params.order);
        params.sortField = sort.sortField;
        params.sortOrder = sort.sortOrder;
        delete params.column;
        delete params.order;
        delete params.defSortString;
        const appId = query.appId?.trim();
        if (appId) {
          params.appId = appId;
        } else {
          delete params.appId;
        }
        if (selectedDate.value) {
          params.date = selectedDate.value;
        } else {
          delete params.date;
        }
        return params;
      },
    },
  });

  const [registerTable, { reload }] = tableContext;
  const [registerDrawer, { openDrawer }] = useDrawer();

  onMounted(() => {
    loadDaily();
  });

  function currentFilter() {
    const params: { startDate?: string; endDate?: string; appId?: string } = {};
    if (query.range?.[0]) {
      params.startDate = query.range[0];
    }
    if (query.range?.[1]) {
      params.endDate = query.range[1];
    }
    const appId = query.appId?.trim();
    if (appId) {
      params.appId = appId;
    }
    return params;
  }

  async function loadDaily() {
    dailyLoading.value = true;
    try {
      dailyList.value = (await daily(currentFilter())) || [];
    } catch {
      dailyList.value = [];
    } finally {
      dailyLoading.value = false;
    }
  }

  function handleSearch() {
    selectedDate.value = '';
    loadDaily();
    reload({ page: 1 });
  }

  function handleReset() {
    query.range = undefined;
    query.appId = '';
    handleSearch();
  }

  function selectDay(date: string) {
    selectedDate.value = selectedDate.value === date ? '' : date;
    reload({ page: 1 });
  }

  function getActions(record: SessionSummary) {
    return [
      {
        label: '详情',
        onClick: () => {
          openDrawer(true, {
            conversationId: record.conversationId,
            appId: query.appId?.trim() || undefined,
          });
        },
      },
    ];
  }
</script>

<style lang="less" scoped>
  .daily-bar {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    margin: 0 10px 12px;
    padding: 12px;
    background: #fff;
  }

  .daily-label {
    font-weight: 600;
  }

  .daily-empty,
  .daily-hint {
    color: rgba(0, 0, 0, 0.45);
  }
</style>
