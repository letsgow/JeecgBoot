package org.jeecg.modules.airag.textbook;

import org.jeecg.common.exception.JeecgBootException;
import org.springframework.core.env.Environment;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 从 Spring 环境读取教材工具所需的配置。
 *
 * <p>只读取已有配置项，不新增配置、不改动现有配置结构。
 * 输出结构与 {@link TextbookImportService#setting} 期望的嵌套 Map 一致，
 * 使 Web 入口与命令行入口共用同一套连接与模型解析逻辑。</p>
 */
public final class TextbookConfigLoader {
    /** 教材工具依赖的配置路径，与 application-dev.yml 保持一致。 */
    private static final String[] REQUIRED_KEYS = {
            "spring.datasource.dynamic.datasource.master.url",
            "spring.datasource.dynamic.datasource.master.username",
            "spring.datasource.dynamic.datasource.master.password",
            "jeecg.ai-rag.embed-store.host",
            "jeecg.ai-rag.embed-store.port",
            "jeecg.ai-rag.embed-store.database",
            "jeecg.ai-rag.embed-store.user",
            "jeecg.ai-rag.embed-store.password",
            "jeecg.ai-rag.embed-store.table",
            "jeecg.ai-chat.ai-model-embed.provider",
            "jeecg.ai-chat.ai-model-embed.model",
            "jeecg.ai-chat.ai-model-embed.apiHost",
            "jeecg.ai-chat.ai-model-embed.apiKey",
    };

    private TextbookConfigLoader() {
    }

    /** 按点分路径构造嵌套 Map，缺失项直接报错，避免静默使用错误默认值。 */
    public static Map<String, Object> fromEnvironment(Environment environment) {
        if (environment == null) throw new JeecgBootException("无法读取应用配置");
        Map<String, Object> root = new LinkedHashMap<>();
        for (String key : REQUIRED_KEYS) {
            String value = environment.getProperty(key);
            if (value == null || value.isBlank()) {
                throw new JeecgBootException("缺少教材问答所需配置：" + key);
            }
            put(root, key, value);
        }
        return root;
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> root, String path, String value) {
        String[] parts = path.split("\\.");
        Map<String, Object> current = root;
        for (int i = 0; i < parts.length - 1; i++) {
            current = (Map<String, Object>) current.computeIfAbsent(parts[i], ignored -> new LinkedHashMap<>());
        }
        current.put(parts[parts.length - 1], value);
    }
}
