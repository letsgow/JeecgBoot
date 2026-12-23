-- 教材内容、知识图谱与审核流 PostgreSQL 建表脚本
--
-- 落库位置：业务库（当前为 jeecg_clean），与向量库 jeecg_pgvector 分离。
--   - 向量库只保留 embeddings 系列表（embeddings / embeddings_*_textbook_*）。
--   - 内容、图谱、审核是业务数据，由 TextbookPgClient 走 Spring 主数据源访问。
-- 执行：psql -h <业务库host> -U <业务库账号> -d jeecg_clean -v ON_ERROR_STOP=1 -f jeecg-boot/db/textbook-content-pg-schema.sql
-- 全部语句为幂等（IF NOT EXISTS / CREATE OR REPLACE），可重复执行。
--
-- 若此前这些表建在 jeecg_pgvector，搬家步骤见第 7 节末尾的迁移说明，不要在两库重复写入。
--
-- 依赖：review_records / review_notices 的 id 默认值使用 gen_random_uuid()。
--   PostgreSQL 13+ 内置该函数，无需扩展；13 以下需要 pgcrypto 扩展。
--   若版本较低且没有安装扩展权限，请先由超级用户执行：
--     CREATE EXTENSION IF NOT EXISTS pgcrypto;
--   04_move_textbook_content.sh 的 schema 步骤会先探测该函数是否可用，不满足会直接报错停下。

begin;

-- 1. 审核记录（只追加）
create table if not exists public.review_records (
  id              uuid        primary key default gen_random_uuid(),
  content_type    text        not null check (content_type in ('card', 'podcast', 'ideology', 'kp')),
  review_level    text        not null check (review_level in ('lesson', 'global')),
  book_id         text        not null check (book_id <> ''),
  unit_id         text        not null default '',
  lesson_id       text        not null default '',
  content_id      text        not null check (content_id <> ''),
  content_title   text        not null check (content_title <> ''),
  content_version text        not null default '',
  status          text        not null check (status in ('approved', 'revision_required')),
  comment         text        not null default '',
  suggestion      text        not null default '',
  reviewer_id     text        not null check (reviewer_id <> ''),
  reviewer_name   text        not null default '',
  reviewer_tag    text        not null default '',
  created_at      timestamptz not null default now(),
  constraint review_revision_needs_suggestion
    check (status <> 'revision_required' or suggestion <> ''),
  constraint review_level_targets
    check (
      (review_level = 'lesson' and unit_id <> '' and lesson_id <> '')
      or
      (review_level = 'global' and unit_id = '' and lesson_id = '')
    )
);

alter table public.review_records
  add column if not exists reviewer_tag text not null default '';
alter table public.review_records
  drop constraint if exists review_records_content_type_check;
alter table public.review_records
  add constraint review_records_content_type_check
  check (content_type in ('card', 'podcast', 'ideology', 'kp'));

create index if not exists idx_review_target
  on public.review_records (book_id, content_type, review_level, content_id);
create index if not exists idx_review_created
  on public.review_records (created_at desc);
create index if not exists idx_review_book_created
  on public.review_records (book_id, created_at desc);
create index if not exists idx_review_reviewer_created
  on public.review_records (reviewer_id, created_at desc);
create index if not exists idx_review_type_status
  on public.review_records (content_type, status, created_at desc);

create or replace view public.review_latest as
select distinct on (book_id, content_type, review_level, content_id)
       book_id, content_type, review_level, content_id,
       content_title, content_version, status, comment, suggestion,
       reviewer_id, reviewer_name, created_at, id,
       unit_id, lesson_id, reviewer_tag
from public.review_records
order by book_id, content_type, review_level, content_id, created_at desc;

-- 2. 复审通知（只追加）
create table if not exists public.review_notices (
  id                 uuid        primary key default gen_random_uuid(),
  book_id            text        not null check (book_id <> ''),
  content_type       text        not null check (content_type in ('card', 'podcast', 'ideology', 'kp')),
  content_id         text        not null check (content_id <> ''),
  unit_id            text,
  lesson_id          text,
  kind               text        not null default 'revised' check (kind in ('revised')),
  message            text        not null check (message <> '' and char_length(message) <= 500),
  actor_id           text        not null check (actor_id <> ''),
  actor_name         text,
  resolved_record_id uuid        references public.review_records(id) on delete set null,
  created_at         timestamptz not null default now()
);

alter table public.review_notices
  drop constraint if exists review_notices_content_type_check;
alter table public.review_notices
  add constraint review_notices_content_type_check
  check (content_type in ('card', 'podcast', 'ideology', 'kp'));

create index if not exists review_notices_target_idx
  on public.review_notices (book_id, content_type, content_id, created_at desc);
create index if not exists review_notices_book_created_idx
  on public.review_notices (book_id, created_at desc);

-- 3. 审核分工
create table if not exists public.book_review_assignments (
  id          bigserial   primary key,
  book_id     text        not null check (book_id <> ''),
  tag         text        not null check (tag <> ''),
  scope_type  text        not null default 'book' check (scope_type in ('book', 'unit', 'lesson')),
  scope_id    text        not null default '',
  role        text        not null default 'reviewer' check (role in ('reviewer', 'graph_editor')),
  created_at  timestamptz not null default now(),
  unique (book_id, tag, scope_type, scope_id, role)
);

create index if not exists book_review_assignments_tag_idx
  on public.book_review_assignments (tag, book_id);
create index if not exists book_review_assignments_book_idx
  on public.book_review_assignments (book_id, role);

-- 4. 知识图谱行级存储
create table if not exists public.graph_entities (
  book_id     text             not null check (book_id <> ''),
  id          text             not null,
  payload     jsonb            not null,
  unit_id     text,
  lesson_id   text,
  seq         double precision not null default 0,
  rev         bigint           not null default 1,
  updated_by  text,
  updated_at  timestamptz      not null default now(),
  deleted_at  timestamptz,
  primary key (book_id, id)
);
create index if not exists graph_entities_book_idx
  on public.graph_entities (book_id, seq) where deleted_at is null;
create index if not exists graph_entities_unit_idx
  on public.graph_entities (book_id, unit_id) where deleted_at is null;

create table if not exists public.graph_relations (
  book_id     text             not null check (book_id <> ''),
  id          text             not null,
  payload     jsonb            not null,
  source_id   text             not null,
  target_id   text             not null,
  seq         double precision not null default 0,
  rev         bigint           not null default 1,
  updated_by  text,
  updated_at  timestamptz      not null default now(),
  deleted_at  timestamptz,
  primary key (book_id, id)
);
create index if not exists graph_relations_book_idx
  on public.graph_relations (book_id, seq) where deleted_at is null;
create index if not exists graph_relations_source_idx
  on public.graph_relations (book_id, source_id) where deleted_at is null;
create index if not exists graph_relations_target_idx
  on public.graph_relations (book_id, target_id) where deleted_at is null;

create table if not exists public.graph_meta (
  book_id     text        primary key check (book_id <> ''),
  metadata    jsonb       not null default '{}'::jsonb,
  doc_version bigint      not null default 0,
  updated_by  text,
  updated_at  timestamptz not null default now()
);

create table if not exists public.graph_ops (
  id          bigserial   primary key,
  book_id     text        not null,
  doc_version bigint,
  op          jsonb       not null,
  actor_id    text,
  actor_name  text,
  created_at  timestamptz not null default now()
);
create index if not exists graph_ops_book_idx
  on public.graph_ops (book_id, created_at desc);

create table if not exists public.graph_snapshots (
  id          bigserial   primary key,
  book_id     text        not null check (book_id <> ''),
  label       text        not null check (label <> ''),
  graph       jsonb       not null,
  note        text,
  created_by  text,
  created_at  timestamptz not null default now(),
  unique (book_id, label)
);
create index if not exists graph_snapshots_book_idx
  on public.graph_snapshots (book_id, created_at desc);

-- 5. 课程内容文档（KP / 思政 / 知识卡片 / 单元图谱 / 播客台词）
create table if not exists public.content_documents (
  book_id     text        not null check (book_id <> ''),
  type        text        not null check (type in ('kp', 'ideology', 'card', 'unitGraph', 'podcast')),
  doc_id      text        not null check (doc_id <> ''),
  payload     jsonb       not null,
  status      text        not null default 'approved',
  rev         bigint      not null default 1,
  updated_by  text,
  updated_at  timestamptz not null default now(),
  deleted_at  timestamptz,
  primary key (book_id, type, doc_id)
);

alter table public.content_documents drop constraint if exists content_documents_type_check;
alter table public.content_documents add constraint content_documents_type_check
  check (type in ('kp', 'ideology', 'card', 'unitGraph', 'podcast'));

create index if not exists content_documents_book_idx
  on public.content_documents (book_id, type) where deleted_at is null;

create table if not exists public.content_document_versions (
  id          bigserial   primary key,
  book_id     text        not null,
  type        text        not null,
  doc_id      text        not null,
  rev         bigint      not null,
  payload     jsonb       not null,
  actor_id    text,
  actor_name  text,
  created_at  timestamptz not null default now(),
  unique (book_id, type, doc_id, rev)
);
create index if not exists content_document_versions_doc_idx
  on public.content_document_versions (book_id, type, doc_id, rev desc);

-- 6. 教材目录与播客/卡片等书籍级元数据（替代前端硬编码 books.json / catalog.json / podcasts.json）
create table if not exists public.textbook_books (
  book_id      text        primary key check (book_id <> ''),
  title        text        not null default '',
  subtitle     text        not null default '',
  description  text        not null default '',
  cover        text        not null default '',
  author       text        not null default '',
  category     text        not null default '',
  meta_json    jsonb       not null default '{}'::jsonb,
  catalog_json jsonb       not null default '[]'::jsonb,
  podcasts_json jsonb      not null default '[]'::jsonb,
  enabled      boolean     not null default true,
  updated_by   text,
  updated_at   timestamptz not null default now()
);

commit;

-- ============================================================================
-- 7. 从向量库搬到业务库的迁移说明（不要在 pgvector 上执行本段）
-- ============================================================================
-- 停写后按以下顺序操作，全部核对行数后再删除向量库中的旧表：
--
--   1) 向量库导出这 11 张表的数据：
--      pg_dump -h <pgvector host> -U jeecg_pg -d jeecg_pgvector \
--        -t review_records -t review_notices -t book_review_assignments \
--        -t graph_entities -t graph_relations -t graph_meta -t graph_ops -t graph_snapshots \
--        -t content_documents -t content_document_versions -t textbook_books \
--        --no-owner --data-only -f textbook_content_data.sql
--   2) 在业务库执行本脚本（建表 + review_latest 视图）。
--   3) 导入数据。顺序不能颠倒：review_records 必须先于 review_notices，
--      因为 review_notices.resolved_record_id 外键引用 review_records(id)。
--   4) 核对行数一致后，再在向量库删除 review_latest 视图和上述 11 张表。
-- 数据量与排序不受影响：graph_ops / review_* 的 bigserial 主键在新库中会重新分配，
-- 应用侧只把它当自增序号，不参与跨库引用。
