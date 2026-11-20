<template>
  <div class="textbook-edit">
    <!-- 顶部：Agent 信息与操作 -->
    <div class="edit-header">
      <div class="header-left">
        <a-button type="text" preIcon="ant-design:arrow-left-outlined" @click="handleBack">返回</a-button>
        <img class="header-img" :src="getImage(formState.icon)" />
        <div class="header-text">
          <div class="header-name">{{ formState.name || '教材Agent' }}</div>
          <div class="header-descr">{{ formState.descr || '暂无描述' }}</div>
        </div>
      </div>
      <div class="header-right">
        <span class="header-id">ID：{{ appId }}</span>
        <a-button type="primary" :loading="saving" @click="handleSave">保存</a-button>
      </div>
    </div>

    <!-- 左右分栏：左配置 / 右调试 -->
    <div class="edit-body">
      <!-- 左：Agent 配置 -->
      <div class="edit-left">
        <a-form class="antd-modal-form" :model="formState" :rules="validatorRules">
          <a-form-item :labelCol="labelCol" :wrapperCol="wrapperCol" v-bind="validateInfos.modelId">
            <template #label>
              <div class="item-title">AI模型</div>
            </template>
            <JDictSelectTag
              v-model:value="formState.modelId"
              placeholder="请选择AI模型"
              dict-code="airag_model where model_type = 'LLM' and activate_flag = 1,name,id"
              style="width: 100%"
            />
            <div class="item-tip">教材问答将使用该模型生成回答，请确认模型已激活。</div>
          </a-form-item>

          <a-form-item :labelCol="labelCol" :wrapperCol="wrapperCol">
            <template #label>
              <div class="item-title">提示词</div>
            </template>
            <a-textarea :rows="10" v-model:value="formState.prompt" placeholder="请输入提示词" />
            <div class="item-tip">
              这段提示词会与教材防编造约束一起注入（两段并存）：模型只依据检索到的教材片段作答、
              不把图谱推断当作原文、检索不足时明确说明。因此这里只需描述业务风格与关注点。
            </div>
          </a-form-item>

          <a-form-item :labelCol="labelCol" :wrapperCol="wrapperCol">
            <template #label>
              <div class="label-row">
                <div class="item-title">知识库</div>
                <span @click="handleAddKnowledgeIdClick" class="knowledge-txt">
                  <Icon icon="ant-design:plus-outlined" size="13" style="margin-right: 2px"></Icon>添加
                </span>
              </div>
            </template>
            <a-row :span="24">
              <a-col :span="24" v-for="item in knowledgeDataList" :key="item.id">
                <a-card hoverable class="knowledge-card" :body-style="{ width: '100%', padding: '10px 12px' }">
                  <div class="knowledge-row-inner">
                    <span class="knowledge-name" :class="{ 'is-deleted': item.isDelete }">
                      {{ item.name }}
                    </span>
                    <Icon
                      @click="handleDeleteKnowledge(item.id)"
                      icon="ant-design:close-outlined"
                      size="18"
                      class="knowledge-icon"
                    ></Icon>
                  </div>
                </a-card>
              </a-col>
              <div v-if="!knowledgeDataList || knowledgeDataList.length === 0" class="data-empty-text">
                添加教材所在的知识库后，教材问答才能检索到章节正文与知识图谱。
              </div>
            </a-row>
            <div class="item-tip">
              教材问答按知识库找到当前生效的教材导入版本，再检索章节、图谱与正文分片。
            </div>
          </a-form-item>
        </a-form>
      </div>

      <!-- 右：调试 -->
      <div class="edit-right">
        <AiTextbookDebugPanel :app-id="appId" :knowledge-id="knowledgeIds" />
      </div>
    </div>

    <!-- 知识库选择弹窗 -->
    <AiAppAddKnowledgeModal type="textbook" @register="registerKnowledgeModal" @success="handleKnowledgeSuccess" />
  </div>
</template>

<script lang="ts">
  import { ref, reactive, onMounted } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import { cloneDeep } from 'lodash-es';
  import { Form } from 'ant-design-vue';
  import { useModal } from '@/components/Modal';
  import { useMessage } from '@/hooks/web/useMessage';
  import { getFileAccessHttpUrl } from '@/utils/common/compUtils';
  import defaultImg from '@/views/super/airag/aiapp/img/ailogo.png';
  import Icon from '@/components/Icon';
  import JDictSelectTag from '@/components/Form/src/jeecg/components/JDictSelectTag.vue';
  import AiAppAddKnowledgeModal from '@/views/super/airag/aiapp/components/AiAppAddKnowledgeModal.vue';
  import AiTextbookDebugPanel from './components/AiTextbookDebugPanel.vue';
  import { queryById, saveApp, queryKnowledgeBathById, TEXTBOOK_APP_TYPE } from './AiTextbook.api';

  export default {
    name: 'AiTextbookEdit',
    components: {
      Icon,
      JDictSelectTag,
      AiAppAddKnowledgeModal,
      AiTextbookDebugPanel,
    },
    setup() {
      const route = useRoute();
      const router = useRouter();
      const { createMessage } = useMessage();

      // 当前编辑的教材 agent id
      const appId = ref<string>('');
      // 表单数据：只保留教材问答真正用到的字段
      const formState = reactive<any>({
        id: '',
        name: '',
        descr: '',
        icon: '',
        type: TEXTBOOK_APP_TYPE,
        modelId: '',
        prompt: '',
        knowledgeIds: '',
      });

      const validatorRules = ref<any>({
        modelId: [{ required: true, message: '请选择AI模型!' }],
      });

      const useForm = Form.useForm;
      const { resetFields, validate, validateInfos } = useForm(formState, validatorRules, { immediate: false });
      const labelCol = ref<any>({ span: 24 });
      const wrapperCol = ref<any>({ span: 24 });

      // 关联知识库的 id 串
      const knowledgeIds = ref<string>('');
      // 知识库集合
      const knowledgeDataList = ref<any[]>([]);
      // 保存中
      const saving = ref<boolean>(false);

      const [registerKnowledgeModal, { openModal: openKnowledgeModal }] = useModal();

      onMounted(() => {
        appId.value = String(route.params.appId || '');
        if (!appId.value) {
          createMessage.error('缺少教材Agent ID');
          return;
        }
        loadApp();
      });

      /**
       * 加载教材 agent 配置
       */
      async function loadApp() {
        const res: any = await queryById({ id: appId.value });
        if (res?.success && res.result) {
          resetFields();
          Object.assign(formState, res.result);
          // 教材 agent 的类型固定，避免历史数据里 type 为空导致保存后丢失分类
          formState.type = TEXTBOOK_APP_TYPE;
          if (res.result.knowledgeIds) {
            getKnowledgeDataList(res.result.knowledgeIds);
          }
        } else {
          createMessage.error('教材Agent信息加载失败');
        }
      }

      /**
       * 保存配置
       */
      async function handleSave() {
        try {
          await validate();
          saving.value = true;
          formState.knowledgeIds = knowledgeIds.value;
          formState.type = TEXTBOOK_APP_TYPE;
          await saveApp(formState);
          createMessage.success('保存成功');
        } catch (e) {
          // 校验失败由表单自身展示错误
        } finally {
          saving.value = false;
        }
      }

      /**
       * 返回列表
       */
      function handleBack() {
        router.push('/super/airag/aitextbook/AiTextbookList');
      }

      /**
       * 打开知识库选择弹窗
       */
      function handleAddKnowledgeIdClick() {
        openKnowledgeModal(true, {
          knowledgeIds: knowledgeIds.value,
          knowledgeDataList: knowledgeDataList.value,
        });
      }

      /**
       * 知识库选择回调
       *
       * @param ids 选中的知识库 id 数组
       * @param data 选中的知识库对象数组
       */
      function handleKnowledgeSuccess(ids: any, data: any) {
        knowledgeIds.value = cloneDeep(ids.join(','));
        knowledgeDataList.value = cloneDeep(data);
        formState.knowledgeIds = knowledgeIds.value;
      }

      /**
       * 按 id 串加载知识库，已删除的知识库保留占位以便清理
       *
       * @param ids 逗号分隔的知识库 id
       */
      function getKnowledgeDataList(ids: string) {
        queryKnowledgeBathById({ ids }).then((res: any) => {
          const idArray = ids.split(',');
          const arr: any[] = [];
          if (res?.success && res.result) {
            for (const id of idArray) {
              const matched = res.result.filter((item: any) => item.id === id);
              if (matched && matched.length > 0) {
                arr.push({ id, name: matched[0].name });
              } else {
                arr.push({ id, name: '该知识库已被删除', isDelete: true });
              }
            }
          } else {
            for (const id of idArray) {
              arr.push({ id, name: '该知识库已被删除', isDelete: true });
            }
          }
          knowledgeDataList.value = arr;
          knowledgeIds.value = ids;
        });
      }

      /**
       * 移除关联的知识库
       *
       * @param id 知识库 id
       */
      function handleDeleteKnowledge(id: string) {
        const array = knowledgeIds.value ? knowledgeIds.value.split(',') : [];
        const index = array.findIndex((item) => item === id);
        if (index !== -1) {
          array.splice(index, 1);
          knowledgeIds.value = array.join(',');
          knowledgeDataList.value.splice(index, 1);
          formState.knowledgeIds = knowledgeIds.value;
        }
      }

      /**
       * 获取图标
       *
       * @param url 图标地址
       */
      function getImage(url: string) {
        return url ? getFileAccessHttpUrl(url) : defaultImg;
      }

      return {
        appId,
        formState,
        validatorRules,
        validateInfos,
        labelCol,
        wrapperCol,
        knowledgeDataList,
        knowledgeIds,
        saving,
        registerKnowledgeModal,
        handleSave,
        handleBack,
        handleAddKnowledgeIdClick,
        handleKnowledgeSuccess,
        handleDeleteKnowledge,
        getImage,
      };
    },
  };
</script>

<style scoped lang="less">
  .textbook-edit {
    height: calc(100vh - 115px);
    background: #f7f8fc;
    padding: 16px 24px 24px;
    display: flex;
    flex-direction: column;
    overflow: hidden;
  }

  .edit-header {
    flex-shrink: 0;
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding-bottom: 12px;
    border-bottom: 1px solid #f0f0f0;

    .header-left {
      display: flex;
      align-items: center;
      gap: 8px;
      min-width: 0;
    }

    .header-img {
      width: 32px;
      height: 32px;
      border-radius: 6px;
      flex-shrink: 0;
    }

    .header-text {
      min-width: 0;

      .header-name {
        font-size: 15px;
        font-weight: 600;
        color: #1d2025;
      }

      .header-descr {
        font-size: 12px;
        color: #8f959e;
      }
    }

    .header-right {
      display: flex;
      align-items: center;
      gap: 12px;
      flex-shrink: 0;

      .header-id {
        font-size: 12px;
        color: #8f959e;
      }
    }
  }

  .edit-body {
    flex: 1;
    min-height: 0;
    display: flex;
    gap: 16px;
    margin-top: 16px;
  }

  .edit-left {
    flex: 1;
    min-width: 0;
    overflow-y: auto;
    background: #fff;
    border: 1px solid #f0f0f0;
    border-radius: 8px;
    padding: 16px;
  }

  .edit-right {
    flex: 1;
    min-width: 0;
    overflow-y: auto;
    background: #fff;
    border: 1px solid #f0f0f0;
    border-radius: 8px;
    padding: 16px;
  }

  .item-title {
    font-size: 14px;
    font-weight: 500;
    color: #1d2025;
  }

  .item-tip {
    font-size: 12px;
    color: #8f959e;
    line-height: 1.6;
    margin-top: 6px;
  }

  .label-row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    width: 100%;
  }

  .knowledge-txt {
    color: #3370ff;
    cursor: pointer;
    font-size: 13px;
    font-weight: 400;
  }

  .knowledge-card {
    margin-bottom: 8px;
    border-radius: 6px;

    .knowledge-row-inner {
      display: flex;
      justify-content: space-between;
      align-items: center;
      width: 100%;
    }

    .knowledge-name {
      font-size: 13px;
      color: #1d2025;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;

      &.is-deleted {
        color: #e03e2d;
        text-decoration: line-through;
      }
    }

    .knowledge-icon {
      color: #8f959e;
      cursor: pointer;
      flex-shrink: 0;

      &:hover {
        color: #ff4d4f;
      }
    }
  }

  .data-empty-text {
    font-size: 12px;
    color: #8f959e;
    line-height: 1.6;
  }
</style>
