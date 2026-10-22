<template>
  <div>
    <BasicModal
      destroyOnClose
      @register="registerModal"
      :canFullscreen="false"
      width="800px"
      :title="title"
      @ok="handleOk"
      @cancel="handleCancel"
    >
      <BasicForm @register="registerForm" />
    </BasicModal>
  </div>
</template>

<script lang="ts">
  import { ref, computed } from 'vue';
  import BasicModal from '@/components/Modal/src/BasicModal.vue';
  import { useModal, useModalInner } from '@/components/Modal';
  import BasicForm from '@/components/Form/src/BasicForm.vue';
  import { useForm } from '@/components/Form';
  import { formSchema } from '../AiTextbook.data';
  import { saveApp, TEXTBOOK_APP_TYPE } from '../AiTextbook.api';

  export default {
    name: 'AiTextbookModal',
    components: {
      BasicForm,
      BasicModal,
    },
    emits: ['success', 'register'],
    setup(props, { emit }) {
      // 是否为修改
      const isUpdate = ref<boolean>(false);

      const title = computed<string>(() => (isUpdate.value ? '修改教材Agent' : '创建教材Agent'));

      // 表单配置
      const [registerForm, { validate, resetFields, setFieldsValue }] = useForm({
        schemas: formSchema,
        showActionButtonGroup: false,
        layout: 'vertical',
        wrapperCol: { span: 24 },
      });

      // 注册弹窗
      const [registerModal, { closeModal, setModalProps }] = useModalInner(async (data) => {
        await resetFields();
        isUpdate.value = !!data?.isUpdate;
        if (isUpdate.value) {
          await setFieldsValue({ ...data.record });
        }
        setModalProps({ minHeight: 400, bodyStyle: { padding: '10px' } });
      });

      /**
       * 保存。
       *
       * 应用类型固定为 chatTextbook，不暴露给用户选择，避免教材 agent 与普通应用混淆。
       */
      async function handleOk() {
        try {
          let values = await validate();
          setModalProps({ confirmLoading: true });
          values.type = TEXTBOOK_APP_TYPE;
          let result = await saveApp(values);
          if (result) {
            closeModal();
            emit('success', isUpdate.value ? values : result);
          }
        } finally {
          setModalProps({ confirmLoading: false });
        }
      }

      /**
       * 取消
       */
      function handleCancel() {
        closeModal();
      }

      return {
        registerModal,
        registerForm,
        title,
        handleOk,
        handleCancel,
      };
    },
  };
</script>
