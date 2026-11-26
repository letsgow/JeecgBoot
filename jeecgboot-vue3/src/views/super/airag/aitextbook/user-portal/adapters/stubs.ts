import { message } from 'ant-design-vue';

export function resetAllStores() {
  // no-op in Jeecg user-portal adapter
}

export async function generatePodcastAudio() {
  message.info('当前环境暂未配置语音合成服务');
  return null;
}

export function downloadXMind() {
  message.info('当前环境暂未启用 XMind 导出');
}

export const standaloneGraphBooks: string[] = [];

export default async function html2canvasStub() { message.info('当前环境暂未启用图片导出'); return null; }
