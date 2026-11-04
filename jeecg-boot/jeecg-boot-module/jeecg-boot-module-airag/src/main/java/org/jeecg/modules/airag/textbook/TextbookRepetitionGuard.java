package org.jeecg.modules.airag.textbook;

/**
 * 流式输出里的重复退化检测。
 *
 * <p>语言模型偶尔会掉进"词链"循环：每一小段都读得通，整段却没有语义推进，可以一直吐到
 * {@code maxTokens} 或连接断开为止。实测两种形态：一是几百到几千字里没有任何句末标点，
 * 靠四字词一路顺下去；二是同一段话原样重复好几遍。这里用这两个信号尽早发现，让调用方截断。</p>
 */
final class TextbookRepetitionGuard {

    /** 允许的最长「无句末标点、无换行」片段。正常中文长句远达不到这个长度。 */
    static final int RUN_LIMIT = 700;

    /**
     * 复读块的长度范围与重复遍数。
     *
     * <p>下限排除"的""是"这类正常重复用词，上限避免把整段正常回答当成复读块，
     * 三遍则是因为正常行文几乎不会把同一句话原样连写三次。</p>
     */
    static final int MIN_REPEAT_BLOCK = 5;
    static final int MAX_REPEAT_BLOCK = 60;
    static final int REPEATS_REQUIRED = 3;

    /** 退化从第一句就开始时至少保留的开头长度，避免截断成空回答。 */
    static final int MIN_KEEP_CHARS = 120;

    /** 可能结束一句话或一个列表项的字符；换行同样算收尾，列表本来就一列一行。 */
    private static final String BOUNDARY_CHARS = "。！？；!?;…\n";

    private TextbookRepetitionGuard() {
    }

    /**
     * 判断正文是否已经进入重复退化。
     *
     * @param text 本轮已生成的正文
     * @return 应当截断到的下标（保留该位置之前的完整句子）；{@code -1} 表示目前正常
     */
    static int degenerateOffset(CharSequence text) {
        if (text == null) {
            return -1;
        }
        int length = text.length();
        if (length <= RUN_LIMIT) {
            return -1;
        }
        int boundary = lastBoundaryIndex(text, length);
        if (length - boundary - 1 > RUN_LIMIT) {
            return keepEndOffset(boundary, length);
        }
        // 复读块再长也不会超过 MAX_REPEAT_BLOCK * REPEATS_REQUIRED，只需在这段尾巴里找
        int repeatStart = repeatedSuffixStart(text, Math.max(0, length - MAX_REPEAT_BLOCK * REPEATS_REQUIRED), length);
        if (repeatStart < 0) {
            return -1;
        }
        // 截到重复开始之前的那一句：重复的内容本身就是垃圾，不该留在答案里
        return keepEndOffset(lastBoundaryIndex(text, repeatStart), length);
    }

    /** 截到最后一句的结尾；一句都没写完时退化为保留开头一小段。 */
    private static int keepEndOffset(int boundary, int length) {
        if (boundary + 1 >= MIN_KEEP_CHARS) {
            return boundary + 1;
        }
        return Math.min(length, MIN_KEEP_CHARS);
    }

    /** 从尾部往前找最近的收尾字符；一个都没有时返回 -1。 */
    private static int lastBoundaryIndex(CharSequence text, int length) {
        for (int index = length - 1; index >= 0; index--) {
            if (BOUNDARY_CHARS.indexOf(text.charAt(index)) >= 0) {
                return index;
            }
        }
        return -1;
    }

    /**
     * 正文末尾是否已经连续重复了同一个块。
     *
     * <p>只比尾巴：退化正在发生时，复读的一定是最新写出来的那几遍。复读块长度从短到长试，
     * 这样 {@code "甲乙丙丁戊甲丙丁戊..."} 这种相位偏移的循环也能命中。</p>
     *
     * @return 复读开始的下标（保留第一遍）；没有复读时返回 {@code -1}
     */
    private static int repeatedSuffixStart(CharSequence text, int start, int end) {
        int available = end - start;
        int maxBlock = Math.min(MAX_REPEAT_BLOCK, available / REPEATS_REQUIRED);
        for (int block = MIN_REPEAT_BLOCK; block <= maxBlock; block++) {
            int firstCopyStart = end - block * REPEATS_REQUIRED;
            if (isRepeatedBlock(text, firstCopyStart, block)) {
                return firstCopyStart + block;
            }
        }
        return -1;
    }

    /** 从 {@code firstCopyStart} 起，是否连续 {@link #REPEATS_REQUIRED} 遍都是同一段文字。 */
    private static boolean isRepeatedBlock(CharSequence text, int firstCopyStart, int block) {
        int comparedLength = block * (REPEATS_REQUIRED - 1);
        for (int index = 0; index < comparedLength; index++) {
            if (text.charAt(firstCopyStart + index) != text.charAt(firstCopyStart + block + index)) {
                return false;
            }
        }
        return true;
    }
}
