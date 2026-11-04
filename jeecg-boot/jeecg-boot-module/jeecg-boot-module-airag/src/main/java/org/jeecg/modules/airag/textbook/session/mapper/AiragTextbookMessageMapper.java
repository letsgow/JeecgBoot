package org.jeecg.modules.airag.textbook.session.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.jeecg.modules.airag.textbook.session.entity.AiragTextbookMessage;

import java.util.List;

/**
 * 教材会话消息 Mapper。
 *
 * <p>每轮固定两条消息（用户提问 + 助手回答），按 {@code turn_index} 取轮、按 {@code seq} 排序，
 * 因此查询都围绕轮次展开，不用条件构造器，避免分页与排序被全局配置改写。</p>
 *
 * <p>消息只做逻辑保留：会话被逻辑删除后消息仍留在库里，只是不再对外可读。</p>
 */
public interface AiragTextbookMessageMapper extends BaseMapper<AiragTextbookMessage> {

    /** 消息全字段，供显式查询复用。 */
    String COLUMNS = "id, session_id AS sessionId, turn_id AS turnId, turn_index AS turnIndex, seq, role, "
            + "content, status, metadata_json AS metadataJson, create_time AS createTime, update_time AS updateTime";

    /** 消息表名，供显式 SQL 复用，避免表名散落在多处。 */
    String TABLE = "airag_textbook_message";

    /** 查同一轮里的某一条消息（提问或回答）。 */
    @Select("SELECT " + COLUMNS + " FROM " + TABLE + " WHERE session_id = #{sessionId} "
            + "AND turn_id = #{turnId} AND role = #{role} ORDER BY turn_index LIMIT 1")
    AiragTextbookMessage selectTurnMessage(@Param("sessionId") String sessionId, @Param("turnId") String turnId,
                                           @Param("role") String role);

    /**
     * 查最近若干轮中指定角色的消息，按轮次倒序返回，用于组装上下文与历史分页。
     *
     * @param beforeTurnIndex 只取轮次序号小于该值的消息，用于「向上翻页」与「排除本轮」
     */
    @Select("SELECT " + COLUMNS + " FROM " + TABLE + " WHERE session_id = #{sessionId} "
            + "AND role = #{role} AND turn_index < #{beforeTurnIndex} "
            + "ORDER BY turn_index DESC LIMIT #{limit}")
    List<AiragTextbookMessage> selectRecentTurns(@Param("sessionId") String sessionId, @Param("role") String role,
                                                 @Param("beforeTurnIndex") int beforeTurnIndex,
                                                 @Param("limit") int limit);

    /** 先过滤完整成功的轮次再限制数量，连续失败不会挤掉更早的有效上下文。 */
    @Select("SELECT " + COLUMNS + " FROM " + TABLE + " q WHERE session_id = #{sessionId} "
            + "AND role = 'user' AND status = 'completed' AND turn_index < #{beforeTurnIndex} "
            + "AND EXISTS (SELECT 1 FROM " + TABLE + " a WHERE a.session_id = q.session_id "
            + "AND a.turn_index = q.turn_index AND a.role = 'assistant' AND a.status = 'completed' "
            + "AND a.content IS NOT NULL AND a.content != '') ORDER BY turn_index DESC LIMIT #{limit}")
    List<AiragTextbookMessage> selectCompletedQuestions(@Param("sessionId") String sessionId,
                                                       @Param("beforeTurnIndex") int beforeTurnIndex,
                                                       @Param("limit") int limit);

    /** 查指定轮次的全部消息，按轮次、消息序号升序，用于把提问与回答成对组装。 */
    @Select("<script>SELECT " + COLUMNS + " FROM " + TABLE + " WHERE session_id = #{sessionId} "
            + "AND turn_index IN <foreach collection='turnIndexes' item='turnIndex' open='(' separator=',' close=')'>"
            + "#{turnIndex}</foreach> ORDER BY turn_index, seq</script>")
    List<AiragTextbookMessage> selectMessagesOfTurns(@Param("sessionId") String sessionId,
                                                     @Param("turnIndexes") List<Integer> turnIndexes);

    /** 统计会话内某种角色的消息数；按轮次口径就是会话的轮次总数。 */
    @Select("SELECT COUNT(*) FROM " + TABLE + " WHERE session_id = #{sessionId} AND role = #{role}")
    long countTurns(@Param("sessionId") String sessionId, @Param("role") String role);

}
