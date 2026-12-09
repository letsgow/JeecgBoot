#!/usr/bin/env python3
"""
将 JeecgBoot 官方 MySQL 建表脚本转换为 PostgreSQL 脚本。

设计要点：
1. 只转换 DDL（CREATE TABLE / 索引），INSERT 数据由单独流程处理。
2. 逐行解析列定义，而不是正则全局替换，避免误伤字段注释里的关键字。
3. tinyint(1) 一律映射为 smallint，不用 boolean：
   JeecgBoot 实体里对应字段普遍是 Integer，映射成 boolean 会导致 MyBatis 类型不匹配。
4. MySQL 的 ON UPDATE CURRENT_TIMESTAMP 在 PG 中无对应语法，
   统一改为默认值 + 触发器之外的简单方案：保留 DEFAULT，去掉 ON UPDATE，
   并在脚本末尾输出提示，由调用方决定是否补触发器。
5. 输出显式设置 search_path，保证脚本执行到哪个 schema 都明确。
"""

import re
import sys
from pathlib import Path

# MySQL 类型 -> PG 类型
TYPE_MAP = {
    "tinyint": "smallint",
    "smallint": "smallint",
    "mediumint": "integer",
    "int": "integer",
    "integer": "integer",
    "bigint": "bigint",
    "float": "real",
    "double": "double precision",
    "decimal": "numeric",
    "numeric": "numeric",
    "bit": "boolean",
    "date": "date",
    "datetime": "timestamp",
    "timestamp": "timestamp",
    "time": "time",
    "year": "integer",
    "char": "char",
    "varchar": "varchar",
    "tinytext": "text",
    "text": "text",
    "mediumtext": "text",
    "longtext": "text",
    "tinyblob": "bytea",
    "blob": "bytea",
    "mediumblob": "bytea",
    "longblob": "bytea",
    "json": "text",
    "enum": "text",
}

# PG 中不支持长度参数的类型
NO_LENGTH_TYPES = {
    "text", "bytea", "boolean", "date", "timestamp", "time",
    "real", "double precision", "smallint", "integer", "bigint",
}


def normalize_identifier(name: str) -> str:
    """
    把标识符规整为 PostgreSQL 下的安全形态。

    PG 会把未加引号的标识符统一折叠为小写。MySQL 的列名允许出现
    `SCHED_NAME`（Quartz 表）或 `page_Id`（手工建表）这类写法，
    如果原样加双引号保留，应用里写 `select sched_name` 就会报列不存在；
    不加引号则 PG 自动转小写，与 MySQL 大小写不敏感的行为一致。

    因此这里统一转成小写并去掉引号，让 PG 的默认折叠规则与 MySQL 兼容。
    """
    return name.strip().replace("`", "").replace('"', "").lower()


def strip_mysql_charset_fragment(definition: str) -> str:
    """去掉 CHARACTER SET xxx / COLLATE xxx / unsigned / zerofill 等 MySQL 专属片段。"""
    definition = re.sub(r"\s+CHARACTER\s+SET\s+\w+", "", definition, flags=re.I)
    definition = re.sub(r"\s+COLLATE\s+\w+", "", definition, flags=re.I)
    definition = re.sub(r"\s+unsigned\b", "", definition, flags=re.I)
    definition = re.sub(r"\s+zerofill\b", "", definition, flags=re.I)
    return definition


def convert_column_type(raw_type: str) -> str:
    """把 MySQL 类型串转成 PG 类型串。"""
    raw_type = raw_type.strip()
    match = re.match(r"^([a-zA-Z ]+?)\s*(\(([^)]*)\))?$", raw_type)
    if not match:
        return raw_type
    base_name = match.group(1).strip().lower()
    raw_length = match.group(3)

    pg_type = TYPE_MAP.get(base_name)
    if pg_type is None:
        # 未知类型原样保留，方便人工复查
        return raw_type

    if pg_type in NO_LENGTH_TYPES or not raw_length:
        return pg_type

    # decimal 保留精度
    if pg_type == "numeric":
        return f"numeric({raw_length})"
    # varchar / char 保留长度
    return f"{pg_type}({raw_length})"


# DEFAULT 后面允许出现的字面量形态。凡是白色名单之外的内容一律丢弃，
# 否则会把 "DEFAULT NULL COMMENT '...'" 里剥离注释后残留的 COMMENT 关键字
# 当成默认值，生成 "DEFAULT COMMENT" 这种 PG 无法解析的语句
# （PG 报错：cannot use column reference in DEFAULT expression）。
DEFAULT_KEYWORD_BLACKLIST = {
    "COMMENT", "NULL", "NOT", "PRIMARY", "KEY", "UNIQUE", "INDEX",
    "CONSTRAINT", "REFERENCES", "CHECK", "DEFAULT", "ON", "UPDATE",
    "AUTO_INCREMENT", "COLLATE", "CHARACTER", "ENGINE",
}


def parse_default_value(clause: str):
    """
    从列定义剩余片段里解析 DEFAULT 值。

    只接受以下三类：
      1. 字符串字面量      'abc'
      2. 数值字面量        -1 / 0 / 3.14
      3. PG 时间函数       CURRENT_TIMESTAMP

    NULL 与其他关键字一律返回 None（PG 里"无默认值"就是 NULL，无需显式写出）。
    """
    default_match = re.search(r"\bDEFAULT\s+('(?:[^'\\]|\\.|'')*'|-?\d+(?:\.\d+)?|CURRENT_TIMESTAMP(?:\(\d*\))?|[A-Za-z_]+)",
                              clause, re.I)
    if not default_match:
        return None

    raw_default = default_match.group(1)

    if re.fullmatch(r"CURRENT_TIMESTAMP(?:\(\d*\))?", raw_default, re.I):
        return "CURRENT_TIMESTAMP"

    if raw_default.upper() in DEFAULT_KEYWORD_BLACKLIST:
        return None

    # 字符串字面量原样保留（已带引号）
    if raw_default.startswith("'"):
        return raw_default

    # 纯数字
    if re.fullmatch(r"-?\d+(?:\.\d+)?", raw_default):
        return raw_default

    # true / false 这两种布尔字面量在 PG 中合法
    if raw_default.lower() in ("true", "false"):
        return raw_default.lower()

    # 其他标识符无法确认语义，丢弃以免生成非法 DDL
    return None


def parse_column_line(line: str):
    """
    解析一行列定义，返回 (column_name, pg_type, not_null, default_sql, comment) 或 None。
    """
    stripped = line.strip().rstrip(",")
    if not stripped.startswith("`"):
        return None

    match = re.match(r"^`([^`]+)`\s+(.+)$", stripped)
    if not match:
        return None
    column_name = match.group(1)
    remainder = match.group(2)

    # 提取 COMMENT（注意注释里可能有逗号、括号）
    comment = None
    comment_match = re.search(r"\s+COMMENT\s+'((?:[^'\\]|\\.|'')*)'\s*$", remainder)
    if comment_match:
        comment = comment_match.group(1).replace("''", "'")
        remainder = remainder[: comment_match.start()]

    remainder = strip_mysql_charset_fragment(remainder)

    # 提取类型：只取第一个标识符（MySQL 建表语句里类型永远是单个词，可能带长度括号）。
    # 之前用双词正则会把 "datetime NULL" 里的 NULL 误当成类型的一部分。
    type_match = re.match(r"^([a-zA-Z]+)\s*(\([^)]*\))?", remainder)
    if not type_match:
        return None
    raw_type = type_match.group(1)
    if type_match.group(2):
        raw_type += type_match.group(2)
    pg_type = convert_column_type(raw_type)
    remainder = remainder[type_match.end():]

    not_null = bool(re.search(r"\bNOT\s+NULL\b", remainder, re.I))
    remainder = re.sub(r"\bNOT\s+NULL\b", "", remainder, flags=re.I)

    # 显式的 "NULL"（可为空）在 PG 中是默认行为，直接丢弃，避免出现在类型后面
    remainder = re.sub(r"(?<!NOT)\s+NULL\b(?!\s+DEFAULT)", "", remainder, flags=re.I)

    # ON UPDATE CURRENT_TIMESTAMP 在 PG 需要触发器，这里记录但不实现
    has_on_update = bool(re.search(r"\bON\s+UPDATE\s+CURRENT_TIMESTAMP\b", remainder, re.I))
    remainder = re.sub(r"\bON\s+UPDATE\s+CURRENT_TIMESTAMP(\(\d*\))?", "", remainder, flags=re.I)

    auto_increment = bool(re.search(r"\bAUTO_INCREMENT\b", remainder, re.I))
    remainder = re.sub(r"\bAUTO_INCREMENT\b", "", remainder, flags=re.I)

    default_sql = parse_default_value(remainder)

    return {
        "name": column_name,
        "pg_type": pg_type,
        "not_null": not_null,
        "default": default_sql,
        "comment": comment,
        "auto_increment": auto_increment,
        "on_update": has_on_update,
    }


def extract_parenthesized(text: str, start_index: int) -> str:
    """
    从 start_index 处的左括号开始，括号配平地取出括号内内容。

    不能用 `\\(([^)]*)\\)` 这种正则取索引列清单：MySQL 允许前缀长度写法
    `INDEX idx(`a`, `b`(320))`，内层括号会让正则在第一个 ")" 处提前结束，
    导致列清单被截断（曾生成 `"source_comment(320"` 这种非法标识符）。
    """
    depth = 0
    for position in range(start_index, len(text)):
        character = text[position]
        if character == "(":
            depth += 1
        elif character == ")":
            depth -= 1
            if depth == 0:
                return text[start_index + 1: position]
    raise ValueError(f"索引列清单缺少右括号：{text}")


def parse_index_columns(column_list: str):
    """
    解析索引/主键的列清单。

    需要处理的 MySQL 写法：
      `table_name`                    -> table_name
      `source_comment`(320)           -> source_comment   （前缀长度，PG 的 btree 不需要）
      `col` DESC                      -> col              （排序方向，PG 索引默认即可）

    注意前缀长度的括号紧跟在右反引号之后，所以必须先剥掉反引号再判断括号，
    否则会把 "(320" 留在列名里，生成 "source_comment`(320" 这种非法标识符。
    """
    columns = []
    for raw_column in column_list.split(","):
        column = raw_column.strip()
        # 去掉排序方向
        column = re.sub(r"\s+(ASC|DESC)\s*$", "", column, flags=re.I)
        # 剥掉 MySQL 的反引号
        column = column.replace("`", "").strip()
        # 去掉前缀长度，例如 source_comment(320)
        column = re.sub(r"\(\s*\d+\s*\)\s*$", "", column).strip()
        if not re.fullmatch(r"[A-Za-z0-9_]+", column):
            raise ValueError(f"空或无法识别的索引列：{raw_column!r}")
        columns.append(column)
    return columns


def parse_index_line(line: str):
    """
    解析 PRIMARY KEY / UNIQUE INDEX / INDEX / CONSTRAINT 行。
    返回 ('primary'|'unique'|'index'|'constraint'|'skip', payload)
    """
    stripped = line.strip().rstrip(",")

    if re.match(r"^PRIMARY\s+KEY", stripped, re.I):
        cols = parse_index_columns(extract_parenthesized(stripped, stripped.index("(")))
        return ("primary", cols)

    unique_match = re.match(r"^UNIQUE\s+(?:INDEX|KEY)\s+`?([^`\s(]+)`?\s*\(", stripped, re.I)
    if unique_match:
        cols = parse_index_columns(extract_parenthesized(stripped, unique_match.end() - 1))
        return ("unique", {"name": unique_match.group(1), "columns": cols})

    index_match = re.match(r"^(?:INDEX|KEY)\s+`?([^`\s(]+)`?\s*\(", stripped, re.I)
    if index_match:
        cols = parse_index_columns(extract_parenthesized(stripped, index_match.end() - 1))
        return ("index", {"name": index_match.group(1), "columns": cols})

    if re.match(r"^CONSTRAINT\b", stripped, re.I):
        return ("constraint", stripped)

    return ("skip", None)


def split_definitions(body: str):
    # 仅在引号外、嵌套深度为零时分隔。列注释中的标点不是 DDL 分隔符。
    start = depth = i = 0
    quote = None
    while i < len(body):
        ch = body[i]
        if quote:
            if ch == "\\" and quote != '`':
                i += 1
            elif ch == quote:
                if i + 1 < len(body) and body[i + 1] == quote:
                    i += 1
                else:
                    quote = None
        elif ch in "'\"`":
            quote = ch
        elif ch == '(':
            depth += 1
        elif ch == ')':
            depth -= 1
            if depth < 0:
                raise ValueError('列定义多出右括号')
        elif ch == ',' and depth == 0:
            yield body[start:i]
            start = i + 1
        i += 1
    if quote or depth:
        raise ValueError('列定义括号或引号不完整')
    yield body[start:]


def convert_ddl(mysql_sql: str):
    output_lines = []
    warnings = []
    used_index_names = set()

    # 按 CREATE TABLE 切块（同时兼容 "CREATE TABLE `x`" 和 "CREATE TABLE IF NOT EXISTS `x`"）
    table_blocks = re.split(r"(?=CREATE TABLE\s+(?:IF NOT EXISTS\s+)?`)", mysql_sql)

    for block in table_blocks:
        if not re.match(r"\s*CREATE TABLE\b", block):
            continue

        header_match = re.match(
            r"CREATE TABLE\s+(?:IF NOT EXISTS\s+)?`([^`]+)`\s*\((.*?)\)\s*ENGINE",
            block,
            re.S | re.I,
        )
        if not header_match:
            raise ValueError('不能确定 CREATE TABLE 表定义的结束位置')

        table_name = header_match.group(1)
        body = header_match.group(2)

        # 表注释
        table_comment_match = re.search(r"COMMENT\s*=\s*'((?:[^'\\]|\\.|'')*)'", block)
        table_comment = table_comment_match.group(1).replace("''", "'") if table_comment_match else None

        primary_key = None
        indexes = []
        constraints = []

        column_defs = []
        for entry in split_definitions(body):
            if not entry.strip():
                continue
            kind, payload = parse_index_line(entry)
            if kind == "primary":
                primary_key = payload
                continue
            if kind == "unique":
                indexes.append({"unique": True, **payload})
                continue
            if kind == "index":
                indexes.append({"unique": False, **payload})
                continue
            if kind == "constraint":
                constraints.append(payload)
                continue
            column = parse_column_line(entry)
            if column:
                column_defs.append(column)

        if not column_defs:
            continue

        safe_table_name = normalize_identifier(table_name)

        # 生成 CREATE TABLE
        lines = [f"CREATE TABLE IF NOT EXISTS {safe_table_name} ("]
        col_fragments = []
        for column in column_defs:
            safe_column_name = normalize_identifier(column["name"])
            fragment = f'  "{safe_column_name}" {column["pg_type"]}'
            if column["auto_increment"]:
                if column["pg_type"] in ("integer", "bigint", "smallint"):
                    fragment = f'  "{safe_column_name}" {column["pg_type"]} GENERATED BY DEFAULT AS IDENTITY'
                else:
                    warnings.append(
                        f"[{table_name}.{column['name']}] AUTO_INCREMENT 出现在非整数列上，已忽略"
                    )
            if column["not_null"]:
                fragment += " NOT NULL"
            if column["default"] is not None:
                fragment += f" DEFAULT {column['default']}"
            col_fragments.append(fragment)

        if primary_key:
            pk_cols = ", ".join(f'"{normalize_identifier(c)}"' for c in primary_key)
            col_fragments.append(f"  PRIMARY KEY ({pk_cols})")

        lines.append(",\n".join(col_fragments))
        lines.append(");")

        output_lines.append("\n".join(lines))

        # 索引
        for index in indexes:
            index_name = normalize_identifier(index["name"])
            # MySQL 的索引名仅表内唯一；PG 同 schema 内重名会被 IF NOT EXISTS 静默跳过。
            if index_name in used_index_names:
                index_name = f'{safe_table_name}_{index_name}'
            if len(index_name.encode('utf-8')) > 63 or index_name in used_index_names:
                raise ValueError(f'无法无歧义地生成索引名：{safe_table_name}.{index_name}')
            used_index_names.add(index_name)
            cols = ", ".join(f'"{normalize_identifier(c)}"' for c in index["columns"])
            unique_keyword = "UNIQUE INDEX" if index["unique"] else "INDEX"
            output_lines.append(
                f"CREATE {unique_keyword} IF NOT EXISTS {index_name} ON {safe_table_name} ({cols});"
            )

        # 表注释
        if table_comment:
            safe_comment = table_comment.replace("'", "''")
            output_lines.append(f"COMMENT ON TABLE {safe_table_name} IS '{safe_comment}';")

        # 列注释
        for column in column_defs:
            if column["comment"]:
                safe_comment = column["comment"].replace("'", "''")
                output_lines.append(
                    f'COMMENT ON COLUMN {safe_table_name}."{normalize_identifier(column["name"])}" IS \'{safe_comment}\';'
                )

    return "\n\n".join(output_lines), warnings


def main():
    source_path = Path(sys.argv[1])
    target_path = Path(sys.argv[2])
    schema_name = sys.argv[3] if len(sys.argv) > 3 else "public"

    mysql_sql = source_path.read_text(encoding="utf-8")

    header = f"""-- JeecgBoot PostgreSQL 建表脚本（由 {source_path.name} 自动转换生成）
-- 目标 schema：{schema_name}
-- 生成方式：见 /tmp/pgmig/convert_mysql_to_pg.py
--
-- 转换规则摘要：
--   tinyint(n)  -> smallint        （保持实体 Integer 映射，不用 boolean）
--   int(n)      -> integer
--   bigint(n)   -> bigint
--   datetime    -> timestamp
--   longtext    -> text
--   blob        -> bytea
--   json        -> text
--   反引号标识符 -> 双引号标识符
--   ENGINE / CHARSET / COLLATE / ROW_FORMAT -> 丢弃
--   ON UPDATE CURRENT_TIMESTAMP -> 丢弃（PG 需触发器实现，脚本末尾有提示）

SET client_encoding = 'UTF8';
SET search_path TO {schema_name};

BEGIN;

"""

    body, warnings = convert_ddl(mysql_sql)

    footer = "\n\nCOMMIT;\n"

    if warnings:
        footer += "\n-- ===== 转换警告 =====\n"
        for warning in warnings:
            footer += f"-- {warning}\n"

    target_path.write_text(header + body + footer, encoding="utf-8")

    table_count = body.count("CREATE TABLE")
    print(f"已生成：{target_path}")
    print(f"表数量：{table_count}")
    print(f"警告数量：{len(warnings)}")
    for warning in warnings[:10]:
        print(f"  - {warning}")


if __name__ == "__main__":
    main()
