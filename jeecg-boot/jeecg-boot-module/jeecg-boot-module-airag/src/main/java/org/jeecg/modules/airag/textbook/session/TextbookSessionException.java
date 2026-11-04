package org.jeecg.modules.airag.textbook.session;

/**
 * 教材会话的可预期失败。
 *
 * <p>带上业务错误码，让上层可以直接决定 SSE / REST 的返回，而不是去解析异常文案：
 * {@code 40001} 参数不合法、{@code 40401} 会话不存在/不归属/已删除、
 * {@code 40901} 知识库已变更、{@code 40902} 教材应用已变更、
 * {@code 40903} 上一轮仍在回答中、{@code 40904} 同一请求 ID 的问题不一致。</p>
 */
public class TextbookSessionException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** 业务错误码。 */
    private final int code;

    public TextbookSessionException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}
