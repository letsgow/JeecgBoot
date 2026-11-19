import { BasicColumn, FormSchema } from '/@/components/Table';

const SORT_FIELDS = ['firstTime', 'lastTime', 'turnCount'];

const STATUS_LABEL: Record<string, string> = {
  SUCCESS: '成功',
  FAILED: '失败',
  CANCELLED: '已取消',
  TIMED_OUT: '超时',
  INTERRUPTED: '中断',
};

const CAPTURE_LABEL: Record<string, string> = {
  PENDING: '待采集',
  COMPLETE: '完整',
  INCOMPLETE: '有缺口',
};

export const columns: BasicColumn[] = [
  {
    title: '应用名称',
    dataIndex: 'appName',
    width: 160,
    ellipsis: true,
  },
  {
    title: '首问',
    dataIndex: 'firstQuestion',
    width: 280,
    ellipsis: true,
  },
  {
    title: '首答',
    dataIndex: 'firstAnswer',
    width: 280,
    ellipsis: true,
    customRender: ({ text }) => text || '—',
  },
  {
    title: '首轮时间',
    dataIndex: 'firstTime',
    width: 170,
    sorter: true,
  },
  {
    title: '最近时间',
    dataIndex: 'lastTime',
    width: 170,
    sorter: true,
  },
  {
    title: '轮数',
    dataIndex: 'turnCount',
    width: 90,
    sorter: true,
  },
];

export const searchFormSchema: FormSchema[] = [
  {
    field: 'dateRange',
    label: '起止日期',
    component: 'RangePicker',
    componentProps: {
      valueType: 'Date',
      placeholder: ['开始日期', '结束日期'],
    },
    colProps: { span: 8 },
  },
];

export const chunkColumns: BasicColumn[] = [
  { title: '文档', dataIndex: 'docName', width: 160, ellipsis: true, customRender: ({ text }) => text || '—' },
  { title: '知识库', dataIndex: 'knowledgeName', width: 140, ellipsis: true, customRender: ({ text }) => text || '—' },
  { title: '分数', dataIndex: 'score', width: 160 },
  { title: '送入上下文', dataIndex: 'usedInContext', width: 110 },
  { title: '分片正文', dataIndex: 'chunkText' },
];

/** 表格排序只接受接口允许的三个字段。 */
export function toSortParams(column?: string, order?: string) {
  const sortField = column && SORT_FIELDS.includes(column) ? column : 'firstTime';
  const sortOrder = order === 'asc' ? 'asc' : 'desc';
  return { sortField, sortOrder };
}

export function statusLabel(status?: string | null) {
  if (!status) {
    return '—';
  }
  return STATUS_LABEL[status] || status;
}

export function captureLabel(status?: string | null) {
  if (!status) {
    return '—';
  }
  return CAPTURE_LABEL[status] || status;
}

export function contextLabel(used?: number | null) {
  if (used === 1) {
    return '已送入';
  }
  if (used === 0) {
    return '未送入';
  }
  return '未知';
}
