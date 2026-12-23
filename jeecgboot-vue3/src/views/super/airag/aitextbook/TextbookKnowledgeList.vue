<!--教材知识库列表页面：教材知识库从 AI 知识库中拆出，统一在「教材资源管理」下维护-->
<template>
  <div class="knowledge">
    <!--查询区域-->
    <div class="jeecg-basic-table-form-container">
      <a-form
        ref="formRef"
        @keyup.enter="searchQuery"
        :model="queryParam"
        :label-col="labelCol"
        :wrapper-col="wrapperCol"
        style="background-color: #f7f8fc"
      >
        <a-row :gutter="24">
          <a-col :xl="7" :lg="7" :md="8" :sm="24">
            <a-form-item name="name" label="知识库名称">
              <JInput v-model:value="queryParam.name" placeholder="请输入知识库名称" />
            </a-form-item>
          </a-col>
          <a-col :xl="6" :lg="7" :md="8" :sm="24">
            <span style="float: left; overflow: hidden" class="table-page-search-submitButtons">
              <a-col :lg="6">
                <a-button type="primary" preIcon="ant-design:search-outlined" @click="searchQuery">查询</a-button>
                <a-button type="primary" preIcon="ant-design:reload-outlined" @click="searchReset" style="margin-left: 8px">重置</a-button>
              </a-col>
            </span>
          </a-col>
        </a-row>
      </a-form>
    </div>

    <a-row :span="24" class="knowledge-row">
      <a-col :xxl="4" :xl="6" :lg="6" :md="6" :sm="12" :xs="24">
        <a-card class="add-knowledge-card" @click="handleAddKnowledge">
          <div class="flex">
            <Icon icon="ant-design:plus-outlined" class="add-knowledge-card-icon" size="20"></Icon>
            <span class="add-knowledge-card-title">创建教材知识库</span>
          </div>
        </a-card>
      </a-col>
      <a-col :xxl="4" :xl="6" :lg="6" :md="6" :sm="12" :xs="24" v-for="item in knowledgeList" :key="item.id">
        <a-card class="knowledge-card pointer" @click="handleDocClick(item)">
          <div class="knowledge-header">
            <div class="flex">
              <img class="header-img" src="@/views/super/airag/aiknowledge/icon/knowledge.png" />
              <div class="header-text">
                <span class="header-text-top header-name ellipsis" :title="item.name">{{ item.name }}</span>
                <span class="header-text-top">创建者：{{ item.createBy_dictText || item.createBy }}</span>
              </div>
            </div>
          </div>
          <div class="mt-10 text-desc">
            <span>{{ item.descr || '暂无描述' }}</span>
          </div>
          <div class="knowledge-footer flex" style="justify-content: space-between">
            <div class="knowledge-footer-model ellipsis">
              <Icon class="knowledge-footer-icon" icon="ant-design:deployment-unit-outlined" size="14"></Icon>
              <span :title="item.embedId_dictText">{{ item.embedId_dictText }}</span>
            </div>
            <div class="knowledge-footer-type">
              <a-tag color="green" class="tag-style">教材知识库</a-tag>
            </div>
          </div>
          <div class="knowledge-btn">
            <a-dropdown placement="bottomRight" :trigger="['click']" :getPopupContainer="(node) => node.parentNode">
              <div class="ant-dropdown-link pointer model-icon" @click.prevent.stop>
                <Icon icon="ant-design:ellipsis-outlined" size="16"></Icon>
              </div>
              <template #overlay>
                <a-menu>
                  <a-menu-item key="vectorization" @click.prevent.stop="handleVectorization(item.id)">
                    <Icon icon="ant-design:retweet-outlined" size="16"></Icon>
                    向量化
                  </a-menu-item>
                  <a-menu-item key="text" @click.prevent.stop="handleEditClick(item)">
                    <Icon class="pointer" icon="ant-design:edit-outlined" size="16"></Icon>
                    编辑
                  </a-menu-item>
                  <a-menu-item key="file" @click.prevent.stop="handleDelete(item)">
                    <Icon class="pointer" icon="ant-design:delete-outlined" size="16"></Icon>
                    删除
                  </a-menu-item>
                  <a-menu-item key="clear" @click.prevent.stop="onDeleteAllDoc(item)">
                    <Icon icon="ant-design:delete-outlined" size="16"></Icon>
                    清空文档
                  </a-menu-item>
                </a-menu>
              </template>
            </a-dropdown>
          </div>
        </a-card>
      </a-col>
    </a-row>
    <a-empty v-if="knowledgeList.length === 0 && !loading" class="knowledge-empty" description="暂无教材知识库，点击左上角创建" />
    <Pagination
      v-if="knowledgeList.length > 0"
      :current="pageNo"
      :page-size="pageSize"
      :page-size-options="pageSizeOptions"
      :total="total"
      :showQuickJumper="true"
      :showSizeChanger="true"
      @change="handlePageChange"
      class="list-footer"
      size="small"
      :show-total="() => `共${total}条`"
    />
    <!--添加/编辑知识库弹窗：固定为教材知识库，不允许切换类型-->
    <KnowledgeBaseModal :forced-type="TEXTBOOK_KNOWLEDGE_TYPE" @register="registerModal" @success="searchQuery" />
    <!--知识库文档弹窗：教材知识库走教材 Markdown / 知识图谱上传-->
    <AiragKnowledgeDocListModal @register="docListRegister"></AiragKnowledgeDocListModal>
  </div>
</template>

<script lang="ts">
  import { reactive, ref } from 'vue';
  import { Pagination } from 'ant-design-vue';
  import { useModal } from '/@/components/Modal';
  import { useMessage } from '/@/hooks/web/useMessage';
  import Icon from '@/components/Icon';
  import JInput from '@/components/Form/src/jeecg/components/JInput.vue';
  // 复用 AI 知识库的接口与弹窗，避免教材知识库出现两套实现
  import { deleteModel, list, rebuild } from '@/views/super/airag/aiknowledge/AiKnowledgeBase.api';
  import { doDeleteAllDoc } from '@/views/super/airag/aiknowledge/AiKnowledgeBase.api.util';
  import KnowledgeBaseModal from '@/views/super/airag/aiknowledge/components/AiKnowledgeBaseModal.vue';
  import AiragKnowledgeDocListModal from '@/views/super/airag/aiknowledge/components/AiragKnowledgeDocListModal.vue';

  /** 教材知识库在 airag_knowledge.type 中的取值 */
  const TEXTBOOK_KNOWLEDGE_TYPE = 'textbook';

  export default {
    name: 'TextbookKnowledgeList',
    components: {
      Icon,
      JInput,
      Pagination,
      KnowledgeBaseModal,
      AiragKnowledgeDocListModal,
    },
    setup() {
      // 教材知识库列表
      const knowledgeList = ref<any[]>([]);
      // 列表加载状态，用于空态判断
      const loading = ref<boolean>(false);

      const [registerModal, { openModal }] = useModal();
      const [docListRegister, { openModal: openDocModal }] = useModal();

      // 当前页数
      const pageNo = ref<number>(1);
      // 每页条数
      const pageSize = ref<number>(30);
      // 总条数
      const total = ref<number>(0);
      // 可选择的页数
      const pageSizeOptions = ref<any>(['10', '20', '30']);
      // 查询参数：type 固定为教材，接口按类型过滤
      const queryParam = reactive<{ name: string; type: string }>({ name: '', type: TEXTBOOK_KNOWLEDGE_TYPE });
      // 查询区域 label 宽度
      const labelCol = reactive({ xs: 24, sm: 4, xl: 6, xxl: 6 });
      // 查询区域组件宽度
      const wrapperCol = reactive({ xs: 24, sm: 20 });
      const formRef = ref();
      const { createMessage } = useMessage();

      reload();

      /**
       * 创建教材知识库
       */
      function handleAddKnowledge() {
        openModal(true, {});
      }

      /**
       * 编辑教材知识库
       */
      function handleEditClick(item: any) {
        openModal(true, { id: item.id, isUpdate: true });
      }

      /**
       * 重新加载列表
       */
      function reload() {
        loading.value = true;
        const params: any = {
          pageNo: pageNo.value,
          pageSize: pageSize.value,
          column: 'createTime',
          order: 'desc',
        };
        Object.assign(params, queryParam);
        list(params)
          .then((res) => {
            if (res.success) {
              knowledgeList.value = res.result.records;
              total.value = res.result.total;
            } else {
              knowledgeList.value = [];
              total.value = 0;
            }
          })
          .finally(() => {
            loading.value = false;
          });
      }

      /**
       * 分页改变事件
       */
      function handlePageChange(page: number, current: number) {
        pageNo.value = page;
        pageSize.value = current;
        reload();
      }

      /**
       * 删除教材知识库
       */
      async function handleDelete(item: any) {
        if (knowledgeList.value.length === 1 && pageNo.value > 1) {
          pageNo.value = pageNo.value - 1;
        }
        await deleteModel({ id: item.id, name: item.name }, reload);
      }

      /**
       * 清空文档
       */
      async function onDeleteAllDoc(item: any) {
        pageNo.value = 1;
        return doDeleteAllDoc(item.id, reload);
      }

      /**
       * 查询
       */
      function searchQuery() {
        pageNo.value = 1;
        reload();
      }

      /**
       * 重置
       */
      function searchReset() {
        formRef.value.resetFields();
        queryParam.name = '';
        pageNo.value = 1;
        reload();
      }

      /**
       * 打开文档管理弹窗：type 传 textbook 时展示教材 Markdown / 知识图谱上传面板
       */
      function handleDocClick(item: any) {
        openDocModal(true, { id: item.id, type: item.type, knowledgeMetadata: item.metadata });
      }

      /**
       * 知识库向量化
       */
      async function handleVectorization(id: string) {
        rebuild({ knowIds: id })
          .then((res) => {
            if (res.success) {
              createMessage.success('操作成功，开始异步重建知识库，请稍后查看！');
              reload();
            } else {
              createMessage.warning('向量化失败！');
            }
          })
          .catch(() => {
            createMessage.warning('向量化失败！');
          });
      }

      return {
        TEXTBOOK_KNOWLEDGE_TYPE,
        knowledgeList,
        loading,
        registerModal,
        docListRegister,
        pageNo,
        pageSize,
        pageSizeOptions,
        total,
        queryParam,
        labelCol,
        wrapperCol,
        formRef,
        handleAddKnowledge,
        handleEditClick,
        handlePageChange,
        handleDelete,
        onDeleteAllDoc,
        searchQuery,
        searchReset,
        handleDocClick,
        handleVectorization,
      };
    },
  };
</script>

<style scoped lang="less">
  .knowledge {
    height: calc(100vh - 115px);
    background: #f7f8fc;
    padding: 24px;
    display: flex;
    flex-direction: column;
    overflow: hidden;

    .jeecg-basic-table-form-container {
      flex-shrink: 0;
    }

    .knowledge-row {
      flex: 1;
      min-height: 0;
      margin-top: 20px;
      overflow-y: auto;
      align-content: flex-start;
      align-items: flex-start;

      .knowledge-header {
        position: relative;
        font-size: 14px;
        height: 40px;

        .header-img {
          width: 34px;
          height: 34px;
          margin-right: 6px;
        }

        .header-text {
          width: calc(100% - 80px);
          overflow: hidden;
          position: relative;
          display: grid;

          .header-name {
            font-size: 14px !important;
            font-weight: bold;
            color: #354052 !important;
          }

          .header-text-top {
            height: 22px;
            font-size: 12px;
          }
        }
      }
    }

    .knowledge-empty {
      flex: 1;
      display: flex;
      flex-direction: column;
      justify-content: center;
    }

    .list-footer {
      flex-shrink: 0;
      margin-top: 12px;
      padding-top: 4px;
    }
  }

  .text-desc {
    width: 100%;
    font-weight: 400;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    height: 40px;
    overflow: hidden;
    font-size: 12px;
    color: #676f83;
  }

  .knowledge-footer {
    font-size: 12px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    margin-top: 16px;

    .knowledge-footer-model {
      flex: 1;
      min-width: 0;
      margin-right: 8px;
    }

    .knowledge-footer-type {
      flex-shrink: 0;
    }

    .knowledge-footer-icon {
      position: relative;
      top: 2px;
    }

    span {
      margin-left: 2px;
    }
  }

  .flex {
    display: flex;
    align-items: center;
  }

  :deep(.ant-card .ant-card-body) {
    padding: 16px;
  }

  .mt-10 {
    margin-top: 10px;
  }

  .knowledge-btn {
    position: absolute;
    right: 4px;
    top: 6px;
    height: auto;
    display: none;
  }

  .add-knowledge-card {
    margin-bottom: 20px;
    background: #fcfcfd;
    border: 1px solid #f0f0f0;
    box-shadow: 0 2px 4px #e6e6e6;
    transition: all 0.3s ease;
    border-radius: 10px;
    display: inline-flex;
    justify-content: center;
    align-items: center;
    font-size: 16px;
    cursor: pointer;
    height: 152px;
    width: calc(100% - 20px);

    .add-knowledge-card-icon {
      padding: 8px;
      color: #1f2329;
      background-color: #f5f6f7;
      margin-right: 12px;
    }

    .add-knowledge-card-title {
      font-size: 16px;
      color: #1f2329;
      font-weight: 400;
      align-self: center;
    }
  }

  .add-knowledge-card:hover {
    box-shadow: 0 6px 12px #d0d3d8;
  }

  .knowledge-card {
    margin-right: 20px;
    margin-bottom: 20px;
    height: 152px;
    border-radius: 10px;
    background: #fcfcfd;
    border: 1px solid #f0f0f0;
    box-shadow: 0 2px 4px #e6e6e6;
    transition: all 0.3s ease;
  }

  .knowledge-card:hover {
    box-shadow: 0 6px 12px #d0d3d8;

    .knowledge-btn {
      display: block;
    }
  }

  .pointer {
    cursor: pointer;
  }

  .list-footer {
    text-align: right;
  }

  .jeecg-basic-table-form-container {
    padding: 0;

    :deep(.ant-form) {
      background-color: transparent;
    }

    .table-page-search-submitButtons {
      display: block;
      margin-bottom: 24px;
      white-space: nowrap;
    }
  }

  .model-icon {
    background-color: unset;
    border: none;
    margin-right: 2px;
  }

  .model-icon:hover {
    color: #000000;
    background-color: #e9ecf2;
    border: none;
  }

  .ant-dropdown-link {
    font-size: 14px;
    height: 24px;
    padding: 0 7px;
    border-radius: 4px;
    align-content: center;
    text-align: center;
  }

  .ellipsis {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .tag-style {
    margin-right: 5px;
    height: 20px;
    line-height: 18px;
  }
</style>
