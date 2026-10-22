package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSONObject;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.common.util.oConvertUtils;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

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
        if (oConvertUtils.isEmpty(app.getModelId())) {
            throw new JeecgBootException("教材应用未配置模型，请在应用设置中选择远端模型：" + app.getName());
        }
        JSONObject metadata = parseMetadata(app.getMetadata());
        return new ResolvedAgent(app.getId(), app.getModelId(), app.getPrompt(),
                readDouble(metadata, "temperature"), readDouble(metadata, "topP"),
                readInteger(metadata, "maxTokens"));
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
                                Double temperature, Double topP, Integer maxTokens) {
    }
}
