/** @jest-environment node */
import { getChatResponseMode, readAppMetadata, readChatCompletion, requestChatCompletion } from '../src/views/super/airag/aiapp/chat/chatCompletion';

const completion = {
  requestId: 'request-1',
  conversationId: 'conversation-2',
  topicId: 'topic-3',
  content: '  {"answer":"完整原文\\n第二行"}\n',
};
const success = { code: 200, success: true, result: completion };

describe('AI应用返回方式', () => {
  test.each([
    [undefined, 'streaming'],
    ['{}', 'streaming'],
    [{ responseMode: 'streaming' }, 'streaming'],
    [{ responseMode: 'blocking' }, 'blocking'],
    ['{"responseMode":"blocking","temperature":0.7}', 'blocking'],
    [{ responseMode: 'unknown' }, 'streaming'],
    ['invalid metadata', 'streaming'],
  ])('metadata %j 使用 %s', (metadata, expected) => {
    expect(getChatResponseMode(metadata)).toBe(expected);
  });

  test('更新返回方式时保留已有参数', () => {
    const metadata = { ...readAppMetadata('{"temperature":0.7,"multiSession":"0"}'), responseMode: 'blocking' };
    expect(metadata).toEqual({ temperature: 0.7, multiSession: '0', responseMode: 'blocking' });
  });
});

describe('非流式接口结果', () => {
  test.each([completion.content, '', '普通 Markdown\n\n**完整回复**'])('完整保留模型原文 %j 和会话标识', (content) => {
    expect(readChatCompletion({ ...success, result: { ...completion, content } })).toEqual({ ...completion, content });
  });

  test.each([
    [{ code: 500, success: false, message: '流程执行失败', result: completion }, '流程执行失败'],
    [{ code: 500, success: true, result: completion }, '请求失败'],
    [{ code: 200, success: false, result: completion }, '请求失败'],
    [{ code: 200, result: completion }, '请求失败'],
    [{ ...success, result: { ...completion, content: { answer: '不能自动解析' } } }, '返回数据格式异常'],
    [{ ...success, result: { content: '缺少会话标识' } }, '返回数据格式异常'],
    [null, '请求失败'],
  ])('拒绝错误或不完整响应 %j', (payload, expected) => {
    expect(() => readChatCompletion(payload)).toThrow(expected);
  });

  test.each(['网络错误', '请求超时'])('传播%s而不生成成功结果', async (errorMessage) => {
    const controller = new AbortController();
    await expect(requestChatCompletion(() => Promise.reject(new Error(errorMessage)), controller.signal)).rejects.toThrow(errorMessage);
  });

  test.each(['success', 'failure'])('取消等待后忽略迟到的 %s 响应', async (outcome) => {
    const controller = new AbortController();
    let resolve!: (value: unknown) => void;
    let reject!: (reason: Error) => void;
    const pending = new Promise((res, rej) => { resolve = res; reject = rej; });
    const result = requestChatCompletion(() => pending, controller.signal);
    controller.abort();
    if (outcome === 'success') resolve(success);
    else reject(new Error('迟到的网络错误'));
    await expect(result).resolves.toBeNull();
  });

  test('活动请求返回完整内容，取消后不再发送新请求', async () => {
    const controller = new AbortController();
    const request = jest.fn().mockResolvedValue(success);
    await expect(requestChatCompletion(request, controller.signal)).resolves.toEqual(completion);
    controller.abort();
    await expect(requestChatCompletion(request, controller.signal)).resolves.toBeNull();
    expect(request).toHaveBeenCalledTimes(1);
    expect(request).toHaveBeenCalledWith(controller.signal);
  });
});
