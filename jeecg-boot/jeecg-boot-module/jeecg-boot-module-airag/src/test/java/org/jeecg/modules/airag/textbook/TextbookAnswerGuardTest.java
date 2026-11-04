package org.jeecg.modules.airag.textbook;

import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 回答侧护栏的纯函数测试：重复退化检测与输出长度上限。
 *
 * <p>两条护栏针对同一类事故：模型一旦进入词链循环，会把几千字废话一路吐到连接断开。
 * 这里验证的正是「正常长回答不能误杀、真退化必须截住」和「没配 maxTokens 也必须有限」。</p>
 */
class TextbookAnswerGuardTest {

    @Test
    void shortAnswerIsNeverFlagged() {
        assertEquals(-1, TextbookRepetitionGuard.degenerateOffset("心理健康是指各类心理活动正常。"));
        assertEquals(-1, TextbookRepetitionGuard.degenerateOffset(null));
    }

    @Test
    void longAnswerWithSentenceBreaksIsNotFlagged() {
        assertEquals(-1, TextbookRepetitionGuard.degenerateOffset(longNormalAnswer()),
                "句句有标点的正常长回答不能当成退化");
    }

    @Test
    void wordChainWithoutPunctuationIsCutAtTheLastCompleteSentence() {
        String prefix = longNormalAnswer();
        // 实测退化就是从这类四字词串开始的：几百字里没有一个句末标点
        String wordChain = "健康安全隐患干预纠正不良倾向防止扩散蔓延后果严重不容忽视".repeat(40);

        int offset = TextbookRepetitionGuard.degenerateOffset(prefix + wordChain);

        assertEquals(prefix.length(), offset, "应截到最后一句结尾，把整段词链丢掉");
    }

    @Test
    void wordChainFromTheVeryBeginningKeepsOnlyAShortOpening() {
        String wordChain = "健康安全隐患干预纠正不良倾向防止扩散蔓延后果严重不容忽视".repeat(40);

        assertEquals(TextbookRepetitionGuard.MIN_KEEP_CHARS,
                TextbookRepetitionGuard.degenerateOffset(wordChain),
                "一句都没写完时保留开头一小段，不要返回空回答");
    }

    @Test
    void repeatedTailIsCutBackToItsFirstCopy() {
        String prefix = longNormalAnswer();
        String repeatedSentence = "请及时就医并做好记录。";

        // 流式场景下第三遍刚写完就会被拦下
        int offset = TextbookRepetitionGuard.degenerateOffset(prefix + repeatedSentence.repeat(3));

        assertEquals(prefix.length() + repeatedSentence.length(), offset,
                "第一遍保留，后面复读的几遍全部丢掉");
    }

    @Test
    void missingMaxTokensFallsBackToTheDefaultCap() {
        AIChatParams params = new AIChatParams();

        TextbookChatService.applySamplingParams(params, agent(null, null, null));

        assertEquals(Integer.valueOf(TextbookChatService.DEFAULT_MAX_TOKENS), params.getMaxTokens(),
                "应用没配输出上限时也要有止损线，否则退化会一直吐");
    }

    @Test
    void configuredSamplingParamsWinOverTheDefaults() {
        AIChatParams params = new AIChatParams();

        TextbookChatService.applySamplingParams(params, agent(0.3, 0.8, 800));

        assertEquals(Double.valueOf(0.3), params.getTemperature());
        assertEquals(Double.valueOf(0.8), params.getTopP());
        assertEquals(Integer.valueOf(800), params.getMaxTokens());
    }

    /**
     * 生成一段正常的长回答：整体超过退化阈值，但每句都不同且句末有标点。
     *
     * <p>句子长度随序号变化，避免构造出来的"正常文本"自己就是周期性的。</p>
     */
    private static String longNormalAnswer() {
        StringBuilder answer = new StringBuilder();
        for (int index = 0; answer.length() <= TextbookRepetitionGuard.RUN_LIMIT; index++) {
            answer.append("第").append(index).append("句").append("字".repeat(index % 7))
                    .append("说明心理健康的一个方面，与情绪和人际有关。");
        }
        return answer.toString();
    }

    private static TextbookAgentResolver.ResolvedAgent agent(Double temperature, Double topP, Integer maxTokens) {
        return new TextbookAgentResolver.ResolvedAgent("app-1", "model-1", "", temperature, topP, maxTokens);
    }
}
