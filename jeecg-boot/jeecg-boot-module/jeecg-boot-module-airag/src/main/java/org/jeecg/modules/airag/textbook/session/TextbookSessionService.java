package org.jeecg.modules.airag.textbook.session;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.TypeReference;
import com.alibaba.fastjson.serializer.SerializerFeature;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.textbook.TextbookAskParams;
import org.jeecg.modules.airag.textbook.TextbookAgentResolver;
import org.jeecg.modules.airag.textbook.session.entity.AiragTextbookMessage;
import org.jeecg.modules.airag.textbook.session.entity.AiragTextbookSession;
import org.jeecg.modules.airag.textbook.session.mapper.AiragTextbookMessageMapper;
import org.jeecg.modules.airag.textbook.session.mapper.AiragTextbookSessionMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.BUSINESS_ID_MAX_LENGTH;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.CONTEXT_CACHE_TTL_SECONDS;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.CONTEXT_TURNS;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.DECIMAL_ID_MAX_LENGTH;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.DEFAULT_PAGE_SIZE;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.ERROR_METADATA_KEY;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.INTENT_METADATA_KEY;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.MAX_PAGE_SIZE;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.MESSAGE_ABORTED;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.MESSAGE_COMPLETED;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.MESSAGE_FAILED;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.ROLE_ASSISTANT;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.ROLE_USER;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.STATUS_ACTIVE;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.TITLE_MAX_LENGTH;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.TOOLS_METADATA_KEY;
import static org.jeecg.modules.airag.textbook.session.TextbookSessionConsts.TURN_IN_PROGRESS;

/**
 * 教材会话的可恢复历史与轮次生命周期。
 *
 * <p>存储口径：每轮问答落 MySQL（用户提问 + 助手回答两条消息），已提交历史可恢复；
 * 模型上下文只取最近 {@link TextbookSessionConsts#CONTEXT_TURNS} 个「完整成功」轮次，
 * 不含本轮、不含失败与超时轮次。Redis 只缓存这份上下文的快照，key 带
 * {@code context_version}：数据库提交后缓存写失败只会缺新版本的缓存，不会读到旧历史。</p>
 *
 * <p>并发口径：同一会话同一时刻只允许一轮。占用与释放都走「会话行 {@code SELECT ... FOR UPDATE} +
 * {@code active_until} 标记，超过存活时间的轮次会在下一次访问时被原子清理并按失败收尾
 * （补一条 {@code aborted} 助手消息，用户提问保留），迟到回调再也改不动它。</p>
 *
 * <p>归属口径：{@code userId} 当前**不做校验**，只按原样落库并参与可选的归属匹配；
 * 未传（或空串）时视为不限制归属，历史查询、删除、续聊都不再比对用户。
 * 这是临时口径，等接入层统一补上身份校验后，应恢复成严格匹配。
 * 会话不存在与会话已逻辑删除仍统一返回「会话不存在」错误。
 * 会话 ID 大小写敏感（数据库 {@code utf8mb4_bin}），逻辑删除后 ID 不可复用。</p>
 */
@Slf4j
@Service
public class TextbookSessionService {

    /** 单轮回答的最长存活时间；超时轮次由下一次访问原子收尾，避免会话被永久占用。 */
    public static final long TURN_TIMEOUT_MS = 150_000L;

    /** 交给数据库的存活秒数，与 {@link #TURN_TIMEOUT_MS} 同一口径。 */
    private static final int TURN_TIMEOUT_SECONDS = (int) (TURN_TIMEOUT_MS / 1000);

    /** 上下文快照缓存 key 前缀，命名风格与 airag 其它缓存（nvoice:/napp:var:）保持一致。 */
    private static final String CACHE_KEY_PREFIX = "ntextbook:session:ctx:";

    /** 表示「不限制轮次序号上限」，仅用于收尾后刷新快照。 */
    private static final int NO_TURN_UPPER_BOUND = Integer.MAX_VALUE;
    private static final String VARIABLES_ONLY = "仅使用提示词变量";

    private final AiragTextbookSessionMapper sessionMapper;
    private final AiragTextbookMessageMapper messageMapper;
    private final TransactionTemplate transactionTemplate;
    /** Redis 只缓存最近 5 个完整成功轮次；没配 Redis 或读写异常时全部回源数据库。 */
    private final StringRedisTemplate redisTemplate;
    /** 按 appId 解析应用绑定的知识库，供只传 appId 的会话接口使用。 */
    private final TextbookAgentResolver agentResolver;

    public TextbookSessionService(AiragTextbookSessionMapper sessionMapper,
                                  AiragTextbookMessageMapper messageMapper,
                                  PlatformTransactionManager transactionManager,
                                  Optional<StringRedisTemplate> redisTemplate,
                                  TextbookAgentResolver agentResolver) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.redisTemplate = redisTemplate.orElse(null);
        this.agentResolver = agentResolver;
    }

    /** 会话视图。 */
    public record SessionView(String sessionId, String userId, String appId, String knowledgeId, String title,
                              int turnCount,
                              @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss") Date lastActiveTime) {
    }

    /** 轮次视图；{@code intent} 与 {@code tools} 来自助手消息的 metadata。 */
    public record TurnView(String turnId, int turnIndex, String question, String answer, String status, String error,
                           Map<String, Object> intent, List<Map<String, Object>> tools,
                           @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss") Date createTime) {
    }

    /**
     * 历史分页。
     *
     * <p>{@code turns} 按轮次升序返回；{@code nextBeforeTurnIndex} 非空时可直接作为下一次
     * {@code beforeTurnIndex} 继续向上翻页。</p>
     */
    public record HistoryPage(SessionView session, List<TurnView> turns, long total, boolean hasMore,
                              Integer nextBeforeTurnIndex) {
    }

    /** 会话列表分页。 */
    public record SessionPage(List<SessionView> records, long total) {
    }

    /**
     * 已开启的一轮。
     *
     * <p>{@code replay} 非空表示同一个 {@code requestId} 之前已经收尾过：入口直接重放这条历史，
     * 不要再调一次模型。{@code deadlineMillis} 是进程内的截止时刻，用于 SSE 超时判断。</p>
     */
    public record StartedTurn(SessionView session, String turnId, int turnIndex, long deadlineMillis, TurnView replay) {
    }

    /** 收尾结果：是否成功提交，以及提交后的上下文版本，用于刷新缓存快照。 */
    private record FinishResult(boolean committed, int contextVersion, int beforeTurnIndex) {
        static FinishResult rejected() {
            return new FinishResult(false, 0, 0);
        }

        static FinishResult committed(int contextVersion, int beforeTurnIndex) {
            return new FinishResult(true, contextVersion, beforeTurnIndex);
        }
    }

    /** 一拍完整的提问与回答。 */
    private record QuestionAnswer(String question, String answer) {
    }

    /** 从助手消息 metadata 里解析出来的意图、工具轨迹与失败原因。 */
    private record TurnMetadata(Map<String, Object> intent, List<Map<String, Object>> tools, String error) {
        static TurnMetadata empty() {
            return new TurnMetadata(null, List.of(), null);
        }
    }

    /**
     * 创建或恢复会话。
     *
     * <p>会话 ID 缺失时由服务端生成；已存在时会校验归属，并拒绝「换了知识库或应用还想复用同一个会话」，
     * 因为那会让模型看到另一套资料的历史。</p>
     *
     * @param sessionId     会话 ID，可为空（服务端生成）
     * @param userId        业务侧用户标识，可空；暂不做校验，空值表示不限制归属
     * @param appId         教材 Agent 应用 ID，必填
     * @param knowledgeId   知识库 ID，可空；为空时按 {@code appId} 取应用绑定的第一个有效知识库
     */
    public SessionView open(String sessionId, String userId, String appId, String knowledgeId) {
        String ownerId = normalizeUserId(userId);
        String resolvedSessionId = isBlank(sessionId) ? IdWorker.getIdStr() : requireBusinessId(sessionId, "sessionId");
        String resolvedAppId = requireDecimalId(appId, "appId", true);
        // 未传知识库时沿用问答接口的口径：由应用绑定关系推导，避免调用方重复维护这份映射。
        String resolvedKnowledgeId = isBlank(knowledgeId)
                ? agentResolver.resolveKnowledgeId(resolvedAppId)
                : requireDecimalId(knowledgeId, "knowledgeId", true);
        try {
            return transactionTemplate.execute(status ->
                    openInTransaction(resolvedSessionId, ownerId, resolvedAppId, resolvedKnowledgeId));
        } catch (DuplicateKeyException | TransientDataAccessException e) {
            // 并发创建相同自定义 ID 时，退出失败事务后重新读取并核对归属。
            return transactionTemplate.execute(status ->
                    openInTransaction(resolvedSessionId, ownerId, resolvedAppId, resolvedKnowledgeId));
        }
    }

    /**
     * 开启一轮问答。
     *
     * <p>{@code sessionId} 为空时生成新 ID，在同一事务中创建会话并保存首轮问题；
     * 显式传入的 ID 必须已存在。调用方从 SSE session 事件取得新 ID 后用于续聊与恢复。</p>
     *
     * <p>{@code requestId} 是会话内的轮次 ID 与幂等键：同一会话内重复提交时，已完成的那轮直接作为
     * {@link StartedTurn#replay()} 返回，不新增也不覆盖消息；同一 ID 但问题不同则拒绝。</p>
     * <p>空 {@code sessionId} 每次请求都会新建会话，不能仅凭相同 {@code requestId} 幂等重试。</p>
     *
     * @return 本轮轮次信息；{@code replay} 非空时不需要再调模型
     */
    public StartedTurn begin(String sessionId, String userId, String appId, String knowledgeId,
                             String requestId, String question) {
        return begin(sessionId, userId, appId, knowledgeId, requestId, question, false, false);
    }

    public StartedTurn beginDebug(TextbookAskParams params) {
        return begin(params.getSessionId(), params.getUserId(), params.getAppId(), params.getKnowledgeId(),
                params.getRequestId(), params.getQuestion(), false, params.hasVariables());
    }

    public StartedTurn beginAuthenticated(TextbookAskParams params) {
        if (isBlank(params.getUserId())) throw notFound();
        return begin(params.getSessionId(), params.getUserId(), params.getAppId(), params.getKnowledgeId(),
                params.getRequestId(), params.getQuestion(), true, params.hasVariables());
    }

    private StartedTurn begin(String sessionId, String userId, String appId, String knowledgeId,
                              String requestId, String question, boolean strictOwner, boolean hasVariables) {
        boolean createSession = isBlank(sessionId);
        String resolvedSessionId = createSession ? IdWorker.getIdStr() : requireBusinessId(sessionId, "sessionId");
        String ownerId = normalizeUserId(userId);
        String resolvedAppId = requireDecimalId(appId, "appId", true);
        String resolvedKnowledgeId = requireDecimalId(knowledgeId, "knowledgeId", true);
        String resolvedRequestId = isBlank(requestId) ? IdWorker.getIdStr() : requireBusinessId(requestId, "requestId");
        if (isBlank(question) && !hasVariables) {
            throw badRequest("问题不能为空");
        }
        String content = isBlank(question) ? "" : question;
        return transactionTemplate.execute(status -> beginInTransaction(resolvedSessionId, ownerId,
                resolvedAppId, resolvedKnowledgeId, resolvedRequestId, content, createSession, strictOwner));
    }

    /**
     * 取本轮要交给模型的历史上下文：最近 5 个完整成功轮次，按时间升序，不含本轮与失败轮次。
     *
     * <p>命中 Redis 快照就直接返回；未命中或 Redis 异常时回源数据库，并顺手补一份快照。</p>
     */
    public List<TextbookAskParams.HistoryMessage> context(StartedTurn turn) {
        if (turn == null || turn.session() == null || isBlank(turn.session().sessionId())) {
            return List.of();
        }
        // 重放轮次不调模型，自然也就不用上下文
        if (turn.replay() != null) {
            return List.of();
        }
        String sessionId = turn.session().sessionId();
        AiragTextbookSession session = loadExistingSession(sessionId);
        if (!ownerMatches(turn.session().userId(), session.getUserId())
                || !turn.turnId().equals(session.getActiveTurnId())) {
            throw new TextbookSessionException(40903, "本轮会话已结束，请重新提问");
        }
        String cacheKey = cacheKey(sessionId, contextVersionOf(session));
        List<TextbookAskParams.HistoryMessage> cached = readCache(cacheKey);
        if (cached != null) {
            return cached;
        }
        List<TextbookAskParams.HistoryMessage> loaded = loadContextMessages(sessionId, turn.turnIndex());
        writeCache(cacheKey, loaded);
        return loaded;
    }

    /**
     * 收尾一轮：{@code error} 为空记 {@code completed}，非空记 {@code failed}，两者都算已保存。
     *
     * <p>提交是幂等的：同一轮重复收尾直接返回 {@code true} 且不覆盖已有回答；
     * 会话已删除、本轮已被系统按超时收尾、会话已被新请求占用时返回 {@code false}，
     * 入口据此显式提示用户「未保存」。提交成功后的缓存刷新失败不影响返回值。</p>
     *
     * @return 本轮是否已保存在数据库里
     */
    public boolean finish(StartedTurn turn, String answer, Map<String, Object> metadata, String error) {
        if (turn == null || turn.session() == null || isBlank(turn.session().sessionId()) || isBlank(turn.turnId())) {
            return false;
        }
        String sessionId = turn.session().sessionId();
        FinishResult result = transactionTemplate.execute(status -> finishInTransaction(turn, answer, metadata, error));
        if (result == null || !result.committed()) {
            return false;
        }
        refreshContextCache(sessionId, result.contextVersion(), result.beforeTurnIndex());
        return true;
    }

    /**
     * 分页查询会话历史。
     *
     * @param beforeTurnIndex 只取轮次序号小于该值的轮次，实现向上翻页；为空表示从最近一轮开始
     * @param pageSize        每页轮数，按 {@link TextbookSessionConsts#MAX_PAGE_SIZE} 收敛
     */
    public HistoryPage history(String sessionId, String userId, Integer beforeTurnIndex, int pageSize) {
        String resolvedSessionId = requireBusinessId(sessionId, "sessionId");
        String ownerId = normalizeUserId(userId);
        int size = boundedPageSize(pageSize);
        if (beforeTurnIndex != null && beforeTurnIndex <= 0) throw badRequest("beforeTurnIndex 必须大于 0");
        return transactionTemplate.execute(status -> {
            AiragTextbookSession session = sessionMapper.selectForUpdate(resolvedSessionId);
            if (session == null || isDeleted(session) || !ownerMatches(ownerId, session.getUserId())) throw notFound();
            abortExpiredActiveTurn(session);
            int before = beforeTurnIndex == null ? NO_TURN_UPPER_BOUND : beforeTurnIndex;
            long total = messageMapper.countTurns(resolvedSessionId, ROLE_USER);
            List<AiragTextbookMessage> questions =
                    messageMapper.selectRecentTurns(resolvedSessionId, ROLE_USER, before, size + 1);
            boolean hasMore = questions.size() > size;
            List<AiragTextbookMessage> pageRows = hasMore ? questions.subList(0, size) : questions;
            return new HistoryPage(toView(session), toTurnViews(resolvedSessionId, pageRows), total, hasMore,
                    hasMore ? indexOf(pageRows.get(pageRows.size() - 1)) : null);
        });
    }

    /**
     * 用户维度分页查询会话列表。
     *
     * @param appId 可空，为空时不按应用过滤
     */
    public SessionPage list(String userId, String appId, int pageNo, int pageSize) {
        String ownerId = normalizeUserId(userId);
        String resolvedAppId = requireDecimalId(appId, "appId", false);
        int size = boundedPageSize(pageSize);
        int page = pageNo <= 0 ? 1 : pageNo;
        long offset = (long) (page - 1) * size;
        if (offset > Integer.MAX_VALUE) throw badRequest("页码超出范围");
        long total = sessionMapper.countByUser(ownerId, resolvedAppId);
        List<AiragTextbookSession> rows =
                sessionMapper.selectPageByUser(ownerId, resolvedAppId, size, (int) offset);
        List<SessionView> records = rows.stream().map(TextbookSessionService::toView).toList();
        return new SessionPage(records, total);
    }

    /** 逻辑删除会话：消息全部保留，会话 ID 不再可复用，读写一律按「不存在」拒绝。 */
    public void delete(String sessionId, String userId) {
        String resolvedSessionId = requireBusinessId(sessionId, "sessionId");
        String ownerId = normalizeUserId(userId);
        Integer contextVersion = transactionTemplate.execute(status -> deleteInTransaction(resolvedSessionId, ownerId));
        if (contextVersion != null) {
            // 只能按已知版本清理；更早版本的快照不会再被读取，交给 TTL 过期
            evictCache(cacheKey(resolvedSessionId, contextVersion));
        }
    }

    // ------------------------------------------------------------------ 事务内逻辑

    private SessionView openInTransaction(String sessionId, String ownerId, String appId, String knowledgeId) {
        AiragTextbookSession session = sessionMapper.selectForUpdate(sessionId);
        if (session == null) {
            return toView(createSessionInTransaction(sessionId, ownerId, appId, knowledgeId));
        }
        if (isDeleted(session) || !ownerMatches(ownerId, session.getUserId())) {
            throw notFound();
        }
        requireSameScope(session, appId, knowledgeId);
        abortExpiredActiveTurn(session);
        return toView(session);
    }

    private AiragTextbookSession createSessionInTransaction(String sessionId, String ownerId, String appId,
                                                           String knowledgeId) {
        Date now = new Date();
        AiragTextbookSession created = new AiragTextbookSession()
                .setId(sessionId).setUserId(ownerId).setAppId(appId).setKnowledgeId(knowledgeId)
                .setTurnCount(0).setContextVersion(0).setStatus(STATUS_ACTIVE).setDelFlag(0)
                .setCreateTime(now).setUpdateTime(now).setLastActiveTime(now);
        sessionMapper.insert(created);
        return created;
    }

    private StartedTurn beginInTransaction(String sessionId, String ownerId, String appId, String knowledgeId,
                                           String requestId, String question, boolean createSession, boolean strictOwner) {
        AiragTextbookSession session = createSession
                ? createSessionInTransaction(sessionId, ownerId, appId, knowledgeId)
                : sessionMapper.selectForUpdate(sessionId);
        // 在锁内核验，必须早于超时收尾和幂等重放；网页端不能接管无归属的调试会话。
        if (session == null || isDeleted(session) || (strictOwner
                ? !ownerId.equals(session.getUserId()) : !ownerMatches(ownerId, session.getUserId()))) {
            throw notFound();
        }
        requireSameScope(session, appId, knowledgeId);
        abortExpiredActiveTurn(session);

        // 同一 requestId 的重复提交：完全相同的问题才允许复用，已完成则重放
        AiragTextbookMessage repeatedQuestion =
                messageMapper.selectTurnMessage(sessionId, requestId, ROLE_USER);
        if (repeatedQuestion != null) {
            return replayRepeatedRequest(session, requestId, question, repeatedQuestion);
        }

        if (session.getActiveTurnId() != null) {
            throw new TextbookSessionException(40903, "上一个问题仍在回答中，请稍后再试");
        }
        if (turnCountOf(session) >= (Integer.MAX_VALUE / 2) - 1) throw badRequest("会话轮次过多，请使用新的会话 ID");

        int turnIndex = turnCountOf(session) + 1;
        String title = session.getTitle();
        if (isBlank(title)) title = question.isEmpty() ? VARIABLES_ONLY : truncate(question, TITLE_MAX_LENGTH);
        Date now = new Date();
        AiragTextbookMessage questionRow = new AiragTextbookMessage()
                .setSessionId(sessionId).setTurnId(requestId).setTurnIndex(turnIndex).setSeq(turnIndex * 2 - 1)
                .setRole(ROLE_USER).setContent(question).setStatus(MESSAGE_COMPLETED)
                .setCreateTime(now).setUpdateTime(now);
        messageMapper.insert(questionRow);

        int started = sessionMapper.markTurnStarted(sessionId, turnIndex, title, requestId,
                TURN_TIMEOUT_SECONDS, STATUS_ACTIVE);
        if (started != 1) {
            throw new IllegalStateException("开启教材会话轮次失败，sessionId=" + sessionId + ", turnId=" + requestId);
        }
        session.setTurnCount(turnIndex).setTitle(title).setActiveTurnId(requestId).setLastActiveTime(now);
        return new StartedTurn(toView(session), requestId, turnIndex, System.currentTimeMillis() + TURN_TIMEOUT_MS, null);
    }

    private FinishResult finishInTransaction(StartedTurn turn, String answer, Map<String, Object> metadata, String error) {
        String sessionId = turn.session().sessionId();
        String turnId = turn.turnId();
        AiragTextbookSession session = sessionMapper.selectForUpdate(sessionId);
        if (session == null || isDeleted(session) || !ownerMatches(turn.session().userId(), session.getUserId())) {
            return FinishResult.rejected();
        }
        abortExpiredActiveTurn(session);
        AiragTextbookMessage savedAnswer = messageMapper.selectTurnMessage(sessionId, turnId, ROLE_ASSISTANT);
        if (savedAnswer != null) {
            // 本请求已经收尾过：重复收尾当成功（幂等），被系统按超时收尾过的迟到回调只丢弃
            return MESSAGE_ABORTED.equals(savedAnswer.getStatus())
                    ? FinishResult.rejected() : FinishResult.committed(contextVersionOf(session), turnCountOf(session) + 1);
        }
        if (!turnId.equals(session.getActiveTurnId())) {
            // 会话已被新请求占用，或本轮已被超时清场：迟到回调不得改写任何状态
            return FinishResult.rejected();
        }
        Date now = new Date();
        AiragTextbookMessage answerRow = new AiragTextbookMessage()
                .setSessionId(sessionId).setTurnId(turnId).setTurnIndex(turn.turnIndex())
                .setSeq(turn.turnIndex() * 2).setRole(ROLE_ASSISTANT)
                .setContent(answer == null ? "" : answer)
                .setStatus(error == null ? MESSAGE_COMPLETED : MESSAGE_FAILED)
                .setMetadataJson(buildMetadataJson(metadata, error))
                .setCreateTime(now).setUpdateTime(now);
        messageMapper.insert(answerRow);
        int finished = sessionMapper.markTurnFinished(sessionId, turnId);
        if (finished != 1) {
            throw new IllegalStateException("结束教材会话轮次失败，sessionId=" + sessionId + ", turnId=" + turnId);
        }
        return FinishResult.committed(contextVersionOf(session) + 1, turn.turnIndex() + 1);
    }

    private Integer deleteInTransaction(String sessionId, String ownerId) {
        AiragTextbookSession session = sessionMapper.selectForUpdate(sessionId);
        if (session == null || isDeleted(session) || !ownerMatches(ownerId, session.getUserId())) {
            throw notFound();
        }
        int deleted = sessionMapper.markDeleted(sessionId);
        if (deleted != 1) {
            throw new IllegalStateException("删除教材会话失败，sessionId=" + sessionId);
        }
        return contextVersionOf(session);
    }

    /**
     * 同一 requestId 的重复提交。
     *
     * <p>问题被改过就拒绝，避免用同一个 ID 覆盖已完成轮次；本轮还没收尾时按「进行中」拒绝，
     * 由调用方去等待或提示，而不是悄悄再生成一份回答。</p>
     */
    private StartedTurn replayRepeatedRequest(AiragTextbookSession session, String requestId, String question,
                                              AiragTextbookMessage repeatedQuestion) {
        if (!question.equals(repeatedQuestion.getContent())) {
            throw new TextbookSessionException(40904, "同一请求 ID 的问题与已提交的不一致，请重新发起");
        }
        AiragTextbookMessage savedAnswer = messageMapper.selectTurnMessage(session.getId(), requestId, ROLE_ASSISTANT);
        if (savedAnswer == null) {
            throw new TextbookSessionException(40903, "该请求仍在回答中，请勿重复提交");
        }
        return new StartedTurn(toView(session), requestId, indexOf(repeatedQuestion),
                System.currentTimeMillis() + TURN_TIMEOUT_MS, toTurnView(repeatedQuestion, savedAnswer));
    }

    /**
     * 收尾上一轮的「僵尸」占用。
     *
     * <p>只有数据库时间已经越过截止时间才会清理成功；清理成功后补一条 {@code aborted} 助手消息，
     * 用户提问保留在历史里。未超时则保留占用，由 begin 拒绝新的问题。</p>
     */
    private void abortExpiredActiveTurn(AiragTextbookSession session) {
        String activeTurnId = session.getActiveTurnId();
        if (activeTurnId == null) {
            return;
        }
        int cleared = sessionMapper.clearExpiredActiveTurn(session.getId(), activeTurnId);
        if (cleared == 0) {
            return;
        }
        int abortedTurnIndex = turnCountOf(session);
        String abortNote = "本轮超过" + TURN_TIMEOUT_SECONDS + "秒未完成，已按失败处理，请重新提问";
        AiragTextbookMessage aborted = new AiragTextbookMessage()
                .setId(IdWorker.getIdStr())
                .setSessionId(session.getId()).setTurnId(activeTurnId)
                .setTurnIndex(abortedTurnIndex).setSeq(abortedTurnIndex * 2)
                .setRole(ROLE_ASSISTANT).setContent("").setStatus(MESSAGE_ABORTED)
                .setMetadataJson(JSON.toJSONString(Map.of(ERROR_METADATA_KEY, abortNote)));
        if (messageMapper.selectTurnMessage(session.getId(), activeTurnId, ROLE_ASSISTANT) == null) {
            messageMapper.insert(aborted);
        }
        session.setActiveTurnId(null).setActiveUntil(null)
                .setContextVersion(contextVersionOf(session) + 1);
    }

    // ------------------------------------------------------------------ 读取与缓存

    /** 最近 5 个完整成功轮次的上下文；{@code beforeTurnIndexExclusive} 之上的轮次（含本轮）不参与。 */
    private List<TextbookAskParams.HistoryMessage> loadContextMessages(String sessionId, int beforeTurnIndexExclusive) {
        List<AiragTextbookMessage> questions = messageMapper.selectCompletedQuestions(sessionId,
                beforeTurnIndexExclusive, CONTEXT_TURNS);
        if (questions.isEmpty()) {
            return List.of();
        }
        Map<Integer, AiragTextbookMessage> answersByTurn = loadCompletedAnswers(sessionId, questions);
        List<QuestionAnswer> newestFirst = new ArrayList<>(CONTEXT_TURNS);
        for (AiragTextbookMessage question : questions) {
            AiragTextbookMessage answer = answersByTurn.get(indexOf(question));
            // 没有回答的进行中轮次、或状态不是 completed 的失败轮次，都不进上下文
            if (answer == null || question.getContent() == null || isBlank(answer.getContent())) {
                continue;
            }
            // 续聊保留上一轮回答，历史用标记配对，不重用上一轮变量。
            String text = question.getContent().isEmpty() ? VARIABLES_ONLY : question.getContent();
            if (text.isBlank()) continue;
            newestFirst.add(new QuestionAnswer(text, answer.getContent()));
            if (newestFirst.size() == CONTEXT_TURNS) {
                break;
            }
        }
        List<TextbookAskParams.HistoryMessage> messages = new ArrayList<>(newestFirst.size() * 2);
        // 上面是倒序收集的，倒着放回去就得到按时间升序的上下文
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            messages.add(new TextbookAskParams.HistoryMessage(ROLE_USER, newestFirst.get(i).question()));
            messages.add(new TextbookAskParams.HistoryMessage(ROLE_ASSISTANT, newestFirst.get(i).answer()));
        }
        return messages;
    }

    /** 只认状态为 completed 的助手回答，失败与超时轮次不进上下文。 */
    private Map<Integer, AiragTextbookMessage> loadCompletedAnswers(String sessionId,
                                                                   List<AiragTextbookMessage> questions) {
        List<Integer> turnIndexes = questions.stream().map(TextbookSessionService::indexOf).distinct().toList();
        Map<Integer, AiragTextbookMessage> answersByTurn = new HashMap<>();
        for (AiragTextbookMessage row : messageMapper.selectMessagesOfTurns(sessionId, turnIndexes)) {
            if (ROLE_ASSISTANT.equals(row.getRole()) && MESSAGE_COMPLETED.equals(row.getStatus())) {
                answersByTurn.put(indexOf(row), row);
            }
        }
        return answersByTurn;
    }

    /** 把轮次行成对组装成历史视图，按轮次升序返回。 */
    private List<TurnView> toTurnViews(String sessionId, List<AiragTextbookMessage> questionsDescending) {
        if (questionsDescending.isEmpty()) {
            return List.of();
        }
        List<Integer> turnIndexes = questionsDescending.stream().map(TextbookSessionService::indexOf).toList();
        Map<Integer, AiragTextbookMessage> answersByTurn = new HashMap<>();
        for (AiragTextbookMessage row : messageMapper.selectMessagesOfTurns(sessionId, turnIndexes)) {
            if (ROLE_ASSISTANT.equals(row.getRole())) {
                answersByTurn.put(indexOf(row), row);
            }
        }
        List<TurnView> turns = new ArrayList<>(questionsDescending.size());
        for (int i = questionsDescending.size() - 1; i >= 0; i--) {
            AiragTextbookMessage question = questionsDescending.get(i);
            turns.add(toTurnView(question, answersByTurn.get(indexOf(question))));
        }
        return turns;
    }

    /** 提交之后刷新缓存快照：查询失败只记日志，不影响已经提交的历史。 */
    private void refreshContextCache(String sessionId, int contextVersion, int beforeTurnIndex) {
        if (redisTemplate == null) {
            return;
        }
        try {
            List<TextbookAskParams.HistoryMessage> window = loadContextMessages(sessionId, beforeTurnIndex);
            writeCache(cacheKey(sessionId, contextVersion), window);
        } catch (RuntimeException e) {
            log.debug("刷新教材会话上下文缓存失败，sessionId={}", sessionId, e);
        }
    }

    /** 读缓存；未命中、Redis 异常或配置缺失都返回 null，由调用方回源数据库。 */
    private List<TextbookAskParams.HistoryMessage> readCache(String cacheKey) {
        if (redisTemplate == null) {
            return null;
        }
        try {
            String payload = redisTemplate.opsForValue().get(cacheKey);
            return payload == null ? null : parseCachePayload(payload);
        } catch (Exception e) {
            log.debug("读取教材会话上下文缓存失败，回源数据库：key={}", cacheKey, e);
            return null;
        }
    }

    /** 写缓存；空上下文不写，Redis 异常只记日志。 */
    private void writeCache(String cacheKey, List<TextbookAskParams.HistoryMessage> messages) {
        if (redisTemplate == null || messages.isEmpty()) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(cacheKey, toCachePayload(messages),
                    Duration.ofSeconds(CONTEXT_CACHE_TTL_SECONDS));
        } catch (Exception e) {
            log.debug("写入教材会话上下文缓存失败：key={}", cacheKey, e);
        }
    }

    /** 删除缓存；失败只记日志，逻辑删除的正确性由数据库状态保证。 */
    private void evictCache(String cacheKey) {
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.delete(cacheKey);
        } catch (Exception e) {
            log.debug("清理教材会话上下文缓存失败：key={}", cacheKey, e);
        }
    }

    /** 缓存值用显式的 role/content 数组，避免依赖序列化器对 record 的支持。 */
    private static String toCachePayload(List<TextbookAskParams.HistoryMessage> messages) {
        JSONArray array = new JSONArray(messages.size());
        for (TextbookAskParams.HistoryMessage message : messages) {
            JSONObject item = new JSONObject();
            item.put("role", message.role());
            item.put("content", message.content());
            array.add(item);
        }
        return JSON.toJSONString(array);
    }

    private static List<TextbookAskParams.HistoryMessage> parseCachePayload(String payload) {
        JSONArray array = JSON.parseArray(payload);
        if (array == null || array.size() % 2 != 0 || array.size() > CONTEXT_TURNS * 2) return null;
        List<TextbookAskParams.HistoryMessage> messages = new ArrayList<>(array.size());
        for (int i = 0; i < array.size(); i++) {
            JSONObject item = array.getJSONObject(i);
            if (item == null || !((i % 2 == 0) ? ROLE_USER : ROLE_ASSISTANT).equals(item.getString("role"))
                    || isBlank(item.getString("content"))) return null;
            messages.add(new TextbookAskParams.HistoryMessage(item.getString("role"), item.getString("content")));
        }
        return messages;
    }

    private static String cacheKey(String sessionId, int contextVersion) {
        return CACHE_KEY_PREFIX + sessionId + ":" + contextVersion;
    }

    // ------------------------------------------------------------------ 视图与解析

    private static SessionView toView(AiragTextbookSession session) {
        return new SessionView(session.getId(), session.getUserId(), session.getAppId(), session.getKnowledgeId(),
                session.getTitle(), turnCountOf(session), session.getLastActiveTime());
    }

    private static TurnView toTurnView(AiragTextbookMessage question, AiragTextbookMessage answer) {
        if (answer == null) {
            // 已开始但还没收尾：历史里显式给出进行中状态，回答为空
            return new TurnView(question.getTurnId(), indexOf(question), question.getContent(), null,
                    TURN_IN_PROGRESS, null, null, List.of(), question.getCreateTime());
        }
        TurnMetadata metadata = parseMetadata(answer.getMetadataJson());
        return new TurnView(question.getTurnId(), indexOf(question), question.getContent(), answer.getContent(),
                MESSAGE_ABORTED.equals(answer.getStatus()) ? MESSAGE_FAILED : answer.getStatus(),
                metadata.error(), metadata.intent(), metadata.tools(), question.getCreateTime());
    }

    /** 解析助手消息里的 metadata；内容损坏时退化成「没有意图与工具」，不让历史接口整体失败。 */
    @SuppressWarnings("unchecked")
    private static TurnMetadata parseMetadata(String metadataJson) {
        if (isBlank(metadataJson)) {
            return TurnMetadata.empty();
        }
        try {
            Map<String, Object> parsed = JSON.parseObject(metadataJson, new TypeReference<Map<String, Object>>() { });
            if (parsed == null) {
                return TurnMetadata.empty();
            }
            Map<String, Object> intent = parsed.get(INTENT_METADATA_KEY) instanceof Map<?, ?> value
                    ? (Map<String, Object>) value : null;
            List<Map<String, Object>> tools = new ArrayList<>();
            if (parsed.get(TOOLS_METADATA_KEY) instanceof List<?> rawTools) {
                for (Object item : rawTools) {
                    if (item instanceof Map<?, ?> tool) {
                        tools.add((Map<String, Object>) tool);
                    }
                }
            }
            Object error = parsed.get(ERROR_METADATA_KEY);
            return new TurnMetadata(intent, tools, error == null ? null : String.valueOf(error));
        } catch (Exception e) {
            return TurnMetadata.empty();
        }
    }

    private static String buildMetadataJson(Map<String, Object> metadata, String error) {
        if ((metadata == null || metadata.isEmpty()) && error == null) {
            return null;
        }
        Map<String, Object> merged = new LinkedHashMap<>();
        if (metadata != null) {
            merged.putAll(metadata);
        }
        if (error != null) {
            merged.put(ERROR_METADATA_KEY, error);
        }
        return JSON.toJSONString(merged, SerializerFeature.WriteMapNullValue);
    }

    // ------------------------------------------------------------------ 参数校验与工具方法

    /**
     * 业务用户标识暂不做任何校验：调用方传什么就存什么，空值统一落成空串。
     *
     * <p>{@code user_id} 列是 NOT NULL，允许空串但不允许 null，所以这里把「没传」收敛成空串；
     * 空串同时表示「不限制归属」，仅用于内部免登录调试。校验策略后续由接入层统一实现。</p>
     */
    private static String normalizeUserId(String userId) {
        return isBlank(userId) ? "" : userId;
    }

    /**
     * 归属匹配：任一侧为空都视为不限制，一律放行。
     *
     * <p>「请求没带 userId」和「会话创建时就没记 userId」都落到空串，两者都表示没人在管归属，
     * 因此匿名会话对所有调用方可见。两边都有值时才严格比较，避免已有会话被随便串号。
     * 这是临时口径，等接入层统一补上身份校验后，这里应恢复成严格比较。</p>
     */
    private static boolean ownerMatches(String requestOwner, String sessionOwner) {
        if (isBlank(requestOwner) || isBlank(sessionOwner)) {
            return true;
        }
        return requestOwner.equals(sessionOwner);
    }

    /**
     * 业务侧字符串 ID：不限制字符集（保持原样，不做数值转换），但必须是单行、无首尾空白的非空字符串。
     */
    private static String requireBusinessId(String value, String field) {
        if (isBlank(value)) {
            throw badRequest(field + "不能为空");
        }
        if (!value.equals(value.strip())) {
            throw badRequest(field + "不能包含首尾空格");
        }
        if (value.length() > BUSINESS_ID_MAX_LENGTH) {
            throw badRequest(field + "长度不能超过" + BUSINESS_ID_MAX_LENGTH);
        }
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current < 0x20 || current == 0x7F) {
                throw badRequest(field + "不能包含控制字符");
            }
        }
        return value;
    }

    /** 应用 ID、知识库 ID 是平台内部十进制主键，只接受原始十进制串。 */
    private static String requireDecimalId(String value, String field, boolean required) {
        if (isBlank(value)) {
            if (required) {
                throw badRequest(field + "不能为空");
            }
            return null;
        }
        if (value.length() > DECIMAL_ID_MAX_LENGTH || !value.matches("[0-9]+")) {
            throw badRequest(field + "必须是原始十进制字符串");
        }
        return value;
    }

    private static void requireSameScope(AiragTextbookSession session, String appId, String knowledgeId) {
        if (appId != null && session.getAppId() != null && !session.getAppId().equals(appId)) {
            throw new TextbookSessionException(40902, "教材应用已变更，请使用新的会话 ID");
        }
        if (knowledgeId != null && session.getKnowledgeId() != null
                && !session.getKnowledgeId().equals(knowledgeId)) {
            throw new TextbookSessionException(40901, "知识库已变更，请使用新的会话 ID");
        }
    }

    /** 会话必须存在、未逻辑删除；不满足时对外统一是「不存在」，不泄漏归属与删除状态。 */
    private AiragTextbookSession loadExistingSession(String sessionId) {
        AiragTextbookSession session = sessionMapper.selectById(sessionId);
        if (session == null || isDeleted(session)) {
            throw notFound();
        }
        return session;
    }

    private static boolean isDeleted(AiragTextbookSession session) {
        return session.getDelFlag() != null && session.getDelFlag() != 0;
    }

    private static int turnCountOf(AiragTextbookSession session) {
        return session.getTurnCount() == null ? 0 : session.getTurnCount();
    }

    private static int contextVersionOf(AiragTextbookSession session) {
        return session.getContextVersion() == null ? 0 : session.getContextVersion();
    }

    private static int indexOf(AiragTextbookMessage message) {
        return message.getTurnIndex() == null ? 0 : message.getTurnIndex();
    }

    private static int boundedPageSize(int pageSize) {
        if (pageSize <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(pageSize, MAX_PAGE_SIZE);
    }

    private static String truncate(String text, int maxLength) {
        int count = text.codePointCount(0, text.length());
        return count <= maxLength ? text : text.substring(0, text.offsetByCodePoints(0, maxLength));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static TextbookSessionException badRequest(String message) {
        return new TextbookSessionException(40001, message);
    }

    private static TextbookSessionException notFound() {
        return new TextbookSessionException(40401, "会话不存在或无权访问");
    }
}
