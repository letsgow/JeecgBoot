#!/usr/bin/env python3
"""
从现有 MySQL 导出业务数据为 PostgreSQL COPY 格式。

为什么用 COPY 而不是 INSERT：
- 大字段（JSON、流程定义、富文本）里必然有单引号、反斜杠、换行，
  INSERT 语句需要精确转义，很容易出错。COPY 用制表符分隔 + 反斜杠转义，
  规则单一，PG 原生支持，速度快一个数量级。

表分三类：
  CORE    系统必需（用户/角色/菜单/字典/部门/AI配置），必须迁
  OPTIONAL 业务数据（对话历史、教材），按需迁
  SKIP    已删除模块（Online、报表、示例），不迁
"""

import sys
from pathlib import Path

import pymysql

MYSQL_CONFIG = {
    "host": "39.108.227.95",
    "port": 3306,
    "user": "jeecg_boot",
    "password": "dfy1DyAPOhESK3ssV9E9q&",
    "database": "jeecg-boot",
    "charset": "utf8mb4",
    "connect_timeout": 15,
}

# 系统必需数据
CORE_TABLES = [
    "sys_user",
    "sys_role",
    "sys_user_role",
    "sys_permission",
    "sys_role_permission",
    "sys_depart",
    "sys_depart_permission",
    "sys_depart_role",
    "sys_depart_role_permission",
    "sys_depart_role_user",
    "sys_dict",
    "sys_dict_item",
    "sys_category",
    "sys_position",
    "sys_role_index",
    "sys_role_index_vue3",
    "sys_data_source",
    "sys_tenant",
    "sys_tenant_pack",
    "sys_tenant_pack_perms",
    "sys_tenant_pack_user",
    "sys_third_account",
    "sys_third_app_config",
    "sys_check_rule",
    "sys_fill_rule",
    "sys_table_white_list",
    "sys_quartz_job",
    "sys_sms_template",
    # AI 配置
    "airag_model",
    "airag_app",
    "airag_knowledge",
    "airag_knowledge_doc",
    "airag_prompts",
    "airag_mcp",
    "airag_flow",
    "airag_ext_data",
    "aigc_word_template",
]

# 业务数据（按需）
OPTIONAL_TABLES = [
    "airag_chat_history",
    "airag_chat_retrieval",
    "airag_chat_retrieval_chunk",
    "airag_textbook_session",
    "airag_textbook_message",
    # 教材导入运行时自动建的表（见 TextbookImportService.createSchema）
    # 结构由代码在首次导入时自动创建，这里负责把已有数据搬过去
    "airag_textbook_import",
    "airag_textbook_binding",
    "airag_textbook_lesson",
    "airag_textbook_section",
    "airag_textbook_chunk",
    "airag_textbook_graph_entity",
    "airag_textbook_graph_relation",
    "airag_textbook_graph_link",
    "airag_textbook_source",
    # 教材内容 / 图谱 / 审核（原建在向量库 jeecg_pgvector，已迁到业务库）
    # 建表脚本见 db/textbook-content-pg-schema.sql；来源库是 PG 的 jeecg_pgvector，
    # 不在 MySQL 里，export_data.py（连 MySQL）跳过它们，由 04_textbook_content_data.sh 单独搬。
    # 以下仅作登记，便于核对迁移范围，实际导出由该脚本负责。
    # "textbook_books",
    # "content_documents",
    # "content_document_versions",
    # "graph_entities",
    # "graph_relations",
    # "graph_meta",
    # "graph_ops",
    # "graph_snapshots",
    # "review_records",
    # "review_notices",
    # "book_review_assignments",
    "oss_file",
    "sys_announcement",
    "sys_announcement_send",
]


def escape_copy_value(value):
    """按 PostgreSQL COPY TEXT 格式转义。"""
    if value is None:
        return r"\N"
    if isinstance(value, bytes):
        # bytea 用十六进制格式
        return "\\\\x" + value.hex()
    text = str(value)
    return (
        text.replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
    )


def export_table(cursor, table_name, output_lines):
    cursor.execute(f"SELECT * FROM `{table_name}`")
    columns = [description[0] for description in cursor.description]
    rows = cursor.fetchall()

    if not rows:
        output_lines.append(f"-- {table_name}: 无数据")
        return 0

    column_list = ", ".join(f'"{column}"' for column in columns)
    output_lines.append(f"-- {table_name}: {len(rows)} 行")
    output_lines.append(f"COPY {table_name} ({column_list}) FROM STDIN;")
    for row in rows:
        output_lines.append("\t".join(escape_copy_value(value) for value in row))
    output_lines.append("\\.")
    output_lines.append("")
    return len(rows)


def main():
    target_path = Path(sys.argv[1] if len(sys.argv) > 1 else "/tmp/pgmig/03_data.sql")
    include_optional = "--with-optional" in sys.argv

    tables = list(CORE_TABLES)
    if include_optional:
        tables.extend(OPTIONAL_TABLES)

    connection = pymysql.connect(**MYSQL_CONFIG)
    output_lines = [
        "-- JeecgBoot 业务数据导出（PostgreSQL COPY 格式）",
        "-- 用法：psql -U <user> -d <db> -f 03_data.sql",
        "",
        "SET client_encoding = 'UTF8';",
        "BEGIN;",
        "",
    ]

    total_rows = 0
    exported = []
    try:
        with connection.cursor() as cursor:
            for table_name in tables:
                try:
                    row_count = export_table(cursor, table_name, output_lines)
                    total_rows += row_count
                    if row_count:
                        exported.append((table_name, row_count))
                except Exception as error:
                    output_lines.append(f"-- {table_name}: 导出失败 - {error}")
                    output_lines.append("")
    finally:
        connection.close()

    output_lines.append("COMMIT;")
    target_path.write_text("\n".join(output_lines), encoding="utf-8")

    print(f"已导出：{target_path}")
    print(f"表数量：{len(exported)}")
    print(f"总行数：{total_rows}")
    print("\n明细：")
    for table_name, row_count in exported:
        print(f"  {table_name:<32} {row_count:>8} 行")


if __name__ == "__main__":
    main()
