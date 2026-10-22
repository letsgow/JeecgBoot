package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 教材服务的连接生命周期。
 *
 * <p>回归背景：SSE 问答里工具由模型回调线程执行，若服务在方法返回时就关闭连接，
 * 工具会全部报 "No operations allowed after connection closed"。
 * 因此连接必须能重新打开，且显式关闭后不再自动重连。</p>
 *
 * <p>这里只做结构性校验（不连数据库），因为连接是否真的能重建依赖真实环境。</p>
 */
class TextbookConnectionLifecycleTest {

    @Test
    void connectionFieldIsNotFinalSoItCanBeReopenedAfterBeingClosed() throws Exception {
        Field field = TextbookImportService.class.getDeclaredField("mysql");

        assertFalse(Modifier.isFinal(field.getModifiers()),
                "mysql 不能是 final，否则连接关闭后无法重开，工具会全部失败");
    }

    @Test
    void exposesASynchronizedConnectionAccessorThatAllToolsGoThrough() throws Exception {
        // 所有工具都经由 connection() 取连接，而不是直接读字段，
        // 这样连接失效时才能自动重建。
        Method method = TextbookImportService.class.getDeclaredMethod("connection");

        assertTrue(Modifier.isSynchronized(method.getModifiers()),
                "connection() 需要同步，避免多线程同时重连");
    }

    @Test
    void tracksAClosedFlagSoToolsCannotSilentlyReopenAfterShutdown() throws Exception {
        // 没有 closed 标记的话，close() 之后工具线程还会把连接重新打开，
        // 导致已结束的请求继续占用数据库连接。
        Field closedField = TextbookImportService.class.getDeclaredField("closed");

        assertTrue(Modifier.isVolatile(closedField.getModifiers()),
                "closed 需要 volatile，保证工具线程能看到关闭状态");
        assertFalse(Modifier.isFinal(closedField.getModifiers()),
                "closed 需要在 close() 时被置位，不能是 final");
    }

    @Test
    void closeIsDeclaredOnTheServiceSoCallersCanReleaseItDeterministically() throws Exception {
        Method close = TextbookImportService.class.getDeclaredMethod("close");

        assertTrue(Modifier.isSynchronized(close.getModifiers()),
                "close() 需要同步，避免与重连竞争");
    }
}
