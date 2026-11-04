package org.jeecg.modules.airag.textbook.session;

/**
 * 教材会话的固定取值与容量约束。
 *
 * <p>集中放在一处，避免「5 轮」这类口径散落在服务、缓存与前端注释里各写一遍。</p>
 */
public final class TextbookSessionConsts {

    /** 传给模型的历史轮数上限。注意是「轮」，不是「消息条数」。 */
    public static final int CONTEXT_TURNS = 5;

    /** 上下文快照缓存的有效期（秒）。缓存只做加速，失效或异常时一律回源数据库。 */
    public static final int CONTEXT_CACHE_TTL_SECONDS = 1800;

    /** 会话默认状态。 */
    public static final String STATUS_ACTIVE = "active";

    /** 用户消息角色。 */
    public static final String ROLE_USER = "user";

    /** 助手消息角色。 */
    public static final String ROLE_ASSISTANT = "assistant";

    /** 消息状态：正常完成，可以进入模型上下文。 */
    public static final String MESSAGE_COMPLETED = "completed";

    /** 消息状态：生成失败或被中断，仅用于回显，不进入模型上下文。 */
    public static final String MESSAGE_FAILED = "failed";

    /**
     * 消息状态：轮次超过存活时间仍未收尾，由服务端补写的失败占位消息。
     *
     * <p>与 {@link #MESSAGE_FAILED} 区分开，迟到的回调才能识别出「这轮已经被系统收尾」而不是
     * 「这轮曾经保存成功」，从而只丢弃、不改写。</p>
     */
    public static final String MESSAGE_ABORTED = "aborted";

    /** 轮次状态：已开始但还没有助手回答，只出现在历史查询里。 */
    public static final String TURN_IN_PROGRESS = "generating";

    /** 消息 metadata 中的意图分类。 */
    public static final String INTENT_METADATA_KEY = "intent";

    /** 消息 metadata 中的工具调用轨迹。 */
    public static final String TOOLS_METADATA_KEY = "tools";

    /** 消息 metadata 中的失败原因。 */
    public static final String ERROR_METADATA_KEY = "error";

    /** 会话正文里保存标题时的截断长度。 */
    public static final int TITLE_MAX_LENGTH = 50;

    /** 业务侧会话 ID 与用户 ID 的最大长度，需与建表脚本保持一致。 */
    public static final int BUSINESS_ID_MAX_LENGTH = 64;

    /** 应用 ID、知识库 ID 是平台内部主键，只接受原始十进制串，最长 32 位。 */
    public static final int DECIMAL_ID_MAX_LENGTH = 32;

    /** 分页默认每页条数。 */
    public static final int DEFAULT_PAGE_SIZE = 20;

    /** 分页每页条数上限，避免调用方用超大 pageSize 一次拉全量会话。 */
    public static final int MAX_PAGE_SIZE = 100;

    private TextbookSessionConsts() {
    }
}
