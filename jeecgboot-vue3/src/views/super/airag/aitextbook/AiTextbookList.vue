<template>
  <div class="textbook">
    <!-- 查询区域 -->
    <div class="jeecg-basic-table-form-container">
      <a-form
        ref="formRef"
        @keyup.enter.native="searchQuery"
        :model="queryParam"
        :label-col="labelCol"
        :wrapper-col="wrapperCol"
        style="background-color: #f7f8fc"
      >
        <a-row :gutter="24">
          <a-col :xl="7" :lg="7" :md="8" :sm="24">
            <a-form-item name="name" label="Agent名称">
              <JInput v-model:value="queryParam.name" placeholder="请输入Agent名称" />
            </a-form-item>
          </a-col>
          <a-col :xl="6" :lg="7" :md="8" :sm="24">
            <span style="float: left; overflow: hidden" class="table-page-search-submitButtons">
              <a-col :lg="6">
                <a-button type="primary" preIcon="ant-design:search-outlined" @click="searchQuery">查询</a-button>
                <a-button
                  type="primary"
                  preIcon="ant-design:reload-outlined"
                  @click="searchReset"
                  style="margin-left: 8px"
                  >重置</a-button
                >
              </a-col>
            </span>
          </a-col>
        </a-row>
      </a-form>
    </div>

    <a-row :span="24" class="textbook-row">
      <a-col :xxl="4" :xl="6" :lg="6" :md="6" :sm="12" :xs="24">
        <a-card class="add-textbook-card" @click="handleCreateApp">
          <div class="flex">
            <Icon icon="ant-design:plus-outlined" class="add-textbook-card-icon" size="20"></Icon>
            <span class="add-textbook-card-title">创建教材Agent</span>
          </div>
        </a-card>
      </a-col>
      <a-col :xxl="4" :xl="6" :lg="6" :md="6" :sm="12" :xs="24" v-for="item in textbookAppDataList" :key="item.id">
        <a-card class="textbook-card pointer" @click="handleEditClick(item)">
          <div class="flex" style="align-items: flex-start">
            <img class="header-img" :src="getImage(item.icon)" />
            <div class="header-text">
              <span class="header-text-top header-name ellipsis">{{ item.name }}</span>
              <span class="header-text-top header-create ellipsis">
                <span>创建者：{{ item.createBy_dictText || item.createBy }}</span>
              </span>
            </div>
            <div class="header-tag">
              <a-tag color="#EBF1FF" style="margin-right: 0">
                <span style="color: #3370ff">教材</span>
              </a-tag>
            </div>
          </div>
          <div class="card-description">
            <span>{{ item.descr || '暂无描述' }}</span>
          </div>
          <div class="card-footer">
            <a-tooltip title="试聊">
              <div class="card-footer-icon" @click.prevent.stop="handleViewClick(item)">
                <Icon class="operation" icon="lucide:circle-play" size="16"></Icon>
              </div>
            </a-tooltip>
            <a-tooltip title="删除">
              <div class="card-footer-icon delete-action" @click.prevent.stop="handleDeleteClick(item)">
                <Icon icon="lucide:trash-2" class="operation" size="16"></Icon>
              </div>
            </a-tooltip>
          </div>
        </a-card>
      </a-col>
    </a-row>

    <Pagination
      v-if="textbookAppDataList.length > 0"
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

    <!-- 创建弹窗 -->
    <AiTextbookModal @register="registerModal" @success="handleSuccess"></AiTextbookModal>
  </div>
</template>

<script lang="ts">
  import { ref, reactive } from 'vue';
  import { useRouter } from 'vue-router';
  import { Pagination } from 'ant-design-vue';
  import { useModal } from '@/components/Modal';
  import { getFileAccessHttpUrl } from '@/utils/common/compUtils';
  import defaultImg from '@/views/super/airag/aiapp/img/ailogo.png';
  import Icon from '@/components/Icon';
  import JInput from '@/components/Form/src/jeecg/components/JInput.vue';
  import { $electron } from '@/electron';
  import AiTextbookModal from './components/AiTextbookModal.vue';
  import { textbookAppList, deleteApp } from './AiTextbook.api';

  export default {
    name: 'AiTextbookList',
    components: {
      JInput,
      Icon,
      Pagination,
      AiTextbookModal,
    },
    emits: ['success', 'register'],
    setup() {
      // 教材 Agent 列表数据
      const textbookAppDataList = ref<any>([]);
      // 当前页数
      const pageNo = ref<number>(1);
      // 每页条数
      const pageSize = ref<number>(30);
      // 总条数
      const total = ref<number>(0);
      // 可选择的页数
      const pageSizeOptions = ref<any>(['10', '20', '30']);
      // 查询参数
      const queryParam = reactive<any>({});
      // 查询区域 label 宽度
      const labelCol = reactive({ xs: 24, sm: 4, xl: 6, xxl: 6 });
      // 查询区域组件宽度
      const wrapperCol = reactive({ xs: 24, sm: 20 });
      // 表单 ref
      const formRef = ref();

      const [registerModal, { openModal }] = useModal();
      const router = useRouter();

      reload();

      /**
       * 加载教材 Agent 列表。
       *
       * 后端按 type=chatTextbook 过滤，因此这里只会拿到教材 agent。
       */
      function reload() {
        const params: any = {
          pageNo: pageNo.value,
          pageSize: pageSize.value,
          column: 'createTime',
          order: 'desc',
        };
        Object.assign(params, queryParam);
        textbookAppList(params).then((res) => {
          if (res.success) {
            textbookAppDataList.value = res.result.records;
            total.value = res.result.total;
          } else {
            textbookAppDataList.value = [];
            total.value = 0;
          }
        });
      }

      /**
       * 创建教材 Agent
       */
      function handleCreateApp() {
        openModal(true, {});
      }

      /**
       * 创建成功：直接进入编辑页配置模型与提示词
       *
       * @param id 新建的 agent id
       */
      function handleSuccess(id: any) {
        reload();
        handleEditClick({ id });
      }

      /**
       * 分页改变
       *
       * @param page 当前页
       * @param current 每页条数
       */
      function handlePageChange(page: number, current: number) {
        pageNo.value = page;
        pageSize.value = current;
        reload();
      }

      /**
       * 进入编辑页（Tab 形式，左配置右调试）
       *
       * @param item 列表项
       */
      function handleEditClick(item: any) {
        router.push(`/super/airag/aitextbook/edit/${item.id}`);
      }

      /**
       * 试聊：跳转到该 agent 的对话页
       *
       * @param item 列表项
       */
      function handleViewClick(item: any) {
        let url = '/ai/app/chat/' + item.id;
        if ($electron.isElectron()) {
          url = $electron.resolveRoutePath(url);
          window.open(url, '_blank', 'width=1200,height=800');
          return;
        }
        window.open(url, '_blank');
      }

      /**
       * 删除
       *
       * @param item 列表项
       */
      function handleDeleteClick(item: any) {
        if (textbookAppDataList.value.length === 1 && pageNo.value > 1) {
          pageNo.value = pageNo.value - 1;
        }
        deleteApp({ id: item.id, name: item.name }, reload);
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
        pageNo.value = 1;
        formRef.value.resetFields();
        queryParam.name = '';
        reload();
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
        textbookAppDataList,
        pageNo,
        pageSize,
        total,
        pageSizeOptions,
        queryParam,
        labelCol,
        wrapperCol,
        formRef,
        registerModal,
        handleCreateApp,
        handleSuccess,
        handlePageChange,
        handleEditClick,
        handleViewClick,
        handleDeleteClick,
        searchQuery,
        searchReset,
        getImage,
      };
    },
  };
</script>

<style scoped lang="less">
  .textbook {
    height: calc(100vh - 115px);
    background: #f7f8fc;
    padding: 24px;
    display: flex;
    flex-direction: column;
    overflow: hidden;

    .jeecg-basic-table-form-container {
      flex-shrink: 0;
    }

    .textbook-row {
      flex: 1;
      min-height: 0;
      margin-top: 20px;
      overflow-y: auto;
      align-content: flex-start;
      align-items: flex-start;
    }

    .list-footer {
      flex-shrink: 0;
      margin-top: 12px;
      padding-top: 4px;
      text-align: right;
    }
  }

  .add-textbook-card {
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

    .add-textbook-card-icon {
      padding: 8px;
      color: #1f2329;
      background-color: #f5f6f7;
      margin-right: 12px;
    }

    .add-textbook-card-title {
      font-size: 16px;
      color: #1f2329;
      font-weight: 400;
      align-self: center;
    }
  }

  .textbook-card {
    border-radius: 10px;
    margin-right: 20px;
    margin-bottom: 20px;
    height: 152px;
    background: #fcfcfd;
    border: 1px solid #f0f0f0;
    box-shadow: 0 2px 4px #e6e6e6;
    transition: all 0.3s ease;

    .header-img {
      width: 25px;
      height: 25px;
      border-radius: 0.5rem;
    }

    .header-text {
      margin-left: 5px;
      position: relative;
      font-size: 14px;
      display: grid;
      flex: 1;
      min-width: 0;

      .header-name {
        font-weight: bold;
        color: #354052;
      }

      .header-create {
        font-size: 12px;
        color: #646a73;
      }
    }

    .header-tag {
      flex-shrink: 0;
      margin-left: 4px;
    }
  }

  .add-textbook-card,
  .textbook-card {
    transition: box-shadow 0.3s ease;
  }

  .add-textbook-card:hover,
  .textbook-card:hover {
    box-shadow: 0 6px 12px #d0d3d8;
  }

  .card-description {
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 3;
    height: 4.5em;
    overflow: hidden;
    text-overflow: ellipsis;
    line-height: 1.5;
    margin-top: 10px;
    text-align: left;
    font-size: 12px;
    color: #676f83;
  }

  .card-footer {
    position: absolute;
    bottom: 8px;
    left: 0;
    min-height: 30px;
    padding: 0 16px;
    width: 100%;
    align-items: center;
    display: flex;
    gap: 14px;
  }

  .card-footer-icon {
    font-size: 14px;
    height: 28px;
    padding: 0;
    color: #475467;
    border-radius: 4px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    float: left;
    width: 28px;
  }

  .card-footer-icon:hover {
    color: #000000;
    background-color: #e9ecf2;
    border: none;
  }

  .delete-action {
    color: #475467;
  }

  .delete-action:hover {
    color: #ff4d4f;
    background-color: #fff1f0;
  }

  .operation {
    display: block;
  }

  :deep(.ant-card .ant-card-body) {
    padding: 16px;
  }

  .ellipsis {
    overflow: hidden;
    text-wrap: nowrap;
    text-overflow: ellipsis;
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
</style>
