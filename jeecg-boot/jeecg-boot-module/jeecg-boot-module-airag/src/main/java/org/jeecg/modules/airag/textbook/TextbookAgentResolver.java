package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSONObject;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.common.util.oConvertUtils;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 把教材 agent 对应的 AI 应用解析成远端模型与提示词。
 *
 * <p>教材问答按 {@code appId} 读取 {@code airag_app}，复用该应用在页面上配置的
 * 远端模型、提示词与采样参数，因此每本教材可以各自建一个 agent 独立调整，
 * 不需要改动代码或 yml。</p>
 */
@Service
public class TextbookAgentResolver {

    @Autowired
    private AiragAppMapper airagAppMapper;

    /**
     * 读取应用配置。
     *
     * @param appId AI 应用 ID
     * @return 该应用的模型 ID、提示词与采样参数
     */
    public ResolvedAgent resolve(String appId) {
        if (oConvertUtils.isEmpty(appId)) {
            throw new JeecgBootException("请提供教材应用 ID");
        }
        AiragApp app = airagAppMapper.getByIdIgnoreTenant(appId);
        if (app == null) {
            throw new JeecgBootException("教材应用不存在：" + appId);
        }
        return resolve(app, parseMetadata(app.getMetadata()));
    }

    /**
     * 权限和模型配置使用同一份应用快照。
     *
     * <p>网页问答由应用绑定的知识库决定本轮知识库：请求未传 knowledgeId 时取绑定的第一个有效 ID，
     * 传了则必须包含在绑定范围内。</p>
     */
    Optional<ResolvedStudy> resolveStudy(String appId, String textbookId, String knowledgeId) {
        if (appId == null || !appId.matches("[0-9]{1,32}") || oConvertUtils.isEmpty(textbookId)) {
            return Optional.empty();
        }
        AiragApp app = airagAppMapper.getByIdIgnoreTenant(appId);
        if (app == null) return Optional.empty();
        List<String> boundKnowledgeIds = boundKnowledgeIds(app.getKnowledgeIds());
        if (boundKnowledgeIds.isEmpty()) return Optional.empty();
        String resolvedKnowledgeId;
        if (oConvertUtils.isEmpty(knowledgeId)) {
            resolvedKnowledgeId = boundKnowledgeIds.get(0);
        } else {
            String requestedKnowledgeId = knowledgeId.trim();
            if (!boundKnowledgeIds.contains(requestedKnowledgeId)) return Optional.empty();
            resolvedKnowledgeId = requestedKnowledgeId;
        }
        JSONObject metadata = parseMetadata(app.getMetadata());
        String boundTextbookId = metadata == null ? null : metadata.getString("textbookId");
        if (!oConvertUtils.isEmpty(boundTextbookId) && !textbookId.equals(boundTextbookId.trim())) return Optional.empty();
        String resolvedTextbookId = oConvertUtils.isEmpty(boundTextbookId) ? textbookId : boundTextbookId.trim();
        return Optional.of(new ResolvedStudy(resolve(app, metadata, resolvedTextbookId), resolvedKnowledgeId));
    }

    /**
     * 按应用 ID 取默认知识库：绑定的第一个有效十进制 ID。
     *
     * <p>与 {@link #resolveStudy} 的「未传 knowledgeId」分支保持同一口径，供只传 appId 的会话接口复用，
     * 避免会话表里的 knowledge_id 与网页问答实际检索的知识库不一致。</p>
     */
    public String resolveKnowledgeId(String appId) {
        if (oConvertUtils.isEmpty(appId)) {
            throw new JeecgBootException("请提供教材应用 ID");
        }
        AiragApp app = airagAppMapper.getByIdIgnoreTenant(appId);
        if (app == null) {
            throw new JeecgBootException("教材应用不存在：" + appId);
        }
        List<String> boundKnowledgeIds = boundKnowledgeIds(app.getKnowledgeIds());
        if (boundKnowledgeIds.isEmpty()) {
            throw new JeecgBootException("教材应用未绑定知识库：" + appId);
        }
        return boundKnowledgeIds.get(0);
    }

    /** 应用知识库支持逗号分隔的多个 ID，忽略历史数据里的空白字符。 */
    private List<String> boundKnowledgeIds(String knowledgeIds) {
        List<String> result = new ArrayList<>();
        if (oConvertUtils.isEmpty(knowledgeIds)) {
            return result;
        }
        for (String boundId : knowledgeIds.split(",")) {
            String trimmed = boundId.trim();
            if (trimmed.matches("[0-9]{1,32}")) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private ResolvedAgent resolve(AiragApp app, JSONObject metadata) {
        return resolve(app, metadata, metadata == null ? null : metadata.getString("textbookId"));
    }

    private ResolvedAgent resolve(AiragApp app, JSONObject metadata, String textbookId) {
        if (oConvertUtils.isEmpty(app.getModelId())) {
            throw new JeecgBootException("教材应用未配置模型，请在应用设置中选择远端模型：" + app.getName());
        }
        return new ResolvedAgent(app.getId(), app.getModelId(), app.getPrompt(),
                readDouble(metadata, "temperature"), readDouble(metadata, "topP"),
                readInteger(metadata, "maxTokens"), textbookId);
    }

    /** metadata 是应用保存的采样参数 JSON，缺失或非法时按未配置处理。 */
    private JSONObject parseMetadata(String metadata) {
        if (oConvertUtils.isEmpty(metadata)) {
            return new JSONObject();
        }
        try {
            return JSONObject.parseObject(metadata);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private Double readDouble(JSONObject metadata, String key) {
        if (metadata == null || !metadata.containsKey(key)) {
            return null;
        }
        try {
            return metadata.getDouble(key);
        } catch (Exception e) {
            return null;
        }
    }

    private Integer readInteger(JSONObject metadata, String key) {
        if (metadata == null || !metadata.containsKey(key)) {
            return null;
        }
        try {
            return metadata.getInteger(key);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 教材 agent 的解析结果。
     *
     * @param appId       应用 ID
     * @param modelId     远端对话模型记录 ID
     * @param prompt      应用提示词，可为空
     * @param temperature 采样温度，可为空
     * @param topP        采样 topP，可为空
     * @param maxTokens   最大输出长度，可为空
     */
    public record ResolvedAgent(String appId, String modelId, String prompt,
                                Double temperature, Double topP, Integer maxTokens, String textbookId) {
        public ResolvedAgent(String appId, String modelId, String prompt, Double temperature, Double topP, Integer maxTokens) {
            this(appId, modelId, prompt, temperature, topP, maxTokens, null);
        }
    }

    /** 网页问答鉴权结果：解析出的应用配置及本轮实际使用的知识库 ID。 */
    record ResolvedStudy(ResolvedAgent agent, String knowledgeId) {
    }
}
