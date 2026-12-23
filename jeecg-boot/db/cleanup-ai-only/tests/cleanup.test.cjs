// 仅在 PGlite 内存实例运行，不接收连接参数。使用 node --test，测试依赖见 SLIMMED_ARCHITECTURE.md。
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { resolve } = require('node:path');
const { PGlite } = require('@electric-sql/pglite');

const sql = (name) => readFileSync(resolve(__dirname, '..', `${name}.sql`), 'utf8');
const steps = ['00_precheck', '01_cleanup_permissions', '02_cleanup_dict', '03_cleanup_business_data',
  '04_drop_retired_tables', '05_verify'].map(sql);
const grants = ['sys_role_permission', 'sys_depart_permission', 'sys_depart_role_permission',
  'sys_tenant_pack_perms', 'sys_permission_data_rule'];

test('只精简指定业务：预检、异常回滚、复跑及会话与授权保护', async (t) => {
  const db = new PGlite();
  t.after(() => db.close());
  const exec = (text) => db.exec(text);
  const rows = async (text) => (await db.query(text)).rows;
  const ids = async (table) => (await rows(`SELECT id FROM public.${table} ORDER BY id`)).map(r => r.id);
  for (const name of ['01_schema', '02_extra_tables', '03_textbook_runtime_tables']) {
    await exec(sql(`../pg-migration/${name}`));
  }
  await exec(`
    INSERT INTO sys_permission(id, parent_id, url, component, menu_type, perms, redirect) VALUES
      ('a', '', '/isystem', 'layouts/RouteView', 0, NULL, '/monitor'),
      ('b', 'a', '/system/user', 'system/user/index', 1, NULL, NULL),
      ('c', 'b', '', '', 2, 'system:user:edit', NULL),
      ('d', 'a', '/custom', 'layouts/default/index', 0, NULL, '/session-history'),
      ('e', 'd', '/session-history', 'layouts/default/index', 0, NULL, NULL),
      ('f', 'e', '/custom/history', 'super/airag/mianyang/MianyangConsult', 1, NULL, NULL),
      ('g', 'f', NULL, NULL, 2, 'airag:chat:history:view', NULL),
      ('h', '', '/ai', 'dashboard/ai/index', 1, NULL, NULL),
      ('i', 'a', '/system/menu', 'system/menu/index', 1, NULL, NULL),
      ('j', 'a', '/system/role', 'system/role/index', 1, NULL, NULL),
      ('k', '', '/textbook', 'layouts/default/index', 0, NULL, '/monitor/datasource'),
      ('l', 'k', '/super/airag/aitextbook/AiTextbookList', NULL, 1, NULL, NULL),
      ('m', '', '/custom-flow', 'airag/aiflow/pages/ProcessList', 1, NULL, NULL),
      ('n', 'x', NULL, NULL, 2, 'system:datasource:list', NULL),
      ('o', 'v', NULL, NULL, 2, 'system:roleindex:edit', NULL),
      ('p', 'x', '/monitor/datasource', 'monitor/datasource/index', 1, 'system:datasource:list', NULL),
      ('s', 'b', NULL, NULL, 2, 'system:user:deleteUserInDepart', NULL),
      ('t', 'z', NULL, NULL, 2, 'system:tenant:queryList', NULL),
      ('u', 'b', NULL, NULL, 2, 'system:tenant:edit', NULL),
      ('v', 'a', '/system/homeConfig', 'system/homeConfig/index', 1, NULL, NULL),
      ('w', 'x', NULL, NULL, 2, 'system:datasource:edit', NULL),
      ('x', 'a', '/monitor', 'monitor/log/index', 1, NULL, NULL),
      ('y', 'x', NULL, NULL, 2, 'system:log:delete', NULL),
      ('z', 'a', '/system/role/TenantRoleList', 'system/role/TenantRoleList', 1, NULL, NULL);
    INSERT INTO sys_role_index(id, url, component) VALUES ('old','/dashboard/analysis','dashboard/Analysis'),
      ('keep','/system/user','system/user/index'), ('portal','/ai/chat/portal','super/airag/aiapp/chat/portal/AppPortal'),
      ('stale','/airag/removed','demo/removed');
    INSERT INTO sys_dict(id, dict_name, dict_code, tenant_id) VALUES
      ('a','AI','ai_app_type',0), ('b','任务','quartz_status',0), ('c','自定义','notice_type',1);
    INSERT INTO sys_dict_item(id, dict_id, item_text, item_value) VALUES
      ('a','a','教材','chatTextbook'), ('b','b','任务','1'), ('c','c','自定义','2');
    INSERT INTO sys_user(id) VALUES ('u');
    INSERT INTO sys_user_role(id,user_id,role_id) VALUES ('ur','u','r');
    INSERT INTO airag_app(id) VALUES ('app');
    INSERT INTO airag_knowledge(id) VALUES ('know');
    INSERT INTO chat2bi_conversation(id,assistant_id) VALUES ('bi-session','assistant');
    INSERT INTO chat2bi_message(id,conversation_id,role,content) VALUES ('bi-msg','bi-session','ai','历史回复');
    INSERT INTO airag_chat_history(id,request_id,app_id,conversation_id,response_mode,question)
      VALUES ('history','req','app','conversation','streaming','问题');
    INSERT INTO airag_textbook_session(id,user_id,app_id,knowledge_id) VALUES ('session','u','app','know');
    INSERT INTO airag_textbook_message(id,session_id,turn_id,turn_index,seq,role)
      VALUES ('message','session','turn',1,1,'user');
    CREATE VIEW hold_demo AS SELECT * FROM public.demo;
  `);
  for (const table of grants) {
    await exec(`INSERT INTO ${table}(id,permission_id) VALUES ('keep','g'), ('move','n'), ('retire','y')`);
  }
  const protectedRows = ['sys_user', 'sys_user_role', 'airag_app', 'airag_knowledge',
    'airag_chat_history', 'airag_textbook_session', 'airag_textbook_message', 'chat2bi_conversation', 'chat2bi_message'];
  const snapshot = () => Promise.all(protectedRows.map(table => rows(`SELECT * FROM ${table}`)));
  const before = await snapshot();
  const first = await ids('sys_permission');
  await exec(steps[0]);
  await exec(`UPDATE sys_permission SET url='/custom-page' WHERE id='p'`);
  await assert.rejects(exec(steps[1]), /自定义页面直接携带共享权限/);
  await exec('ROLLBACK');
  await exec(steps[0]);
  assert.deepEqual(await ids('sys_permission'), first);
  for (const step of steps.slice(1, 4)) await exec(step);
  await assert.rejects(exec(steps[4]), { code: '2BP01' });
  await exec('ROLLBACK');
  assert.deepEqual(await ids('sys_permission'), first);
  assert.deepEqual(await ids('sys_dict'), ['a', 'b', 'c']);
  await exec('DROP VIEW hold_demo');
  for (let pass = 0; pass < 2; pass++) {
    for (const step of steps) await exec(step);
    await exec('COMMIT');
    assert.deepEqual(await ids('sys_permission'), [...'abcdefghijklmnop']);
    assert.deepEqual(await rows(`SELECT parent_id,menu_type,url FROM sys_permission WHERE id='p'`),
      [{parent_id:'m', menu_type:2, url:null}]);
    assert.deepEqual(await rows(`SELECT id,parent_id FROM sys_permission WHERE id IN ('n','o') ORDER BY id`),
      [{id:'n', parent_id:'m'}, {id:'o', parent_id:'j'}]);
    for (const table of grants) assert.deepEqual(await rows(`SELECT id,permission_id FROM ${table} ORDER BY id`),
      [{id:'keep', permission_id:'g'}, {id:'move', permission_id:'n'}]);
    assert.deepEqual(await ids('sys_dict'), ['a','c']);
    assert.deepEqual(await ids('sys_dict_item'), ['a','c']);
    assert.deepEqual(await rows('SELECT url FROM sys_role_index ORDER BY id'),
      [{url:'/system/user'}, {url:'/ai'}, {url:'/ai/chat/portal'}, {url:'/ai'}]);
    assert.deepEqual(await rows('SELECT redirect FROM sys_permission WHERE redirect IS NOT NULL'), [{redirect:'/session-history'}]);
    assert.deepEqual(await snapshot(), before);
    assert.deepEqual(await rows(`SELECT tablename FROM pg_tables WHERE schemaname='public'
      AND tablename IN ('demo','open_api','jimu_report','onl_cgform_head','sys_quartz_job','qrtz_triggers')`), []);
  }
});
