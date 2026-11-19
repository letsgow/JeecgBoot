<template>
  <div class="mianyang-consult">
    <BasicTable @register="registerTable">
      <template #tableTitle>
        <div class="table-head">
          <div class="table-name">绵阳招生咨询</div>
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
            <span class="daily-hint">{{
              selectedDate ? `列表只看 ${selectedDate}，再次点击该天可看全部日期` : '未选择日期时，列表包含全部日期'
            }}</span>
          </div>
        </div>
      </template>
      <template #action="{ record }">
        <TableAction :actions="getActions(record)" />
      </template>
    </BasicTable>
    <MianyangConsultDetail @register="registerDrawer" />
  </div>
</template>

<script lang="ts" name="mianyang-consult" setup>
  import { onMounted, ref } from 'vue';
  import { BasicTable, TableAction } from '/@/components/Table';
  import { useDrawer } from '/@/components/Drawer';
  import { useListPage } from '/@/hooks/system/useListPage';
  import MianyangConsultDetail from './MianyangConsultDetail.vue';
  import { columns, searchFormSchema, toSortParams } from './mianyangConsult.data';
  import { daily, DailyCount, list, SessionSummary } from './mianyangConsult.api';

  const selectedDate = ref('');
  const dailyList = ref<DailyCount[]>([]);
  const dailyLoading = ref(false);
  const filters = ref<{ startDate?: string; endDate?: string }>({});

  const { tableContext } = useListPage({
    tableProps: {
      title: '绵阳招生咨询',
      api: list,
      columns,
      rowKey: 'conversationId',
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
      formConfig: {
        labelWidth: 74,
        rowProps: { gutter: 24 },
        schemas: searchFormSchema,
        autoAdvancedCol: 4,
        baseColProps: { xs: 24, sm: 12, md: 6, lg: 6, xl: 6, xxl: 6 },
        actionColOptions: { xs: 24, sm: 12, md: 6, lg: 6, xl: 6, xxl: 6 },
        fieldMapToTime: [['dateRange', ['startDate', 'endDate'], 'YYYY-MM-DD']],
      },
      handleSearchInfoFn(info) {
        selectedDate.value = '';
        filters.value = pickFilter(info);
        loadDaily();
        return info;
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
        delete params.dateRange;
        delete params.startDate;
        delete params.endDate;
        delete params.appId;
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

  function pickFilter(info: Record<string, unknown>) {
    const next: { startDate?: string; endDate?: string } = {};
    if (typeof info.startDate === 'string' && info.startDate) {
      next.startDate = info.startDate;
    }
    if (typeof info.endDate === 'string' && info.endDate) {
      next.endDate = info.endDate;
    }
    return next;
  }

  async function loadDaily() {
    dailyLoading.value = true;
    try {
      dailyList.value = (await daily(filters.value)) || [];
    } catch {
      dailyList.value = [];
    } finally {
      dailyLoading.value = false;
    }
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
          });
        },
      },
    ];
  }
</script>

<style lang="less" scoped>
  .table-head {
    width: 100%;
  }

  .table-name {
    margin-bottom: 8px;
    font-size: 16px;
    font-weight: 500;
  }

  .daily-bar {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    font-weight: 400;
  }

  .daily-label {
    font-weight: 600;
  }

  .daily-empty,
  .daily-hint {
    color: rgba(0, 0, 0, 0.45);
  }
</style>
