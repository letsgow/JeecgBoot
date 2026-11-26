<template>
  <div class="navigation-header">
    <div class="nav-content">
      <button 
        class="back-button"
        @click="onBack"
        :title="backTitle"
      >
        <ArrowLeftOutlined />
        <span class="back-text">{{ backText }}</span>
      </button>
      
      <div class="page-info">
        <h2 class="page-title">{{ title }}</h2>
        <p v-if="subtitle" class="page-subtitle">{{ subtitle }}</p>
      </div>
      
      <div class="nav-actions">
        <slot name="actions"></slot>
      </div>
    </div>
  </div>
</template>

<script setup>
import { useRouter } from 'vue-router'
import { ArrowLeftOutlined } from '@ant-design/icons-vue'

const props = defineProps({
  title: {
    type: String,
    required: true
  },
  subtitle: {
    type: String,
    default: ''
  },
  backTitle: {
    type: String,
    default: '返回上一页'
  },
  backText: {
    type: String,
    default: '返回'
  },
  useHistoryBack: {
    type: Boolean,
    default: true
  },
  backTo: {
    type: [String, Object],
    default: '/textbook-portal'
  }
})

const router = useRouter()

const onBack = () => {
  const canGoBack = window.history.length > 1
  if (props.useHistoryBack && canGoBack) {
    router.back()
  } else if (props.backTo) {
    router.push(props.backTo)
  } else {
    router.push('/textbook-portal')
  }
}
</script>

<style scoped>
.navigation-header {
  background: linear-gradient(135deg, #f0f8ff 0%, #e6f3ff 100%);
  color: #333;
  padding: 12px 24px;
  border-bottom: 1px solid rgba(0,0,0,0.06);
}

.nav-content {
  display: flex;
  align-items: center;
  justify-content: space-between;
  max-width: 100%;
  margin: 0 auto;
}

.back-button {
  display: flex;
  align-items: center;
  gap: 6px;
  background: rgba(255,255,255,0.8);
  border: 1px solid rgba(0,0,0,0.1);
  color: #666;
  padding: 6px 12px;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.2s ease;
  font-size: 13px;
  position: relative;
  z-index: 10;
  pointer-events: auto;
}

.back-button:hover {
  background: rgba(255,255,255,0.95);
  border-color: rgba(0,0,0,0.15);
  color: #333;
  transform: translateX(-1px);
}

.back-text {
  font-weight: 400;
}

.page-info {
  flex: 1;
  text-align: center;
  margin: 0 24px;
}

.page-title {
  margin: 0;
  font-size: 1.3rem;
  font-weight: 600;
  color: #333;
}

.page-subtitle {
  margin: 2px 0 0 0;
  font-size: 0.85rem;
  color: #666;
  font-weight: 400;
}

.nav-actions {
  min-width: 120px;
  display: flex;
  justify-content: flex-end;
}

/* 响应式设计 */
@media (max-width: 768px) {
  .navigation-header {
    padding: 10px 16px;
  }
  
  .nav-content {
    flex-direction: row;
    gap: 8px;
  }
  
  .page-info {
    margin: 0 16px;
    text-align: center;
  }
  
  .page-title {
    font-size: 1.1rem;
  }
  
  .page-subtitle {
    font-size: 0.8rem;
  }
  
  .back-button {
    padding: 5px 10px;
    font-size: 12px;
  }
  
  .nav-actions {
    min-width: auto;
  }
}

@media (max-width: 480px) {
  .back-text {
    display: none;
  }
  
  .page-title {
    font-size: 1rem;
  }
  
  .page-subtitle {
    display: none;
  }
  
  .page-info {
    margin: 0 12px;
  }
}
</style>