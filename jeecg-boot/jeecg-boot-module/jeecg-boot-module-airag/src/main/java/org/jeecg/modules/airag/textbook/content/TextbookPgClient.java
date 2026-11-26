package org.jeecg.modules.airag.textbook.content;

import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.SecurityUtils;
import org.jeecg.common.system.vo.LoginUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 教材内容、图谱与审核流的 PostgreSQL 连接器。
 *
 * <p>直接复用现有 {@code jeecg.ai-rag.embed-store.*} 的 PG 实例（本地为 docker-compose.local.yml
 * 的 jeecg_pgvector），零新增中间件与数据源配置。</p>
 */
@Slf4j
@Component
public class TextbookPgClient {

    @Autowired
    private Environment environment;

    @FunctionalInterface
    public interface SqlWork<T> {
        T run(Connection conn) throws Exception;
    }

    public Connection openConnection() throws SQLException {
        String host = prop("jeecg.ai-rag.embed-store.host", "127.0.0.1");
        String port = prop("jeecg.ai-rag.embed-store.port", "15432");
        String database = prop("jeecg.ai-rag.embed-store.database", "jeecg_pgvector");
        String user = prop("jeecg.ai-rag.embed-store.user", "postgres");
        String password = prop("jeecg.ai-rag.embed-store.password", "postgres");
        String url = "jdbc:postgresql://" + host + ":" + port + "/" + database + "?connectTimeout=10&socketTimeout=30";
        return DriverManager.getConnection(url, user, password);
    }

    public <T> T withConnection(SqlWork<T> work) throws Exception {
        try (Connection conn = openConnection()) {
            return work.run(conn);
        }
    }

    public <T> T inTransaction(SqlWork<T> work) throws Exception {
        try (Connection conn = openConnection()) {
            boolean oldAuto = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (Exception e) {
                try {
                    conn.rollback();
                } catch (SQLException ignored) {
                }
                throw e;
            } finally {
                try {
                    conn.setAutoCommit(oldAuto);
                } catch (SQLException ignored) {
                }
            }
        }
    }

    public Map<String, Object> health() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", true);
        try (Connection conn = openConnection()) {
            boolean valid = conn.isValid(3);
            out.put("ok", valid);
            out.put("database", valid ? "ok" : "down");
            out.put("storage", "database");
            out.put("writable", valid);
        } catch (Exception e) {
            log.warn("教材 PG 健康检查失败: {}", e.getMessage());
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

    private String prop(String key, String fallback) {
        if (environment == null) return fallback;
        String val = environment.getProperty(key);
        return (val == null || val.isBlank()) ? fallback : val.trim();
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
