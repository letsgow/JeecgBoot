// Run: node --test tests/knowledge-doc-chunks.test.mjs
// Compile the real SFC and exercise its rendered event bindings without a live API or browser.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';

const require = createRequire(import.meta.url);
const Vue = require('vue');
const { renderToString } = require('vue/server-renderer');
const { parse, compileScript, compileTemplate } = require('@vue/compiler-sfc');
const ts = require('typescript');
const filename = new URL('../src/views/super/airag/aiknowledge/components/AiragKnowledgeDocChunkModal.vue', import.meta.url);
const { descriptor, errors } = parse(readFileSync(filename, 'utf8'), { filename: filename.pathname });
assert.deepEqual(errors, []);
const compiled = compileScript(descriptor, { id: 'doc-chunks-test', inlineTemplate: true });
const code = ts.transpileModule(compiled.content, {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
}).outputText;

function viewer(api) {
  let open;
  const module = { exports: {} };
  runInNewContext(code, {
    module,
    exports: module.exports,
    // Match the browser's single Error realm when the mock API rejects.
    Error,
    require(name) {
      if (name === 'vue') return { ...Vue, resolveComponent: (name) => name, onBeforeUnmount: () => {} };
      if (name === '/@/components/Modal') {
        return {
          BasicModal: 'BasicModal',
          useModalInner: (callback) => {
            open = callback;
            return [() => {}];
          },
        };
      }
      if (name === '../AiKnowledgeBase.api') return { knowledgeDocChunks: api };
      throw new Error(`Unexpected component dependency: ${name}`);
    },
  });
  const render = module.exports.default.setup({}, { expose() {}, emit() {} });
  return {
    open: (id = 'doc-1', status = 'complete') => open({ knowledgeId: 'know-1', record: { id, title: '青岛测试', status } }),
    root: () => render({}, []),
    find: (name) => nodes(render({}, []), name)[0],
  };
}

function nodes(node, type) {
  if (!node || typeof node !== 'object') return [];
  if (Array.isArray(node)) return node.flatMap((child) => nodes(child, type));
  const children = typeof node.children?.default === 'function' ? node.children.default() : node.children;
  return [...(node.type === type || node.type?.name === type ? [node] : []), ...nodes(children, type)];
}

function documentList(allowed = true) {
  const file = new URL('../src/views/super/airag/aiknowledge/components/AiragKnowledgeDocListModal.vue', import.meta.url);
  const parsed = parse(readFileSync(file, 'utf8'), { filename: file.pathname });
  assert.deepEqual(parsed.errors, []);
  const script = ts.transpileModule(parsed.descriptor.script.content, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
  }).outputText;
  const template = compileTemplate({
    source: parsed.descriptor.template.content,
    filename: file.pathname,
    id: 'doc-list-test',
    compilerOptions: { mode: 'function' },
  });
  assert.deepEqual(template.errors, []);
  const calls = [];
  const runtime = {
    ...Vue,
    onBeforeMount() {},
    resolveComponent: (name) => ({ name }),
    resolveDirective: (name) => ({ name }),
    // Preserve directive placement for assertions without requiring a browser DOM.
    withDirectives: (vnode, directives) => Object.assign(vnode, { dirs: directives }),
  };
  let modalIndex = 0;
  const module = { exports: {} };
  runInNewContext(script, {
    module,
    exports: module.exports,
    clearInterval,
    require(name) {
      if (name === 'vue') return runtime;
      if (name === '@/components/Modal') {
        return {
          useModal() {
            const index = modalIndex++;
            return [() => {}, { openModal: (visible, data) => calls.push({ index, visible, data }) }];
          },
          useModalInner: () => [() => {}, {}],
        };
      }
      if (name === '@/hooks/web/usePermission' || name === '/@/hooks/web/usePermission') {
        return { usePermission: () => ({ hasPermission: () => allowed }) };
      }
      if (name === '@/hooks/web/useMessage') return { useMessage: () => ({ createMessage: {}, createConfirmSync() {} }) };
      if (name === '@/store/modules/user') return { useUserStore: () => ({}) };
      if (name === '@/utils/common/compUtils') return { getHeaders: () => ({}) };
      if (name === '/@/hooks/setting') return { useGlobSetting: () => ({ domainUrl: '' }) };
      if (name === '@ant-design/icons-vue') return { LoadingOutlined: { name: 'LoadingOutlined' } };
      if (name.endsWith('.vue') || name.includes('/components/') || name.endsWith('header.jpg')) return { default: name };
      if (name === 'ant-design-vue' || name.startsWith('../') || name === '@/hooks/system/useListPage') return {};
      throw new Error(`Unexpected document list dependency: ${name}`);
    },
  });
  const state = module.exports.default.setup({}, { emit() {} });
  const record = { id: 'doc-1', title: '青岛测试', type: 'text', status: 'complete', content: '原始文档' };
  state.knowledgeId.value = 'know-1';
  state.knowledgeDocDataList.value = [record];
  const render = new Function('Vue', template.code)(runtime);
  const root = () => render(Vue.proxyRefs(state), []);
  const menuItems = () => nodes(root(), 'a-dropdown').flatMap((dropdown) => nodes(dropdown.children.overlay(), 'a-menu-item'));
  return { calls, menuItems };
}

// Exercise the installed Ant Design Vue MenuItem's own click/Enter emit, not a guessed MenuInfo payload.
async function actualMenuItem(onClick) {
  const MenuItem = require('ant-design-vue/lib/menu/src/MenuItem').default;
  const { useProvideMenu } = require('ant-design-vue/lib/menu/src/hooks/useMenuContext');
  let vnode;
  const CaptureMenuItem = {
    ...MenuItem,
    setup(props, context) {
      const render = MenuItem.setup(props, context);
      return () => {
        vnode = render();
        return null;
      };
    },
  };
  const app = Vue.createSSRApp({
    setup() {
      useProvideMenu({
        prefixCls: Vue.ref('ant-dropdown-menu'),
        activeKeys: Vue.ref([]),
        disabled: Vue.ref(false),
        rtl: Vue.ref(false),
        inlineCollapsed: Vue.ref(false),
        siderCollapsed: Vue.ref(false),
        selectedKeys: Vue.ref([]),
        mode: Vue.ref('vertical'),
        inlineIndent: Vue.ref(24),
        changeActiveKeys() {},
        onItemClick() {},
        registerMenuInfo() {},
        unRegisterMenuInfo() {},
      });
      return () => Vue.h(CaptureMenuItem, { key: 'chunks', onClick }, () => '查看分片');
    },
  });
  await renderToString(app);
  return vnode.children.default()[0].props;
}

test('actual menu mouse click stops card bubbling and opens only the registered chunk modal', async () => {
  const list = documentList();
  const entry = list.menuItems().find((item) => item.key === 'chunks');
  const handlers = await actualMenuItem(entry.props.onClick);
  let stopped = false;
  handlers.onClick({
    type: 'click',
    stopPropagation() {
      stopped = true;
    },
  });
  assert.ok(stopped);
  assert.equal(list.calls.length, 1);
  assert.equal(list.calls[0].index, 2); // The chunk modal, not either edit/detail modal.
  assert.equal(list.calls[0].visible, true);
  assert.equal(list.calls[0].data.knowledgeId, 'know-1');
  assert.equal(list.calls[0].data.record.id, 'doc-1');
});

test('actual menu Enter event opens the chunk modal without assuming a domEvent wrapper', async () => {
  const list = documentList();
  const entry = list.menuItems().find((item) => item.key === 'chunks');
  const handlers = await actualMenuItem(entry.props.onClick);
  let stopped = false;
  handlers.onKeydown({
    type: 'keydown',
    which: 13,
    stopPropagation() {
      stopped = true;
    },
  });
  assert.ok(stopped);
  assert.equal(list.calls.length, 1);
  assert.equal(list.calls[0].index, 2);
});

test('chunk menu permission hides the item without attaching a runtime directive to MenuItem', () => {
  const allowed = documentList(true)
    .menuItems()
    .find((item) => item.key === 'chunks');
  assert.ok(allowed);
  assert.ok(!allowed.dirs?.length);
  const denied = documentList(false).menuItems();
  assert.ok(!denied.some((item) => item.key === 'chunks'));
  assert.ok(denied.some((item) => item.key === 'edit'));
});

const chunk = {
  id: 'table:uuid',
  chunk: 0,
  content: '青岛\n原始分片 <script>alert(1)</script>',
  characterCount: 36,
  storeTable: 'public.embeddings_1024',
};
const page = (overrides = {}) => ({
  docId: 'doc-1',
  docName: '青岛测试',
  docStatus: 'complete',
  chunkCount: 25,
  records: [chunk],
  total: 25,
  current: 1,
  size: 10,
  ...overrides,
});
const flush = () => new Promise((resolve) => setImmediate(resolve));

test('opens the selected document and renders stored counts and rows', async () => {
  const calls = [];
  const view = viewer(async (params) => {
    calls.push(params);
    return page();
  });
  await view.open();
  assert.equal(calls[0].knowledgeId, 'know-1');
  assert.equal(calls[0].docId, 'doc-1');
  assert.equal(calls[0].pageNo, 1);
  const table = view.find('a-table');
  assert.equal(table.props['data-source'][0].content, chunk.content);
  assert.equal(table.props.pagination.total, 25);
  assert.ok(nodes(view.root(), 'span').some((node) => node.children === '已入库 25 个分片'));
});

test('search and pagination are bound to API parameters and search resets the page', async () => {
  const calls = [];
  const view = viewer(async (params) => {
    calls.push(params);
    return page();
  });
  await view.open();
  view.find('a-table').props.onChange({ current: 3, pageSize: 10 });
  await flush();
  assert.equal(calls.at(-1).pageNo, 3);
  const search = view.find('a-input-search');
  search.props['onUpdate:value']('  50%_青岛  ');
  search.props.onSearch();
  await flush();
  assert.equal(calls.at(-1).pageNo, 1);
  assert.equal(calls.at(-1).keyword, '50%_青岛');
  view.find('a-table').props.onChange({ current: 2, pageSize: 20 });
  await flush();
  assert.equal(calls.at(-1).pageNo, 1);
  assert.equal(calls.at(-1).pageSize, 20);
});

test('full text preserves newlines and escapes HTML instead of rendering it', async () => {
  const view = viewer(async () => page());
  await view.open();
  const action = view.find('a-table').children.bodyCell({ column: { key: 'action' }, record: chunk });
  nodes(action, 'a-button')[0].props.onClick();
  const pre = nodes(view.root(), 'pre')[0];
  assert.equal(pre.children, chunk.content);
  const html = await renderToString(pre);
  assert.ok(html.includes('青岛\n原始分片'));
  assert.ok(html.includes('&lt;script&gt;'));
  assert.ok(!html.includes('<script>'));
});

test('failed requests display an error and retry loads rows rather than showing empty success', async () => {
  let failed = true;
  const view = viewer(async () => {
    if (failed) throw new Error('向量存储不可用');
    return page();
  });
  await view.open();
  const alert = view.find('a-alert');
  assert.equal(alert.props.type, 'error');
  assert.equal(alert.props.message, '向量存储不可用');
  assert.equal(view.find('a-table'), undefined);
  failed = false;
  await nodes(alert.children.action(), 'a-button')[0].props.onClick();
  assert.equal(view.find('a-table').props['data-source'].length, 1);
});

test('older document responses and responses after closing cannot replace current rows', async () => {
  let resolveOld;
  let resolveClosed;
  const view = viewer((params) => {
    if (params.docId === 'old')
      return new Promise((resolve) => {
        resolveOld = resolve;
      });
    if (params.docId === 'closing')
      return new Promise((resolve) => {
        resolveClosed = resolve;
      });
    return Promise.resolve(page({ docId: 'new', records: [{ ...chunk, content: '新的文档分片' }] }));
  });
  const old = view.open('old');
  await view.open('new');
  resolveOld(page({ docId: 'old', records: [{ ...chunk, content: '旧分片' }] }));
  await old;
  assert.equal(view.find('a-table').props['data-source'][0].content, '新的文档分片');
  const closing = view.open('closing');
  view.root().props.onVisibleChange(false);
  resolveClosed(page());
  await closing;
  assert.equal(view.find('a-table').props['data-source'].length, 0);
});

test('refresh corrects a page that no longer exists after rebuild', async () => {
  const calls = [];
  const view = viewer(async (params) => {
    calls.push(params);
    return page({ total: calls.length === 1 ? 25 : 5 });
  });
  await view.open();
  view.find('a-table').props.onChange({ current: 3, pageSize: 10 });
  await flush();
  assert.equal(calls.at(-1).pageNo, 1);
  assert.equal(view.find('a-table').props.pagination.current, 1);
  assert.equal(view.find('a-table').props.pagination.total, 5);
});

test('building, failed and search-empty states have distinct messages', async () => {
  let result = page({ docStatus: 'building', records: [], total: 0, chunkCount: 0 });
  const view = viewer(async () => result);
  await view.open('doc-1', 'building');
  assert.ok(view.find('a-alert').props.message.includes('正在构建'));
  assert.equal(nodes(view.find('a-table').children.emptyText(), 'a-empty')[0].props.description, '文档构建中，暂未读取到分片');
  result = page({ docStatus: 'failed', records: [], total: 0, chunkCount: 0 });
  await view.open('doc-1', 'failed');
  assert.ok(view.find('a-alert').props.message.includes('构建失败'));
  result = page({ records: [], total: 0, chunkCount: 25 });
  const search = view.find('a-input-search');
  search.props['onUpdate:value']('不存在的词');
  search.props.onSearch();
  await flush();
  assert.equal(nodes(view.find('a-table').children.emptyText(), 'a-empty')[0].props.description, '没有匹配的分片，请更换关键词');
});
