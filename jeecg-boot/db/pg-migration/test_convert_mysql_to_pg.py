import re
import unittest
from collections import Counter
from pathlib import Path

from convert_mysql_to_pg import convert_ddl


HERE = Path(__file__).resolve().parent
FLYWAY = HERE.parents[1] / 'jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql'


class KeyConversionTest(unittest.TestCase):
    def test_final_unique_index(self):
        sql, _ = convert_ddl("""CREATE TABLE `airag_app` (
  `id` varchar(36) NOT NULL COMMENT 'a, b (',
  `share_token` varchar(64) DEFAULT NULL COMMENT '令牌',
  PRIMARY KEY (`id`),
  UNIQUE INDEX `idx_airag_app_share_token`(`share_token`) USING BTREE
) ENGINE=InnoDB;""")
        self.assertIn('PRIMARY KEY ("id")', sql)
        self.assertIn('CREATE UNIQUE INDEX IF NOT EXISTS idx_airag_app_share_token ON airag_app ("share_token");', sql)

    def test_incomplete_key_is_rejected(self):
        with self.assertRaises(ValueError):
            convert_ddl('CREATE TABLE `records` (\n`id` int,\nKEY `broken` (`id`\n) ENGINE=InnoDB;')

    def test_shipped_tables_and_keys_match_source(self):
        # 原始 dump 每个键占一行。从原文读取列清单，不调用转换器来推断预期。
        for output, sources in [
            ('01_schema.sql', [HERE.parent / 'jeecgboot-mysql-5.7.sql']),
            ('02_extra_tables.sql', [FLYWAY / 'V3.9.5_2__textbook_session_history.sql', FLYWAY / 'V3.9.5_3__airag_chat_history.sql']),
        ]:
            with self.subTest(file=output):
                expected_keys, actual_keys = Counter(), Counter()
                expected_columns, actual_columns = {}, {}
                for source in sources:
                    table = None
                    for line in source.read_text().splitlines():
                        start = re.match(r'CREATE TABLE (?:IF NOT EXISTS )?`(\w+)`', line)
                        if start:
                            table = start[1].lower()
                            expected_columns[table] = []
                        elif line.startswith(')'):
                            table = None
                        elif table:
                            col = re.match(r'\s*`(\w+)`\s', line)
                            if col:
                                expected_columns[table].append(col[1].lower())
                            key = re.match(r'\s*(PRIMARY KEY|UNIQUE (?:INDEX|KEY)|INDEX|KEY)\s*(?:`\w+`\s*)?\((.*)\)', line)
                            if key:
                                kind = key[1].split()[0]
                                cols = tuple(re.findall(r'`(\w+)`', key[2].lower()))
                                expected_keys[table, 'INDEX' if kind == 'KEY' else kind, cols] += 1
                for line in (HERE / output).read_text().splitlines():
                    start = re.match(r'CREATE TABLE IF NOT EXISTS (\w+)', line)
                    col = re.match(r'^\s*"(\w+)"\s', line)
                    idx = re.match(r'^CREATE (UNIQUE )?INDEX IF NOT EXISTS \S+ ON (\w+) \((.*)\);', line)
                    if start:
                        table = start[1]
                        actual_columns[table] = []
                    elif col:
                        actual_columns[table].append(col[1])
                    elif line.lstrip().startswith('PRIMARY KEY'):
                        actual_keys[table, 'PRIMARY', tuple(re.findall(r'"(\w+)"', line))] += 1
                    elif idx:
                        actual_keys[idx[2], 'UNIQUE' if idx[1] else 'INDEX', tuple(re.findall(r'"(\w+)"', idx[3]))] += 1
                self.assertEqual(expected_columns, actual_columns)
                self.assertEqual(expected_keys, actual_keys)
