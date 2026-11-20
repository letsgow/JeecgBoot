package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class TextbookEndpointContractTest {
    @Test
    void sourceEndpointsAcceptOptionalTextbookIdentity() throws Exception {
        assertOptional(TextbookSourceController.class.getMethod("uploadGraph",
                String.class, MultipartFile.class, String.class), 2, "textbookId");
        assertOptional(TextbookSourceController.class.getMethod("list",
                String.class, String.class, String.class), 2, "textbookId");
        assertOptional(TextbookSourceController.class.getMethod("clear",
                String.class, String.class, String.class), 2, "textbookId");
        assertOptional(TextbookSourceController.class.getMethod("build",
                String.class, String.class), 1, "textbookId");
    }

    @Test
    void chunkEndpointAcceptsOptionalPublishedImportIdentity() throws Exception {
        assertOptional(TextbookChatController.class.getMethod("chunk",
                String.class, String.class, String.class), 2, "importId");
    }

    private static void assertOptional(Method method, int position, String name) {
        RequestParam parameter = method.getParameters()[position].getAnnotation(RequestParam.class);
        assertNotNull(parameter);
        assertEquals(name, parameter.value());
        assertFalse(parameter.required());
    }
}
