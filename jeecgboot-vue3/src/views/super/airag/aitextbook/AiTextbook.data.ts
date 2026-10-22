import { FormSchema } from '@/components/Form';

/**
 * 教材 Agent 创建/修改表单。
 *
 * 只包含名称与描述：应用类型固定在代码里，模型、提示词、知识库
 * 都在创建完成后的详情弹窗里配置。
 */
export const formSchema: FormSchema[] = [
  {
    label: 'id',
    field: 'id',
    component: 'Input',
    show: false,
  },
  {
    label: 'Agent名称',
    field: 'name',
    required: true,
    componentProps: {
      showCount: true,
      maxlength: 64,
      placeholder: '例如：大学语文教材助手',
    },
    component: 'Input',
  },
  {
    label: 'Agent描述',
    field: 'descr',
    component: 'InputTextArea',
    componentProps: {
      placeholder: '描述该教材Agent对应的教材与用途',
      rows: 4,
      showCount: true,
      maxlength: 256,
    },
  },
  {
    label: 'Agent图标',
    field: 'icon',
    component: 'JImageUpload',
  },
];
