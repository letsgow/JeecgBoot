package org.jeecg.modules.airag.textbook.session.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.jeecg.modules.airag.textbook.session.entity.AiragTextbookSession;

import java.util.List;

/**
 * 教材会话 Mapper。
 *
 * <p>会话必须先锁行、再改状态，因此会话的关键读写都用显式 SQL，而不是条件构造器：
 * 行锁用 {@code FOR UPDATE}；轮次开始、结束、超时清理、逻辑删除都是带条件的原子更新，
 * 由数据库判断 deadline 与归属，不依赖应用时钟，也不依赖 MyBatis-Plus 对逻辑删除字段的拼接行为。
 * 结果列统一取别名映射到驼峰字段，避免依赖下划线转驼峰的全局配置。</p>
 *
 * <p>不建 XML，和 airag 模块现有 Mapper 的写法保持一致。</p>
 */
public interface AiragTextbookSessionMapper extends BaseMapper<AiragTextbookSession> {

    /** 会话全字段，供显式查询复用。 */
    String COLUMNS = "id, user_id AS userId, app_id AS appId, knowledge_id AS knowledgeId, title, "
            + "turn_count AS turnCount, last_active_time AS lastActiveTime, status, "
            + "active_turn_id AS activeTurnId, active_until AS activeUntil, context_version AS contextVersion, "
            + "del_flag AS delFlag, create_by AS createBy, create_time AS createTime, "
            + "update_by AS updateBy, update_time AS updateTime";

    /** 会话表名，供显式 SQL 复用，避免表名散落在多处。 */
    String TABLE = "airag_textbook_session";

    /** PostgreSQL 按语句开始时间取毫秒值，避免将事务中此前等待行锁的时间计入轮次。 */
    String STATEMENT_TIME = "CAST(statement_timestamp() AS timestamp(3) with time zone)";

    /**
     * 带交付范围过滤的会话列表查询条件。
     *
     * <p>{@code userId} 为空或空串时不按用户过滤（当前校验由接入层后续统一补上，
     * 这里保持「没传就不限制」的临时口径）；{@code appId} 为空时不按应用过滤。</p>
     */
    String PAGE_BY_USER_CONDITION = "del_flag = 0 "
            + "<if test=\"userId != null and userId != ''\">AND user_id = #{userId} </if>"
            + "<if test=\"appId != null and appId != ''\">AND app_id = #{appId} </if>";

    /**
     * 锁定会话行读取，用于开启轮次、结束轮次、删除这些需要「先看后改」的短事务。
     *
     * <p>不加 {@code del_flag} 条件：调用方需要自己区分「已删除」与「不存在」，
     * 对外都按同一个「不存在」错误处理，避免泄漏会话是否存在。</p>
     */
    @Select("SELECT " + COLUMNS + " FROM " + TABLE + " WHERE id = #{sessionId} FOR UPDATE")
    AiragTextbookSession selectForUpdate(@Param("sessionId") String sessionId);

    /**
     * 开启一轮：轮次计数 +1、写入截止时间并占用会话。
     *
     * <p>截止时间取数据库时间，进程内 SSE 超时另用本地时钟，两者相差一个网络往返，
     * 判断超时统一以数据库时间为准。</p>
     */
    @Update("UPDATE " + TABLE + " SET status = #{status}, turn_count = #{turnCount}, title = #{title}, "
            + "last_active_time = " + STATEMENT_TIME + ", active_turn_id = #{turnId}, "
            + "active_until = " + STATEMENT_TIME + " + #{timeoutSeconds} * INTERVAL '1 second', "
            + "update_time = " + STATEMENT_TIME + " "
            + "WHERE id = #{sessionId} AND del_flag = 0")
    int markTurnStarted(@Param("sessionId") String sessionId, @Param("turnCount") int turnCount,
                        @Param("title") String title, @Param("turnId") String turnId,
                        @Param("timeoutSeconds") int timeoutSeconds, @Param("status") String status);

    /**
     * 清理已经超时的进行中轮次：只有当前仍是同一轮且数据库时间已过截止时间时才会生效。
     *
     * <p>返回 0 表示该轮还没超时，调用方应当拒绝新的轮次而不是抢占。
     * {@code active_until} 为空视为已超时，避免历史脏数据把会话永久锁住。</p>
     */
    @Update("UPDATE " + TABLE + " SET active_turn_id = NULL, active_until = NULL, "
            + "context_version = context_version + 1, update_time = " + STATEMENT_TIME + " "
            + "WHERE id = #{sessionId} AND del_flag = 0 AND active_turn_id = #{turnId} "
            + "AND (active_until IS NULL OR active_until <= " + STATEMENT_TIME + ")")
    int clearExpiredActiveTurn(@Param("sessionId") String sessionId, @Param("turnId") String turnId);

    /**
     * 正常结束一轮：释放会话占用并把上下文快照版本 +1。
     *
     * <p>条件里带 {@code active_turn_id}，保证被抢占或被清理过的轮次不会在这里改写会话状态。</p>
     */
    @Update("UPDATE " + TABLE + " SET active_turn_id = NULL, active_until = NULL, "
            + "last_active_time = " + STATEMENT_TIME + ", context_version = context_version + 1, "
            + "update_time = " + STATEMENT_TIME + " "
            + "WHERE id = #{sessionId} AND del_flag = 0 AND active_turn_id = #{turnId}")
    int markTurnFinished(@Param("sessionId") String sessionId, @Param("turnId") String turnId);

    /** 逻辑删除会话：释放占用、快照版本 +1，消息行全部保留。 */
    @Update("UPDATE " + TABLE + " SET del_flag = 1, active_turn_id = NULL, active_until = NULL, "
            + "context_version = context_version + 1, update_time = " + STATEMENT_TIME + " "
            + "WHERE id = #{sessionId} AND del_flag = 0")
    int markDeleted(@Param("sessionId") String sessionId);

    /** 用户维度分页查询会话，按最近活跃时间倒序。 */
    @Select("<script>SELECT " + COLUMNS + " FROM " + TABLE + " WHERE " + PAGE_BY_USER_CONDITION
            + "ORDER BY last_active_time DESC, id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<AiragTextbookSession> selectPageByUser(@Param("userId") String userId, @Param("appId") String appId,
                                                @Param("limit") int limit, @Param("offset") int offset);

    /** 用户维度会话总数，与 {@link #selectPageByUser} 条件保持一致。 */
    @Select("<script>SELECT COUNT(*) FROM " + TABLE + " WHERE " + PAGE_BY_USER_CONDITION + "</script>")
    long countByUser(@Param("userId") String userId, @Param("appId") String appId);
}
