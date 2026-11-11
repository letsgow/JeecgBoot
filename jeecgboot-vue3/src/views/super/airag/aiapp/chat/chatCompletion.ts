export type ChatResponseMode = 'streaming' | 'blocking';

export interface ChatCompletion {
  requestId: string;
  conversationId: string;
  topicId: string;
  content: string;
}

export function readAppMetadata(value: unknown): Record<string, any> {
  try {
    const metadata = typeof value === 'string' ? JSON.parse(value) : value;
    return metadata && typeof metadata === 'object' && !Array.isArray(metadata) ? metadata : {};
  } catch {
    return {};
  }
}

export function getChatResponseMode(metadata: unknown): ChatResponseMode {
  return readAppMetadata(metadata).responseMode === 'blocking' ? 'blocking' : 'streaming';
}

/** 只解析接口外层 Result，保留 content 中的完整模型原文。 */
export function readChatCompletion(payload: any): ChatCompletion {
  if (payload?.success !== true || payload?.code !== 200) {
    throw new Error(payload?.message || '请求失败，请稍后重试！');
  }
  const result = payload.result;
  if (!result || ['requestId', 'conversationId', 'topicId', 'content'].some((key) => typeof result[key] !== 'string')) {
    throw new Error('返回数据格式异常，请稍后重试！');
  }
  return result;
}

/** 即使请求适配器未及时响应取消，也不能将迟到的结果应用到会话。 */
export async function requestChatCompletion(
  request: (signal: AbortSignal) => Promise<unknown>,
  signal: AbortSignal
): Promise<ChatCompletion | null> {
  if (signal.aborted) {
    return null;
  }
  try {
    const payload = await request(signal);
    return signal.aborted ? null : readChatCompletion(payload);
  } catch (error) {
    if (signal.aborted) {
      return null;
    }
    throw error;
  }
}
