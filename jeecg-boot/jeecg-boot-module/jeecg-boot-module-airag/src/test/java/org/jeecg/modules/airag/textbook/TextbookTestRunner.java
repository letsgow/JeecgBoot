package org.jeecg.modules.airag.textbook;

import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import java.io.PrintWriter;

/**
 * 用当前项目的 JUnit Launcher 运行定向测试，不依赖旧 Surefire 的报告适配器。
 *
 * <p>按包扫描而不是硬编码类名，新增测试类会自动纳入，避免漏跑。</p>
 */
public final class TextbookTestRunner {
    public static void main(String[] args) {
        var listener = new SummaryGeneratingListener();
        var launcher = LauncherFactory.create();
        launcher.registerTestExecutionListeners(listener);
        launcher.execute(LauncherDiscoveryRequestBuilder.request().selectors(
                DiscoverySelectors.selectPackage("org.jeecg.modules.airag.textbook")).build());
        var summary = listener.getSummary();
        summary.printTo(new PrintWriter(System.out, true));
        summary.printFailuresTo(new PrintWriter(System.out, true));
        if (summary.getTestsFoundCount() == 0 || summary.getTotalFailureCount() > 0
                || summary.getTestsAbortedCount() > 0 || summary.getTestsSkippedCount() > 0
                || summary.getTestsSucceededCount() != summary.getTestsFoundCount()) {
            System.exit(1);
        }
    }
}
