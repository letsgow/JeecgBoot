-- 教材块 JSON 迁移，适用于 MySQL 5.7 / 8.0；不修改 PostgreSQL，不创建库或数据表。
-- 执行前：备份现有教材表，并暂停教材上传、删除、构建；在现有 MySQL 数据库内执行。
-- 使用支持 DELIMITER 的 mysql 客户端执行。本脚本只升级已存在的教材表。
-- 新列及索引通过 information_schema 判断，允许重复执行；MySQL DDL 会隐式提交，
-- 因此先完成全部暂存身份审计，再修改结构。异常后修复原因并重新执行即可。
-- 不删除、合并、转换历史 Markdown 或正式版本；历史 source_refs / blocks_json 保持 NULL。
-- 历史 graph 暂存若没有 textbook_id，必须由操作员确认所属教材后补齐 19 位字符串 ID。
-- 同一业务身份的重复暂存记录也必须由操作员备份并确认保留哪一条，本脚本不会代为删除。
-- 可先审计：
-- SELECT id, knowledge_id, category, textbook_id, unit_id, lesson_id, filename
-- FROM airag_textbook_source ORDER BY knowledge_id, category, textbook_id;
-- 正式新导入只接受块 JSON；旧暂存 .md 不会被此脚本转换，需重新上传对应课时 JSON。

DROP PROCEDURE IF EXISTS migrate_textbook_block_json;
DELIMITER $$
CREATE PROCEDURE migrate_textbook_block_json()
BEGIN
    DECLARE invalid_count BIGINT DEFAULT 0;

    IF DATABASE() IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '请选择现有教材 MySQL 数据库后执行迁移';
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_source') THEN
        SELECT COUNT(*) INTO invalid_count FROM airag_textbook_source
        WHERE category NOT IN ('textbook', 'graph')
           OR textbook_id IS NULL OR textbook_id NOT REGEXP '^[0-9]{19}$'
           OR (category = 'textbook' AND
               (unit_id IS NULL OR unit_id NOT REGEXP '^[0-9]{19}$'
                OR lesson_id IS NULL OR lesson_id NOT REGEXP '^[0-9]{19}$'));
        IF invalid_count > 0 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '暂存存在无归属或非法身份，请审计并补齐 graph 教材ID';
        END IF;

        SELECT COUNT(*) INTO invalid_count FROM (
            SELECT knowledge_id, category, textbook_id,
                   CASE WHEN category = 'graph' THEN '' ELSE unit_id END AS normalized_unit,
                   CASE WHEN category = 'graph' THEN '' ELSE lesson_id END AS normalized_lesson
            FROM airag_textbook_source
            GROUP BY knowledge_id, category, textbook_id, normalized_unit, normalized_lesson
            HAVING COUNT(*) > 1
        ) duplicate_sources;
        IF invalid_count > 0 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '暂存存在重复业务身份，请备份并人工处理，不会自动删除';
        END IF;
    END IF;

    SELECT COUNT(*) INTO invalid_count FROM information_schema.columns
    WHERE table_schema = DATABASE() AND
      ((table_name = 'airag_textbook_lesson' AND column_name = 'blocks_json')
       OR (table_name = 'airag_textbook_chunk' AND column_name = 'source_refs'))
      AND data_type <> 'json';
    IF invalid_count > 0 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '现有 blocks_json/source_refs 类型非JSON，请先人工确认兼容';
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_source' AND index_name = 'source_identity') THEN
        SELECT COUNT(*) INTO invalid_count FROM (
            SELECT index_name FROM information_schema.statistics
            WHERE table_schema = DATABASE() AND table_name = 'airag_textbook_source'
              AND index_name = 'source_identity'
            GROUP BY index_name
            HAVING MAX(non_unique) <> 0 OR MAX(sub_part) IS NOT NULL OR
                GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ',')
                <> 'knowledge_id,category,textbook_id,unit_id,lesson_id'
        ) incompatible_index;
        IF invalid_count > 0 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '现有 source_identity 索引定义不兼容，请先人工确认';
        END IF;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_lesson')
       AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
                   AND table_name = 'airag_textbook_lesson' AND column_name = 'blocks_json') THEN
        ALTER TABLE airag_textbook_lesson ADD COLUMN blocks_json JSON NULL;
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_lesson' AND column_name = 'markdown'
               AND is_nullable = 'NO') THEN
        ALTER TABLE airag_textbook_lesson MODIFY COLUMN markdown LONGTEXT NULL;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_section')
       AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
                   AND table_name = 'airag_textbook_section' AND column_name = 'heading_block_id') THEN
        ALTER TABLE airag_textbook_section ADD COLUMN heading_block_id VARCHAR(128) NULL;
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_section' AND column_name = 'start_offset'
               AND is_nullable = 'NO') THEN
        ALTER TABLE airag_textbook_section MODIFY COLUMN start_offset INT NULL;
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_section' AND column_name = 'end_offset'
               AND is_nullable = 'NO') THEN
        ALTER TABLE airag_textbook_section MODIFY COLUMN end_offset INT NULL;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_chunk')
       AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
                   AND table_name = 'airag_textbook_chunk' AND column_name = 'source_refs') THEN
        ALTER TABLE airag_textbook_chunk ADD COLUMN source_refs JSON NULL;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_section' AND column_name = 'data_hash')
       AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
                       AND table_name = 'airag_textbook_section' AND column_name = 'source_ref') THEN
        ALTER TABLE airag_textbook_section CHANGE COLUMN data_hash source_ref VARCHAR(128) NULL;
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_graph_link' AND column_name = 'data_hash')
       AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
                       AND table_name = 'airag_textbook_graph_link' AND column_name = 'source_ref') THEN
        ALTER TABLE airag_textbook_graph_link CHANGE COLUMN data_hash source_ref VARCHAR(128) NULL;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE()
               AND table_name = 'airag_textbook_source') THEN
        UPDATE airag_textbook_source SET unit_id = '', lesson_id = ''
        WHERE category = 'graph' AND (unit_id IS NULL OR lesson_id IS NULL
                                      OR unit_id <> '' OR lesson_id <> '');
        IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
                   AND table_name = 'airag_textbook_source'
                   AND column_name IN ('textbook_id', 'unit_id', 'lesson_id') AND is_nullable = 'YES') THEN
            ALTER TABLE airag_textbook_source
                MODIFY COLUMN textbook_id VARCHAR(32) NOT NULL,
                MODIFY COLUMN unit_id VARCHAR(32) NOT NULL DEFAULT '',
                MODIFY COLUMN lesson_id VARCHAR(32) NOT NULL DEFAULT '';
        END IF;

        IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
                   AND table_name = 'airag_textbook_source' AND index_name = 'source_file') THEN
            ALTER TABLE airag_textbook_source DROP INDEX source_file;
        END IF;
        IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
                       AND table_name = 'airag_textbook_source' AND index_name = 'source_identity') THEN
            ALTER TABLE airag_textbook_source ADD UNIQUE KEY source_identity
                (knowledge_id, category, textbook_id, unit_id, lesson_id);
        END IF;
        IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
                       AND table_name = 'airag_textbook_source' AND index_name = 'knowledge_textbook') THEN
            ALTER TABLE airag_textbook_source ADD KEY knowledge_textbook
                (knowledge_id, textbook_id, category);
        END IF;
    END IF;
END$$
DELIMITER ;
CALL migrate_textbook_block_json();
DROP PROCEDURE IF EXISTS migrate_textbook_block_json;
