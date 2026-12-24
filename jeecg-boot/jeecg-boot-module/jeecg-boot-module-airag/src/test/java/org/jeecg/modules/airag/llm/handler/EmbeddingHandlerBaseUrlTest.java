package org.jeecg.modules.airag.llm.handler;

import org.jeecg.ai.factory.AiModelOptions;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class EmbeddingHandlerBaseUrlTest {

    @Test
    void stripsTrailingServicesSegmentForQwen() {
        assertEquals(
                "https://dashscope.aliyuncs.com/api/v1",
                EmbeddingHandler.normalizeBaseUrl("QWEN", "https://dashscope.aliyuncs.com/api/v1/services/")
        );
        assertEquals(
                "https://dashscope.aliyuncs.com/api/v1",
                EmbeddingHandler.normalizeBaseUrl("qwen", "https://dashscope.aliyuncs.com/api/v1/services")
        );
        assertEquals(
                "https://dashscope.aliyuncs.com/api/v1",
                EmbeddingHandler.normalizeBaseUrl("QWEN", "https://dashscope.aliyuncs.com/api/v1")
        );
    }

    @Test
    void leavesNonQwenAndEmptyUrlsUnchanged() {
        assertEquals(
                "https://example.com/api/v1/services/",
                EmbeddingHandler.normalizeBaseUrl("OPENAI", "https://example.com/api/v1/services/")
        );
        assertEquals("", EmbeddingHandler.normalizeBaseUrl("QWEN", ""));
        assertNull(EmbeddingHandler.normalizeBaseUrl("QWEN", null));
    }

    @Test
    void buildModelOptionsNormalizesQwenBaseUrlWithoutMutatingModel() {
        AiragModel model = new AiragModel();
        model.setProvider("QWEN");
        model.setModelName("qwen3.7-text-embedding");
        model.setBaseUrl("https://dashscope.aliyuncs.com/api/v1/services/");

        AiModelOptions options = EmbeddingHandler.buildModelOptions(model);

        assertEquals("https://dashscope.aliyuncs.com/api/v1", options.getBaseUrl());
        assertEquals("https://dashscope.aliyuncs.com/api/v1/services/", model.getBaseUrl());
    }
}
