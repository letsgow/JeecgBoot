package org.jeecg.modules.airag.textbook.content;

import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.SecurityUtils;
import org.jeecg.common.system.vo.LoginUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 教材内容、图谱与审核流数据库连接器。
 *
 * <p>内容、图谱、审核属于业务数据，走 Spring 主数据源（{@code spring.datasource.dynamic.master}，
 * 当前指向业务库 jeecg_clean），与只放向量的 {@code jeecg.ai-rag.embed-store}（jeecg_pgvector）完全解耦：
 * 向量库只保留 embeddings 系列表。</p>
 *
 * <p>连接统一通过 {@link DataSourceUtils} 获取与释放，参与 Spring 事务，并复用 Druid 连接池；
 * 不再每次调用新建 DriverManager 连接。</p>
 */
@Slf4j
@Component
public class TextbookPgClient {

    private final DataSource dataSource;

    @Autowired
    public TextbookPgClient(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @FunctionalInterface
    public interface SqlWork<T> {
        T run(Connection conn) throws Exception;
    }

    /**
     * 取一条连接交给调用方使用，调用方必须通过 {@link #releaseConnection(Connection)} 归还。
     * 不在此处关闭连接，避免破坏连接池与事务绑定。
     */
    public Connection openConnection() throws SQLException {
        return DataSourceUtils.getConnection(dataSource);
    }

    /** 归还连接：事务中获取的连接由事务结束统一释放，此处为空操作。 */
    public void releaseConnection(Connection connection) {
        DataSourceUtils.releaseConnection(connection, dataSource);
    }

    public <T> T withConnection(SqlWork<T> work) throws Exception {
        Connection conn = openConnection();
        try {
            return work.run(conn);
        } finally {
            releaseConnection(conn);
        }
    }

    /**
     * 在当前数据源上执行一段写操作。
     *
     * <p>已处于 Spring 事务中时加入外层事务，不自行提交或回滚；
     * 否则用一个显式事务包裹，异常时整体回滚。</p>
     */
    public <T> T inTransaction(SqlWork<T> work) throws Exception {
        Connection conn = openConnection();
        boolean participatesInExistingTransaction = DataSourceUtils.isConnectionTransactional(conn, dataSource);
        if (participatesInExistingTransaction) {
            try {
                return work.run(conn);
            } finally {
                releaseConnection(conn);
            }
        }

        boolean previousAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            T result = work.run(conn);
            conn.commit();
            return result;
        } catch (Exception exception) {
            try {
                conn.rollback();
            } catch (SQLException rollbackFailure) {
                exception.addSuppressed(rollbackFailure);
            }
            throw exception;
        } finally {
            try {
                conn.setAutoCommit(previousAutoCommit);
            } catch (SQLException ignored) {
                // 归还连接前恢复自动提交失败不影响业务结果，连接池会做最终校验。
            }
            releaseConnection(conn);
        }
    }

    public Map<String, Object> health() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", true);
        // 内容表与向量表已分库：这里只检查业务库中的教材内容表是否可读。
        String probeSql = "SELECT 1 FROM public.textbook_books LIMIT 1";
        try {
            Connection conn = openConnection();
            boolean valid;
            try {
                valid = conn.isValid(3);
                if (valid) {
                    try (java.sql.Statement statement = conn.createStatement()) {
                        statement.execute(probeSql);
                    }
                }
            } finally {
                releaseConnection(conn);
            }
            out.put("ok", valid);
            out.put("database", valid ? "ok" : "down");
            out.put("storage", "database");
            out.put("writable", valid);
        } catch (Exception e) {
            log.warn("教材内容库健康检查失败: {}", e.getMessage());
            out.put("ok", false);
            out.put("database", "down");
            out.put("storage", "database");
            out.put("writable", false);
            out.put("error", "无法连接教材内容数据库：" + e.getMessage());
        }
        return out;
    }

    public Actor currentActor() {
        try {
            Object principal = SecurityUtils.getSubject().getPrincipal();
            if (principal instanceof LoginUser user) {
                String id = notBlank(user.getUsername(), user.getId(), "admin");
                String name = notBlank(user.getRealname(), user.getUsername(), "管理员");
                boolean admin = "admin".equalsIgnoreCase(id)
                        || (user.getRoleCode() != null && user.getRoleCode().toLowerCase().contains("admin"));
                return new Actor(id, name, admin);
            }
        } catch (Exception ignored) {
        }
        return new Actor("admin", "管理员", true);
    }

    private static String notBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return "";
    }

    public record Actor(String id, String name, boolean admin) {
    }
}
