package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import org.springframework.core.env.StandardEnvironment;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

final class TextbookRecallEvalSupport {
    private TextbookRecallEvalSupport() { }

    @SuppressWarnings("unchecked")
    static Map<String, Object> loadConfig(Path path) throws Exception {
        if (!Set.of("application-dev.yml", "application-local.yml").contains(path.getFileName().toString())) {
            throw new IllegalArgumentException("离线评测只接受 application-dev.yml / application-local.yml");
        }
        try (InputStream input = Files.newInputStream(path)) {
            Object yaml = new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
            if (!(yaml instanceof Map<?, ?>)) throw new IllegalArgumentException("配置必须是 YAML 对象");
            return (Map<String, Object>) resolve(yaml, new StandardEnvironment());
        }
    }

    private static Object resolve(Object value, StandardEnvironment environment) {
        if (value instanceof String text) return environment.resolveRequiredPlaceholders(text);
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(String.valueOf(key), resolve(item, environment)));
            return result;
        }
        if (value instanceof List<?> list) return list.stream().map(item -> resolve(item, environment)).toList();
        return value;
    }

    static String required(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("缺少参数：--" + key);
        return value;
    }

    static String identifier(String value) {
        if (value == null || !value.matches("[0-9]{1,32}")) throw new IllegalArgumentException("业务 ID 必须为十进制字符串");
        return value;
    }

    static Connection open(Map<String, Object> config) throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", TextbookImportService.setting(config, "spring.datasource.dynamic.datasource.master.username"));
        properties.setProperty("password", TextbookImportService.setting(config, "spring.datasource.dynamic.datasource.master.password"));
        properties.setProperty("connectTimeout", "10000");
        properties.setProperty("socketTimeout", "30000");
        String url = TextbookImportService.setting(config,
                "spring.datasource.dynamic.datasource.master.url");
        Connection connection = DriverManager.getConnection(url + (url.contains("?") ? "&" : "?")
                + "connectionCollation=utf8mb4_0900_ai_ci", properties);
        try {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            return connection;
        } catch (SQLException error) {
            connection.close();
            throw error;
        }
    }

    static List<Map<String, Object>> rows(Connection connection, String sql, Object... parameters) throws SQLException {
        List<Map<String, Object>> values = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < parameters.length; index++) statement.setObject(index + 1, parameters[index]);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Map<String, Object> value = new LinkedHashMap<>();
                    for (int column = 1; column <= rows.getMetaData().getColumnCount(); column++) {
                        value.put(rows.getMetaData().getColumnLabel(column), rows.getString(column));
                    }
                    values.add(value);
                }
            }
        }
        return values;
    }

    static Map<String, Object> active(Connection connection, String knowledgeId, String textbookId) throws SQLException {
        List<Map<String, Object>> bindings = rows(connection,
                "SELECT b.textbook_id,b.active_import_id,i.model_key,i.dimension,i.vector_table,k.embed_id,"
                        + "m.model_name,m.provider,m.model_type,m.activate_flag"
                        + " FROM airag_textbook_binding b JOIN airag_textbook_import i ON i.id=b.active_import_id"
                        + " JOIN airag_knowledge k ON k.id=CONVERT(b.knowledge_id USING utf8mb4) COLLATE utf8mb4_unicode_ci"
                        + " LEFT JOIN airag_model m ON m.id=k.embed_id"
                        + " WHERE b.knowledge_id=? AND i.state='COMPLETE' ORDER BY b.textbook_id", knowledgeId);
        if (bindings.size() != 1 || !textbookId.equals(bindings.get(0).get("textbook_id"))) {
            throw new IllegalStateException("评测要求知识库仅绑定目标教材的一个 COMPLETE 版本，以匹配现有查询范围");
        }
        Map<String, Object> active = bindings.get(0);
        if (active.get("embed_id") == null || !"EMBED".equals(active.get("model_type"))
                || !"1".equals(active.get("activate_flag"))) {
            throw new IllegalStateException("评测必须使用知识库绑定且已启用的向量模型，禁止回退 YAML 默认模型");
        }
        return active;
    }

    static Map<String, Object> object(String json) {
        return json == null ? Map.of() : JSON.parseObject(json);
    }

    static String failure(Exception error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        if (String.valueOf(cause.getMessage()).contains("Operation not permitted")) {
            return "环境禁止网络连接（Operation not permitted）；未调用成功的题不计入指标";
        }
        if (error instanceof IllegalArgumentException || error instanceof IllegalStateException) return error.getMessage();
        if (error instanceof SQLException sql) return "数据库连接/只读查询失败，SQLState=" + sql.getSQLState()
                + "，cause=" + cause.getClass().getSimpleName();
        return "执行失败：" + error.getClass().getSimpleName() + "，cause=" + cause.getClass().getSimpleName()
                + "；请检查本地数据库及知识库向量模型连接";
    }
}
