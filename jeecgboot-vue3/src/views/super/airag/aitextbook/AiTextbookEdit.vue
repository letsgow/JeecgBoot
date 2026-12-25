<template>
  <div class="textbook-edit">
    <!-- 顶部：Agent 信息与操作 -->
    <header class="edit-header">
      <div class="header-left">
        <a-button type="text" aria-label="返回教材 Agent 列表" title="返回列表" @click="handleBack"><Icon icon="ant-design:arrow-left-outlined" /></a-button>
        <img class="header-img" :src="getImage(formState.icon)" alt="" />
        <div class="header-text">
          <div class="header-id" :title="appId">教材 Agent · ID {{ appId }}</div>
          <h1 class="header-name" :title="formState.name">{{ formState.name || '教材 Agent' }}</h1>
          <div v-if="formState.descr" class="header-descr" :title="formState.descr">{{ formState.descr }}</div>
        </div>
      </div>
      <div class="header-right">
        <a-button type="primary" :loading="saving" @click="handleSave">保存配置</a-button>
      </div>
    </header>
    <div class="panel-switch" role="group" aria-label="工作区视图">
      <button type="button" :aria-pressed="mobilePanel === 'config'" @click="mobilePanel = 'config'">Agent 配置</button>
      <button type="button" :aria-pressed="mobilePanel === 'debug'" @click="mobilePanel = 'debug'">问答调试</button>
    </div>

    <!-- 左右分栏：左配置 / 右调试 -->
    <div class="edit-body" :data-panel="mobilePanel">
      <!-- 左：Agent 配置 -->
      <div class="edit-left">
        <h2 class="panel-title"><Icon icon="ant-design:control-outlined" />Agent 配置</h2>
        <a-form class="antd-modal-form" :model="formState" :rules="validatorRules">
          <a-form-item :labelCol="labelCol" :wrapperCol="wrapperCol" v-bind="validateInfos.textbookId">
            <template #label><div class="item-title">教材 ID</div></template>
            <a-input v-model:value="formState.textbookId" inputmode="numeric" aria-label="教材 ID" placeholder="填写教材系统中的教材 ID，留空不绑定" />
            <div class="item-tip">保存后用于记录新一轮对话的教材归属，不改变知识库。</div>
          </a-form-item>
          <a-form-item :labelCol="labelCol" :wrapperCol="wrapperCol" v-bind="validateInfos.modelId">
            <template #label>
              <div class="item-title">回答模型</div>
            </template>
            <JDictSelectTag
              v-model:value="formState.modelId"
              placeholder="请选择AI模型"
              dict-code="airag_model where model_type = 'LLM' and activate_flag = 1,name,id"
              style="width: 100%"
            />
            <div class="item-tip">仅显示已激活的语言模型。</div>
          </a-form-item>

          <a-form-item :labelCol="labelCol" :wrapperCol="wrapperCol">
            <template #label>
              <div class="item-title">提示词</div>
            </template>
            <a-textarea :rows="5" v-model:value="formState.prompt" aria-label="提示词" placeholder="描述回答风格与关注点，例如：先解释概念，再引用教材中的例子。" />
            <div class="item-tip">用 <code>${kp_list}</code> 引用本轮变量，未传或为 null 时替换为空文本。</div>
            <details class="item-tip">
              <summary>提示词如何生效？</summary>
              在问答请求中传入 <code>"input": { "biz_params": { "kp_list": ["函数", "极限"] } }</code>。字符串原样插入，数组和对象转为 JSON。
              变量由客户端提供，仅用于补充上下文。系统同时要求模型依据检索到的教材作答，不把图谱推断当作原文，依据不足时明确说明。
            </details>
          </a-form-item>

          <a-form-item :labelCol="labelCol" :wrapperCol="wrapperCol">
            <template #label>
              <div class="label-row">
                <div class="item-title">教材知识库</div>
              </div>
            </template>
            <a-row :span="24">
              <a-col :span="24" v-for="item in knowledgeDataList" :key="item.id">
                <a-card hoverable class="knowledge-card" :body-style="{ width: '100%', padding: '10px 12px' }">
                  <div class="knowledge-row-inner">
                    <span class="knowledge-name" :class="{ 'is-deleted': item.isDelete }">
                      {{ item.name }}
                    </span>
                    <a-button type="text" size="small" :aria-label="`移除${item.name}`"
                      @click="handleDeleteKnowledge(item.id)"
                      class="knowledge-icon"
                    ><Icon icon="ant-design:close-outlined" size="14" /></a-button>
                  </div>
                </a-card>
              </a-col>
            </a-row>
            <a-button block type="dashed" @click="handleAddKnowledgeIdClick"><Icon icon="ant-design:plus-outlined" /> 添加知识库</a-button>
            <div class="item-tip">
              问答会从所选知识库的生效版本中检索章节、图谱和正文。
            </div>
          </a-form-item>
        </a-form>
      </div>

      <!-- 右：调试 -->
      <div class="edit-right">
        <AiTextbookDebugPanel :app-id="appId" :knowledge-id="knowledgeIds" :prompt="formState.prompt || ''" />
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
      const mobilePanel = ref<'debug' | 'config'>('debug');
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
        textbookId: '',
        prompt: '',
        knowledgeIds: '',
      });

      const validatorRules = ref<any>({
        textbookId: [{ pattern: /^[1-9]\d{0,18}$/, message: '请输入不超过 19 位的正整数' }],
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
          try {
            const metadata = JSON.parse(formState.metadata || '{}') ?? {};
            if (typeof metadata !== 'object' || Array.isArray(metadata)) throw new Error();
            formState.textbookId = String(metadata.textbookId ?? '');
          } catch {
            createMessage.error('Agent 元数据格式异常，请先修复后再保存');
            return;
          }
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
          await validate().catch((error) => {
            mobilePanel.value = 'config';
            throw error;
          });
          saving.value = true;
          formState.knowledgeIds = knowledgeIds.value;
          formState.type = TEXTBOOK_APP_TYPE;
          const metadata = JSON.parse(formState.metadata || '{}') ?? {};
          if (typeof metadata !== 'object' || Array.isArray(metadata)) return;
          const { textbookId, ...app } = formState;
          if (textbookId) metadata.textbookId = textbookId;
          else delete metadata.textbookId;
          await saveApp({ ...app, metadata: JSON.stringify(metadata) });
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
        mobilePanel,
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
    container-type: inline-size;
    box-sizing: border-box;
    height: 100%;
    background: #f4f6f9;
    padding: clamp(10px, 1.5vw, 24px);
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
    gap: 12px;

    .header-left {
      display: flex;
      align-items: center;
      gap: 12px;
      min-width: 0;
    }

    .header-img {
      width: 42px;
      height: 42px;
      object-fit: cover;
      border-radius: 10px;
      flex-shrink: 0;
    }

    .header-text {
      min-width: 0;

      .header-name {
        margin: 2px 0;
        font-size: clamp(18px, 2vw, 24px);
        line-height: 1.3;
        font-weight: 600;
        color: #1d2025;
      }

      .header-descr, .header-id {
        font-size: 12px;
        color: #5f6e82;
      }

      > * {
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
    }

    .header-right {
      display: flex;
      align-items: center;
      gap: 12px;
      flex-shrink: 0;

    }
  }

  .edit-body {
    flex: 1;
    min-height: 0;
    display: grid;
    grid-template-columns: minmax(255px, 1fr) minmax(0, 2fr);
    grid-template-rows: minmax(0, 1fr);
    overflow: hidden;
    border: 1px solid #dce2ea;
    border-radius: 12px;
    background: #fff;
  }

  .edit-left {
    min-width: 0;
    overflow-y: auto;
    background: #fafbfd;
    border-right: 1px solid #dce2ea;
    padding: clamp(16px, 1.6vw, 26px);
  }

  .edit-right {
    min-width: 0;
    overflow-y: auto;
    padding: clamp(16px, 1.6vw, 26px);
  }

  .panel-title {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 0 0 22px;
    font-size: 17px;
    font-weight: 600;
  }

  .panel-switch { display: none; }

  @container (max-width: 780px) {
    .edit-body { grid-template-columns: minmax(0, 1fr); }
    .edit-left { border-right: none; }
    [data-panel='config'] .edit-right, [data-panel='debug'] .edit-left { display: none; }
    .panel-switch {
      display: flex;
      align-self: flex-start;
      padding: 3px;
      margin-bottom: 10px;
      background: #e6ebf2;
      border-radius: 8px;
      button { border: 0; padding: 5px 16px; background: transparent; border-radius: 6px; cursor: pointer; }
      [aria-pressed='true'] { color: #2159a6; background: white; font-weight: 600; }
    }
  }

  .item-title {
    font-size: 14px;
    font-weight: 500;
    color: #1d2025;
  }

  .item-tip {
    font-size: 12px;
    color: #647286;
    line-height: 1.6;
    margin-top: 6px;
    summary { cursor: pointer; }
  }

  .label-row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    width: 100%;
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

</style>
