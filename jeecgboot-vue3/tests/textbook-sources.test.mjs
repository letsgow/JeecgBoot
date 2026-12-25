import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';

const require = createRequire(import.meta.url);
const Vue = require('vue');
const { parse, compileScript, compileTemplate } = require('@vue/compiler-sfc');
const ts = require('typescript');
const base = new URL('../src/views/super/airag/aitextbook/', import.meta.url);
const result = (value) => ({ success: true, code: 200, result: value });
const transpile = (source) =>
  ts.transpileModule(source, { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS } }).outputText;

function evaluate(source, dependencies, globals = {}) {
  const module = { exports: {} };
  runInNewContext(transpile(source), {
    module,
    exports: module.exports,
    Error,
    ...globals,
    require(name) {
      if (name in dependencies) return dependencies[name];
      throw new Error(`Unexpected dependency: ${name}`);
    },
  });
  return module.exports;
}

function component(filename, api = {}, props = {}, globals = {}) {
  const file = new URL(`components/${filename}`, base);
  const parsed = parse(readFileSync(file, 'utf8'), { filename: file.pathname });
  assert.deepEqual(parsed.errors, []);
  const script = compileScript(parsed.descriptor, { id: filename });
  const template = compileTemplate({
    source: parsed.descriptor.template.content,
    filename: file.pathname,
    id: filename,
    compilerOptions: { mode: 'function' },
  });
  assert.deepEqual(template.errors, []);
  const confirmations = [];
  const messages = [];
  const runtime = { ...Vue, watch() {}, onBeforeUnmount() {}, resolveComponent: (name) => ({ name }) };
  const compiled = evaluate(
    script.content,
    {
      vue: runtime,
      'vue-router': { useRoute: () => ({ query: {} }), useRouter: () => ({ replace() {} }) },
      'ant-design-vue': { Modal: { confirm: (options) => confirmations.push(options) } },
      '/@/hooks/web/useMessage': {
        useMessage: () => ({
          createMessage: Object.fromEntries(['warning', 'error', 'success'].map((name) => [name, (text) => messages.push(text)])),
        }),
      },
      '/@/utils/uuid': { buildUUID: () => 'uuid' },
      '/@/components/Markdown': { MarkdownViewer: 'MarkdownViewer' },
      '../AiTextbook.api': { TEXTBOOK_ERROR_CODES: {}, ...api },
    },
    globals
  );
  const state = compiled.default.setup(props, { expose() {}, emit() {} });
  const render = new Function('Vue', template.code)(runtime);
  return { state, confirmations, messages, root: () => render(Vue.proxyRefs(state), []) };
}

test('仅传变量可发送并重试，空对象不能代替问题', async () => {
  const requests = [];
  const view = component('AiTextbookDebugPanel.vue', {
    textbookChat: async (params) => { requests.push(JSON.parse(JSON.stringify(params))); },
  }, { appId: 'app-1', knowledgeId: 'know-1', prompt: '${kp_list}' });
  const state = view.state;
  state.userId.value = 'user-1';
  state.activeSession.value = { sessionId: 'session-1', userId: 'user-1', appId: 'app-1', knowledgeId: 'know-1' };
  state.draft.value = '  ';
  assert.equal(state.canAsk.value, false);
  nodes(view.root(), 'a-textarea').find((n) => n.props['aria-label'] === 'kp_list').props['onUpdate:value']('A320');
  const send = nodes(view.root(), 'a-button').find((n) => textOf(n) === '发送');
  assert.equal(send.props.disabled, false);
  await send.props.onClick();
  assert.equal('question' in requests[0], false);
  assert.deepEqual(requests[0].input, { biz_params: { kp_list: 'A320' } });
  assert.ok(textOf(view.root()).includes('仅使用提示词变量'));
  state.variableMode.value = 'json';
  state.variableDraft.value = '{}';
  assert.equal(state.canAsk.value, false);
  await state.handleAsk();
  assert.equal(requests.length, 1);
  await state.handleRetryTurn(state.turns.value[0]);
  assert.deepEqual(requests[1], requests[0]);
  state.variableDraft.value = '{"other":null}';
  assert.equal(state.canAsk.value, true);
  await state.handleAsk();
  assert.equal('question' in requests[2], false);
  assert.deepEqual(requests[2].input, { biz_params: { other: null } });
});

test('默认表单去重并原样传递多行知识点，切换模式只发送当前草稿', async () => {
  const requests = [];
  const view = component('AiTextbookDebugPanel.vue', {
    textbookChat: async (params) => { requests.push(JSON.parse(JSON.stringify(params))); },
  }, { appId: 'app-1', knowledgeId: 'know-1', prompt: '${kp_list} ${年级2} ${kp_list} ${bad-key}' });
  const state = view.state;
  state.userId.value = 'user-1';
  state.activeSession.value = { sessionId: 'session-1', userId: 'user-1', appId: 'app-1', knowledgeId: 'know-1' };
  const fields = nodes(view.root(), 'a-textarea').filter((n) => n.props['aria-label']);
  assert.deepEqual(fields.map((n) => n.props['aria-label']), ['kp_list', '年级2']);
  const raw = 'KP1: 空客A320的研制背景与技术首创\n• 提问方向: 考察"首款数字电传操纵商用飞机"\nKP13: 座位布局"左二右三"（2+3）\n';
  fields[0].props['onUpdate:value'](raw);
  const switchMode = nodes(view.root(), 'a-radio-group')[0].props['onUpdate:value'];
  switchMode('json');
  state.variableDraft.value = '{"other":1}';
  state.draft.value = '测试 JSON';
  await state.handleAsk();
  assert.deepEqual(requests[0].input, { biz_params: { other: 1 } });
  switchMode('form');
  state.draft.value = '出题';
  await state.handleAsk();
  assert.deepEqual(requests[1].input, { biz_params: { kp_list: raw } });
  fields[0].props['onUpdate:value']('');
  state.draft.value = '再试';
  await state.handleAsk();
  assert.equal('input' in requests[2], false);
});

test('调试面板校验变量，按百炼格式发送，重试复用原值，清空后不传', async () => {
  const requests = [];
  const view = component('AiTextbookDebugPanel.vue', {
    textbookChat: async (params) => { requests.push(JSON.parse(JSON.stringify(params))); },
  }, { appId: 'app-1', knowledgeId: 'know-1' });
  const state = view.state;
  state.userId.value = 'user-1';
  state.activeSession.value = { sessionId: 'session-1', userId: 'user-1', appId: 'app-1', knowledgeId: 'know-1' };
  nodes(view.root(), 'a-radio-group')[0].props['onUpdate:value']('json');
  const field = nodes(view.root(), 'a-textarea').find((node) => node.props['aria-label'] === '提示词变量 JSON');
  const fill = field.props['onUpdate:value'];
  state.draft.value = '复习';
  for (const invalid of ['{', '[]', 'null']) {
    fill(invalid);
    await state.handleAsk();
    assert.equal(state.draft.value, '复习');
    assert.equal(requests.length, 0);
    assert.match(view.messages.at(-1), /JSON/);
  }
  const values = { kp_list: ['函数', '极限'], grade: '大一', count: 0, extra: null };
  fill(JSON.stringify(values));
  await state.handleAsk();
  assert.deepEqual(requests[0].input, { biz_params: values });
  assert.equal(state.turns.value[0].retryable, true);
  fill('{"grade":"大二"}');
  await state.handleRetryTurn(state.turns.value[0]);
  assert.deepEqual(requests[1], requests[0]);
  fill('');
  state.draft.value = '继续';
  await state.handleAsk();
  assert.equal('input' in requests[2], false);
});

function nodes(node, type) {
  if (!node || typeof node !== 'object') return [];
  if (Array.isArray(node)) return node.flatMap((child) => nodes(child, type));
  const children = typeof node.children?.default === 'function' ? node.children.default() : node.children;
  return [...(node.type === type || node.type?.name === type ? [node] : []), ...nodes(children, type)];
}

function textOf(node) {
  if (typeof node === 'string') return node;
  if (!node || typeof node !== 'object') return '';
  if (Array.isArray(node)) return node.map(textOf).join('');
  return textOf(typeof node.children?.default === 'function' ? node.children.default() : node.children);
}

function byClass(node, className) {
  return nodes(node, 'div').filter((item) => item.props?.class?.split(' ').includes(className));
}

function sendEvent(view, turn, event, payload) {
  view.state.handleEvent(`event: ${event}\ndata: ${JSON.stringify(payload)}`, turn);
}

const sources = [
  { id: 'lesson-a', category: 'textbook', filename: 'same.json', textbookId: '8753330031725715456', unitId: 'unit-a', lessonId: 'lesson-a' },
  { id: 'graph-a', category: 'graph', filename: 'graph.json', textbookId: '8753330031725715456' },
  { id: 'lesson-b', category: 'textbook', filename: 'same.json', textbookId: '8753330031725715457', unitId: 'unit-b', lessonId: 'lesson-b' },
];

test('source selection isolates lessons and graph and keeps graph required', async () => {
  const view = component('TextbookSourcePanel.vue', { textbookSourceList: async () => result(sources) }, { knowledgeId: 'know-1' });
  await view.state.loadSources();
  view.state.selectedTextbookId.value = sources[0].textbookId;
  assert.equal(view.state.textbookSources.value.length, 1);
  assert.equal(view.state.graphSource.value.id, 'graph-a');
  assert.equal(view.state.canBuild.value, true);
  view.state.selectedTextbookId.value = sources[2].textbookId;
  assert.equal(view.state.textbookSources.value[0].lessonId, 'lesson-b');
  assert.equal(view.state.graphSource.value, null);
  assert.equal(view.state.canBuild.value, false);
  const buildButton = nodes(view.root(), 'a-button').find((button) => textOf(button).includes('构建教材索引'));
  assert.equal(buildButton.props.disabled, true);
});

test('one textbook is automatically selected and unscoped legacy graphs cannot enable build', async () => {
  const view = component(
    'TextbookSourcePanel.vue',
    { textbookSourceList: async () => result([sources[0], { ...sources[1], textbookId: null }]) },
    { knowledgeId: 'know-1' }
  );
  await view.state.loadSources();
  assert.equal(view.state.selectedTextbookId.value, sources[0].textbookId);
  assert.equal(view.state.canBuild.value, false);
});

test('converted Markdown sources count as lesson JSON and enable the build button', async () => {
  const calls = [];
  const view = component(
    'TextbookSourcePanel.vue',
    {
      textbookSourceList: async () => result([{ ...sources[0], filename: 'lesson.md', contentFormat: 'blocks' }, sources[1]]),
      textbookSourceBuild: async (params) => (calls.push(params), result({ status: 'COMPLETE' })),
    },
    { knowledgeId: 'know-1' }
  );
  await view.state.loadSources();
  assert.equal(view.state.lessonJsonCount.value, 1);
  const buildButton = nodes(view.root(), 'a-button').find((button) => textOf(button).includes('构建教材索引'));
  assert.equal(buildButton.props.disabled, false);
  await buildButton.props.onClick();
  assert.equal(calls[0].textbookId, sources[0].textbookId);
});

test('legacy Markdown sources never enable build, including explicit Markdown with a JSON filename', async () => {
  for (const legacy of [
    { filename: 'lesson.MD' },
    { filename: 'lesson.md', contentFormat: 'markdown' },
    { filename: 'lesson.json', contentFormat: 'markdown' },
  ]) {
    const calls = [];
    const view = component(
      'TextbookSourcePanel.vue',
      {
        textbookSourceList: async () => result([{ ...sources[0], ...legacy }, sources[1]]),
        textbookSourceBuild: async (params) => calls.push(params),
      },
      { knowledgeId: 'know-1' }
    );
    await view.state.loadSources();
    assert.equal(view.state.lessonJsonCount.value, 0);
    const buildButton = nodes(view.root(), 'a-button').find((button) => textOf(button).includes('构建教材索引'));
    assert.equal(buildButton.props.disabled, true);
    await view.state.build();
    assert.equal(calls.length, 0);
  }
});

test('legacy Markdown does not prevent a converted lesson in the same textbook from enabling build', async () => {
  const view = component(
    'TextbookSourcePanel.vue',
    {
      textbookSourceList: async () =>
        result([
          { ...sources[0], filename: 'legacy.md' },
          { ...sources[0], id: 'converted', filename: 'converted.md', contentFormat: 'blocks' },
          sources[1],
        ]),
    },
    { knowledgeId: 'know-1' }
  );
  await view.state.loadSources();
  assert.equal(view.state.lessonJsonCount.value, 1);
  assert.equal(view.state.canBuild.value, true);
});

test('file and folder pickers accept Markdown and JSON, ignore other extensions and upload both formats', async () => {
  const calls = [];
  const view = component(
    'TextbookSourcePanel.vue',
    { textbookSourceList: async () => result([]), textbookSourceUpload: async (...params) => (calls.push(params), result(null)) },
    { knowledgeId: 'know-1' }
  );
  const pickers = nodes(view.root(), 'a-upload').filter((picker) => picker.props['before-upload'] === view.state.onPickTextbook);
  assert.equal(pickers.length, 2);
  assert.ok(pickers.some((picker) => 'directory' in picker.props));
  for (const [index, picker] of pickers.entries()) {
    assert.equal(picker.props.accept, '.json,.md');
    assert.equal(picker.props['before-upload']({ name: `lesson-${index}.MD` }), false);
    assert.equal(picker.props['before-upload']({ name: `arbitrary-lesson-${index}.JSON` }), false);
    assert.equal(picker.props['before-upload']({ name: `image-${index}.png` }), false);
    assert.equal(picker.props['before-upload']({ name: `lesson-${index}.md.bak` }), false);
  }
  assert.equal(view.state.pendingFiles.value.length, 4);
  assert.equal(view.messages.length, 4);
  assert.ok(view.messages.every((message) => message.includes('忽略') && message.includes('.json') && message.includes('.md')));
  await view.state.uploadTextbooks();
  assert.deepEqual(
    calls.map(([file]) => file.name),
    ['lesson-0.MD', 'arbitrary-lesson-0.JSON', 'lesson-1.MD', 'arbitrary-lesson-1.JSON']
  );
  assert.ok(calls.every(([, knowledgeId]) => knowledgeId === 'know-1'));
  const hint = nodes(view.root(), 'a-alert')[0].children.message();
  assert.ok(textOf(hint).includes('Markdown'));
  assert.ok(textOf(hint).includes('自动转换'));
});

test('preview button loads staged source detail and renders metadata, ordered safe blocks and the full JSON', async () => {
  const calls = [];
  const copies = [];
  const blocks = [
    { ordinal: 3, id: 'paragraph', type: 'paragraph', text: '<script>正文</script>\n第二行', ref: 'external-ref' },
    ...Array.from({ length: 6 }, (_, index) => ({
      ordinal: index === 0 ? 1 : index + 3,
      id: `heading-${index + 1}`,
      type: `h${index + 1}`,
      text: `标题${index + 1}`,
    })),
    { ordinal: 2, id: 'intro', type: 'paragraph', text: '导语' },
  ];
  const content = { meta: { textbookId: sources[0].textbookId, unitId: 'unit-a', lessonId: 'lesson-a' }, blocks, extra: { preserved: true } };
  const detail = { ...sources[0], filename: 'converted.md', contentFormat: 'blocks', content: JSON.stringify(content) };
  const view = component(
    'TextbookSourcePanel.vue',
    { textbookSourceList: async () => result([detail, sources[1]]), textbookSourceDetail: async (params) => (calls.push(params), result(detail)) },
    { knowledgeId: 'know-1' },
    { navigator: { clipboard: { writeText: async (text) => copies.push(text) } } }
  );
  await view.state.loadSources();
  const list = nodes(view.root(), 'a-list')[0];
  const row = nodes(list.children.renderItem({ item: list.props['data-source'][0] }), 'a-list-item')[0];
  const actions = nodes(row.children.actions(), 'a-button');
  assert.equal(textOf(actions[0]), '预览 JSON');
  assert.equal(textOf(actions[1]), '删除');
  await actions[0].props.onClick();
  assert.equal(calls.length, 1);
  assert.equal(calls[0].knowledgeId, 'know-1');
  assert.equal(calls[0].id, detail.id);
  const modal = nodes(view.root(), 'a-modal')[0];
  assert.equal(modal.props.open, true);
  for (const expected of [detail.filename, detail.textbookId, detail.unitId, detail.lessonId, '块总数：8']) {
    assert.ok(textOf(modal).includes(expected), `Missing preview metadata: ${expected}`);
  }
  const tabs = nodes(modal, 'a-tabs')[0];
  assert.equal(tabs.props['active-key'], 'blocks');
  assert.deepEqual(
    nodes(tabs, 'a-tab-pane').map((tab) => tab.props.tab),
    ['切分块预览', '原始 JSON']
  );
  const renderedBlocks = nodes(tabs, 'article');
  assert.equal(renderedBlocks.length, blocks.length);
  for (let index = 0; index < renderedBlocks.length; index++) {
    assert.ok(textOf(renderedBlocks[index]).includes(`#${index + 1}`));
  }
  const paragraph = renderedBlocks.find((block) => textOf(block).includes('external-ref'));
  assert.ok(textOf(paragraph).includes(blocks[0].text));
  assert.equal(nodes(paragraph, 'script').length, 0);
  for (let level = 1; level <= 6; level++) {
    const heading = renderedBlocks.find((block) => textOf(block).includes(`heading-${level}`));
    assert.ok(heading.props.class.includes(`block-heading-h${level}`));
    assert.ok(nodes(heading, 'a-tag').some((tag) => textOf(tag) === `h${level}`));
  }
  tabs.props['onUpdate:activeKey']('raw');
  const rawModal = nodes(view.root(), 'a-modal')[0];
  const raw = nodes(rawModal, 'pre')[0];
  assert.equal(textOf(raw), JSON.stringify(content, null, 2));
  assert.ok(!raw.props?.innerHTML);
  const copy = nodes(rawModal, 'a-button').find((button) => textOf(button) === '复制 JSON');
  await copy.props.onClick();
  assert.equal(copies[0], JSON.stringify(content, null, 2));
  assert.ok(view.messages.includes('JSON 已复制'));
});

test('preview shows loading and handles business failures, network errors and non-JSON legacy Markdown', async () => {
  let resolveDetail;
  const view = component(
    'TextbookSourcePanel.vue',
    { textbookSourceDetail: () => new Promise((resolve) => (resolveDetail = resolve)) },
    { knowledgeId: 'know-1' }
  );
  const pending = view.state.openPreview(sources[0]);
  assert.equal(nodes(view.root(), 'a-modal')[0].props.open, true);
  assert.equal(nodes(view.root(), 'a-spin').length, 1);
  resolveDetail({ success: false, code: 500, message: '详情加载失败' });
  await pending;
  let modal = nodes(view.root(), 'a-modal')[0];
  assert.ok(nodes(modal, 'a-alert').some((alert) => alert.props.message === '详情加载失败'));
  assert.equal(nodes(modal, 'a-tabs').length, 0);
  for (const response of [
    () => {
      throw new Error('网络不可用');
    },
    () => result({ ...sources[0], filename: 'legacy.md', contentFormat: 'markdown', content: '# 旧教材' }),
    () => result({ ...sources[0], filename: 'legacy.md', content: '# 旧教材' }),
  ]) {
    const failed = component('TextbookSourcePanel.vue', { textbookSourceDetail: response }, { knowledgeId: 'know-1' });
    await failed.state.openPreview(sources[0]);
    modal = nodes(failed.root(), 'a-modal')[0];
    const alert = nodes(modal, 'a-alert')[0];
    assert.ok(alert.props.message.includes('网络不可用') || alert.props.message.includes('遗留 Markdown'));
    assert.equal(nodes(modal, 'a-tabs').length, 0);
    assert.equal(nodes(modal, 'a-spin').length, 0);
  }
});

test('valid JSON with empty, missing or invalid blocks remains available in the raw tab', async () => {
  for (const content of [{ blocks: [] }, { graph: [] }, { blocks: [null] }, null]) {
    const view = component(
      'TextbookSourcePanel.vue',
      { textbookSourceDetail: async () => result({ ...sources[0], content: JSON.stringify(content) }) },
      { knowledgeId: 'know-1' }
    );
    await view.state.openPreview(sources[0]);
    const modal = nodes(view.root(), 'a-modal')[0];
    assert.equal(nodes(modal, 'a-tabs').length, 1);
    assert.equal(nodes(modal, 'article').length, 0);
    assert.equal(textOf(nodes(modal, 'pre')[0]), JSON.stringify(content, null, 2));
    assert.ok(nodes(modal, 'a-alert').length > 0 || textOf(modal).includes('暂无切分块'));
  }
});

test('closing, reopening or switching knowledge prevents stale preview responses from replacing the current detail', async () => {
  const pending = [];
  const props = Vue.reactive({ knowledgeId: 'know-1' });
  const view = component('TextbookSourcePanel.vue', { textbookSourceDetail: () => new Promise((resolve) => pending.push(resolve)) }, props);
  const first = view.state.openPreview(sources[0]);
  nodes(view.root(), 'a-modal')[0].props.onCancel();
  assert.equal(nodes(view.root(), 'a-modal')[0].props.open, false);
  const second = view.state.openPreview(sources[2]);
  const detail = { ...sources[2], content: JSON.stringify({ blocks: [] }) };
  pending[1](result(detail));
  await second;
  pending[0](result({ ...sources[0], content: JSON.stringify({ blocks: [] }) }));
  await first;
  assert.equal(view.state.previewDetail.value.id, sources[2].id);
  const third = view.state.openPreview(sources[0]);
  assert.equal(nodes(view.root(), 'a-tabs').length, 0);
  props.knowledgeId = 'know-2';
  pending[2](result({ ...sources[0], content: JSON.stringify({ blocks: [] }) }));
  await third;
  assert.equal(nodes(view.root(), 'a-tabs').length, 0);
});

test('copy failure offers manual JSON copying', async () => {
  const view = component(
    'TextbookSourcePanel.vue',
    { textbookSourceDetail: async () => result({ ...sources[0], content: '{"blocks":[]}' }) },
    { knowledgeId: 'know-1' },
    { navigator: {} }
  );
  await view.state.openPreview(sources[0]);
  const copy = nodes(view.root(), 'a-button').find((button) => textOf(button) === '复制 JSON');
  await copy.props.onClick();
  assert.ok(view.messages.some((message) => message.includes('手动') && message.includes('复制')));
});

test('source detail API uses the dedicated endpoint, preserves the Result envelope and suppresses global error prompts', async () => {
  const calls = [];
  const detail = { ...sources[0], contentFormat: 'blocks', content: '{"blocks":[]}' };
  const api = evaluate(readFileSync(new URL('AiTextbook.api.ts', base), 'utf8'), {
    '/@/utils/http/axios': { defHttp: { get: async (...args) => (calls.push(args), result(detail)) } },
    'ant-design-vue': { Modal: {} },
  });
  const response = await api.textbookSourceDetail({ knowledgeId: 'know-1', id: detail.id });
  assert.equal(api.Api.sourceDetail, '/airag/textbook/source/detail');
  assert.equal(calls[0][0].url, api.Api.sourceDetail);
  assert.equal(calls[0][0].params.knowledgeId, 'know-1');
  assert.equal(calls[0][0].params.id, detail.id);
  assert.equal(calls[0][1].isTransformResponse, false);
  assert.equal(calls[0][1].errorMessageMode, 'none');
  assert.equal(response.result.content, detail.content);
});

test('graph upload, clear confirmation and build carry the selected textbook identity', async () => {
  const calls = [];
  const view = component(
    'TextbookSourcePanel.vue',
    {
      textbookSourceList: async () => result(sources),
      textbookGraphUpload: async (...params) => (calls.push(['graph', params]), result(null)),
      textbookSourceClear: async (params) => (calls.push(['clear', params]), result(null)),
      textbookSourceBuild: async (params) => (calls.push(['build', params]), result({ status: 'COMPLETE' })),
    },
    { knowledgeId: 'know-1' }
  );
  await view.state.loadSources();
  await view.state.onPickGraph({ name: 'graph.json' });
  assert.equal(calls.length, 0);
  view.state.selectedTextbookId.value = sources[0].textbookId;
  await view.state.onPickGraph({ name: 'graph.json' });
  assert.equal(calls[0][1][2], sources[0].textbookId);
  view.state.clearCategory('textbook');
  view.state.selectedTextbookId.value = sources[2].textbookId;
  await view.confirmations[0].onOk();
  assert.equal(calls[1][1].textbookId, sources[0].textbookId);
  view.state.selectedTextbookId.value = sources[0].textbookId;
  await view.state.build();
  assert.equal(calls[2][1].textbookId, sources[0].textbookId);
});

test('API forwards optional textbook and import scopes and unwraps chunk detail', async () => {
  const calls = [];
  const http = Object.fromEntries(
    ['get', 'post', 'uploadFile'].map((method) => [
      method,
      async (...args) => (calls.push({ method, args }), result({ chunkId: 'chunk-1', ref: 'heading-ref' })),
    ])
  );
  const api = evaluate(readFileSync(new URL('AiTextbook.api.ts', base), 'utf8'), {
    '/@/utils/http/axios': { defHttp: http },
    'ant-design-vue': { Modal: {} },
  });
  const scope = { knowledgeId: 'know-1', textbookId: sources[0].textbookId };
  await api.textbookSourceList(scope);
  await api.textbookSourceClear({ ...scope, category: 'graph' });
  await api.textbookSourceBuild(scope);
  await api.textbookGraphUpload({ name: 'graph.json' }, scope.knowledgeId, scope.textbookId);
  assert.equal(calls[3].args[1].data.textbookId, scope.textbookId);
  const detail = await api.textbookChunkDetail({ knowledgeId: scope.knowledgeId, chunkId: 'chunk-1', importId: 'version-1' });
  assert.equal(detail.chunkId, 'chunk-1');
  assert.equal(detail.ref, 'heading-ref');
  assert.ok(!('dataHash' in detail));
  assert.equal(calls[4].args[0].params.importId, 'version-1');
  assert.equal(calls[0].args[0].params.textbookId, scope.textbookId);
  assert.equal(calls[1].args[0].params.textbookId, scope.textbookId);
  assert.equal(calls[2].args[0].params.textbookId, scope.textbookId);
  await api.textbookGraphUpload({ name: 'graph.json' }, scope.knowledgeId);
  assert.ok(!('textbookId' in calls[5].args[1].data));
});

test('a completed answer unlocks clear and send even when the SSE connection stays open', async () => {
  let reads = 0;
  let cancelled = false;
  let resolvePendingRead;
  const reader = {
    read() {
      reads++;
      if (reads === 1) {
        return Promise.resolve({
          done: false,
          value: new TextEncoder().encode(
            'event:message\ndata:部分回答\n\nevent:done\ndata:{"status":"ok","answer":"完整回答","persist":"saved","citations":[]}\n\nevent:message\ndata:迟到片段\n\n'
          ),
        });
      }
      return new Promise((resolve) => { resolvePendingRead = resolve; });
    },
    cancel() {
      cancelled = true;
      resolvePendingRead?.({ done: true });
      return Promise.resolve();
    },
    releaseLock() {},
  };
  const view = component(
    'AiTextbookDebugPanel.vue',
    { textbookChat: async () => ({ getReader: () => reader }) },
    { appId: 'app-1', knowledgeId: 'know-1' },
    { TextDecoder }
  );
  view.state.userId.value = 'user-1';
  view.state.activeSession.value = { sessionId: 'session-1', userId: 'user-1', appId: 'app-1', knowledgeId: 'know-1' };
  view.state.draft.value = '问题';
  const sending = view.state.handleAsk();
  try {
    assert.equal(view.state.draft.value, '');
    view.state.handleClearView();
    assert.equal(view.state.turns.value.length, 1, 'generating answers must remain visible');
    await new Promise(setImmediate);
    assert.equal(view.state.streaming.value, false, 'done must release the UI without waiting for HTTP EOF');
    assert.equal(reads, 1);
    assert.equal(cancelled, true);
    assert.equal(view.state.turns.value[0].answer, '完整回答');
    assert.equal(view.state.turns.value[0].persisted, 'saved');
    view.state.handleClearView();
    assert.equal(view.state.turns.value.length, 0);
    assert.equal(view.state.activeSession.value.sessionId, 'session-1');
    view.state.draft.value = '下一问';
    assert.equal(view.state.canAsk.value, true);
  } finally {
    await reader.cancel();
    await sending;
  }
});

test('debug hits retain version and lesson record IDs and load details in the bound knowledge scope', async () => {
  const calls = [];
  const view = component(
    'AiTextbookDebugPanel.vue',
    { textbookChunkDetail: async (params) => (calls.push(params), { chunkId: params.chunkId, ref: 'heading-ref', content: '正文' }) },
    { appId: 'app-1', knowledgeId: 'know-1' }
  );
  view.state.activeSession.value = { knowledgeId: 'bound-knowledge' };
  view.state.selectedKnowledgeId.value = 'temporary-knowledge';
  const tool = view.state.attachHitUiState(
    { hits: [{ chunkId: 'chunk-1', importId: 'version-1', lessonRecordId: 'snapshot-1', textbookId: sources[0].textbookId, ref: 'heading-ref' }] },
    0,
    'turn-1'
  );
  assert.equal(tool.hits[0].lessonRecordId, 'snapshot-1');
  assert.equal(tool.hits[0].textbookId, sources[0].textbookId);
  assert.equal(tool.hits[0].ref, 'heading-ref');
  await view.state.loadHitDetail(tool.hits[0]);
  assert.equal(tool.hits[0].detail.ref, 'heading-ref');
  assert.equal(calls[0].importId, 'version-1');
  assert.equal(calls[0].knowledgeId, 'bound-knowledge');
  const legacy = view.state.attachHitUiState({ hits: [{ chunkId: 'old-chunk' }] }, 1, 'turn-1');
  await view.state.loadHitDetail(legacy.hits[0]);
  assert.ok(!('importId' in calls[1]));
});

test('historical tool hits and final citations prefer ref, silently fall back to dataHash and never display the old field label', () => {
  const view = component('AiTextbookDebugPanel.vue', {}, { appId: 'app-1' });
  for (const { fields, expected } of [
    { fields: { ref: 'current-ref' }, expected: 'current-ref' },
    { fields: { ref: 'current-ref', dataHash: 'legacy-hash' }, expected: 'current-ref' },
    { fields: { dataHash: 'legacy-hash' }, expected: 'legacy-hash' },
    { fields: { ref: '', dataHash: 'legacy-hash' }, expected: 'legacy-hash' },
    { fields: {}, expected: undefined },
  ]) {
    const hit = { chunkId: 'history-chunk', ...fields };
    for (const withCitations of [false, true]) {
      const restored = view.state.toDebugTurn(
        {
          turnId: 'history',
          status: 'completed',
          answer: '历史回答',
          tools: [{ toolName: 'searchContent', hits: [hit] }],
          ...(withCitations ? { citations: [hit] } : {}),
        },
        'session-1'
      );
      view.state.turns.value = [restored];
      assert.equal(restored.tools[0].hits[0].ref, expected);
      if (withCitations) assert.equal(restored.citations[0].ref, expected);
      for (const section of ['tool-hits', 'answer-citations']) {
        const text = textOf(byClass(view.root(), section)[0]);
        assert.ok(!text.includes('dataHash'));
        if (expected) assert.ok(text.includes(`标题引用（ref）：${expected}`));
        else assert.ok(!text.includes('标题引用（ref）'));
        if (fields.ref) assert.ok(!text.includes('legacy-hash'));
      }
      assert.equal(hit.ref, fields.ref);
    }
  }
});

test('source preview highlights the exact UTF-16 block range, not chunk offsets', () => {
  const view = component('AiTextbookDebugPanel.vue', {}, { appId: 'app-1' });
  const preview = view.state.sourceTextParts({ blockId: 'block-1', startOffset: 1, endOffset: 4, text: '前😀后尾' });
  assert.equal(preview.before, '前');
  assert.equal(preview.match, '😀后');
  assert.equal(preview.after, '尾');
  assert.equal(view.state.sourceTextParts({ blockId: 'block-2', startOffset: 0, endOffset: 1 }).match, '');
  assert.equal(view.state.sourceTextParts({ blockId: 'block-2', startOffset: -1, endOffset: 10, text: '旧文本' }).match, '');
  assert.equal(view.state.sourceTextParts({ blockId: 'block-2', startOffset: 1, endOffset: 2, text: '😀' }).match, '');
});

test('rendered chunk details show snapshot metadata, ordered sources, safe highlights and a legacy fallback', () => {
  const view = component('AiTextbookDebugPanel.vue', {}, { appId: 'app-1' });
  const tool = view.state.attachHitUiState(
    {
      toolName: 'searchContent',
      hits: [{ chunkId: 'chunk-1', importId: 'version-1', lessonRecordId: 'snapshot-1', textbookId: sources[0].textbookId }],
    },
    0,
    'turn-1'
  );
  const raw = '<script>原块</script>';
  tool.hits[0].detail = {
    content: '正文',
    ref: 'detail-ref',
    startOffset: 99,
    endOffset: 100,
    sourceRefs: [
      { blockId: 'block-a', type: 'paragraph', ref: 'external-ref', text: raw, startOffset: 0, endOffset: raw.length },
      { blockId: 'block-b', startOffset: 0, endOffset: 1 },
    ],
  };
  view.state.turns.value = [{ rowKey: 'turn-1', tools: [tool], status: 'completed', question: '问题' }];
  const root = view.root();
  const text = textOf(root);
  for (const expected of ['version-1', 'snapshot-1', sources[0].textbookId, 'block-a', 'block-b', 'paragraph', 'external-ref', '[0, 19)']) {
    assert.ok(text.includes(expected), `Missing rendered value: ${expected}`);
  }
  assert.ok(text.indexOf('block-a') < text.indexOf('block-b'));
  const mark = nodes(root, 'mark')[0];
  assert.equal(textOf(mark), raw);
  assert.ok(!mark.props?.innerHTML);
  assert.ok(text.includes('未返回原块 text'));
  for (const section of ['tool-hits', 'answer-citations']) {
    const sectionText = textOf(byClass(root, section)[0]);
    assert.ok(sectionText.includes('标题引用（ref）：detail-ref'));
    assert.ok(!sectionText.includes('dataHash'));
  }
  tool.hits[0].detail = { content: '旧正文' };
  const legacyText = textOf(view.root());
  assert.ok(legacyText.includes('旧正文'));
  assert.ok(legacyText.includes('旧版本可能未保存 sourceRefs'));
});

test('tool SSE steps render actions, readable inputs, summaries and graph evidence with mode badges', () => {
  const view = component('AiTextbookDebugPanel.vue', {}, { appId: 'app-1' });
  const turn = view.state.createTurn('问题', 'request-1', 'session-1');
  view.state.turns.value = [turn];
  const modes = {
    graph_guided: '图谱精准缩圈',
    graph_plus_global: '图谱+全库兜底',
    global_fallback: '全库兜底',
    search: '子树召回',
    sequential: '顺序通读',
  };
  for (const mode of Object.keys(modes)) {
    sendEvent(view, turn, 'tool', {
      toolName: 'searchContent',
      arguments: JSON.stringify({ limit: 5, sectionId: 'section-1', keyword: '关键字', query: '查询内容' }),
      hitCount: 2,
      step: {
        action: '图谱过筛 + 章节子树向量召回',
        summary: '已定位相关章节，召回两个分片',
        mode,
        entities: ['电流', '电压'],
        relations: ['电流 → 相关 → 电压'],
        sections: ['第一章 / 第一节'],
      },
    });
  }
  const tools = byClass(view.root(), 'turn-tools')[0];
  assert.ok(textOf(tools).includes('作业过程（5 步）'));
  const cards = byClass(tools, 'tool-block');
  assert.equal(cards.length, 5);
  for (const [index, card] of cards.entries()) {
    const text = textOf(card);
    for (const expected of [
      `步骤 ${index + 1}`,
      '图谱过筛 + 章节子树向量召回',
      '输入 / 做了什么',
      '查询：查询内容',
      '关键词：关键字',
      '章节：section-1',
      'limit：5',
      '本步结果',
      '已定位相关章节，召回两个分片',
      '图谱实体',
      '图谱关系',
      '定位章节',
      '电流 → 相关 → 电压',
      '第一章 / 第一节',
    ]) {
      assert.ok(text.includes(expected), `Missing step value: ${expected}`);
    }
    assert.ok(text.indexOf('查询：') < text.indexOf('关键词：'));
    assert.ok(text.indexOf('关键词：') < text.indexOf('章节：'));
    const tags = nodes(card, 'a-tag').map(textOf);
    for (const expected of ['searchContent', Object.values(modes)[index], '电流', '电压']) {
      assert.ok(tags.includes(expected), `Missing step tag: ${expected}`);
    }
  }
});

test('legacy tools retain readable arguments and result fallbacks without a structured step', () => {
  const view = component('AiTextbookDebugPanel.vue', {}, { appId: 'app-1' });
  const turn = view.state.toDebugTurn(
    {
      turnId: 'legacy',
      status: 'completed',
      tools: [
        { toolName: 'legacySearch', arguments: { query: '完整查询'.repeat(40), sectionId: 'section-1' }, hitCount: 0 },
        { toolName: 'legacyGraph', arguments: '{invalid-json', resultPreview: '没有相关关系' },
        { toolName: 'legacyRead', resultLength: 50 },
      ],
    },
    'session-1'
  );
  view.state.turns.value = [turn];
  const cards = byClass(view.root(), 'tool-block');
  assert.ok(textOf(cards[0]).includes('legacySearch'));
  assert.ok(textOf(cards[0]).includes('完整查询'.repeat(40)));
  assert.ok(textOf(cards[0]).includes('命中 0 条分片'));
  assert.ok(textOf(cards[1]).includes('{invalid-json'));
  assert.ok(textOf(cards[1]).includes('没有相关关系'));
  assert.ok(textOf(cards[2]).includes('50'));
  assert.ok(!textOf(view.root()).includes('undefined'));
});

test('done citations appear directly below the final answer and lazily load scoped chunk details with safe UTF-16 source highlights', async () => {
  const calls = [];
  let resolveDetail;
  const view = component(
    'AiTextbookDebugPanel.vue',
    { textbookChunkDetail: (params) => (calls.push(params), new Promise((resolve) => (resolveDetail = resolve))) },
    { appId: 'app-1' }
  );
  view.state.activeSession.value = { knowledgeId: 'bound-knowledge' };
  view.state.selectedKnowledgeId.value = 'temporary-knowledge';
  const turn = view.state.createTurn('问题', 'request-1', 'session-1');
  view.state.turns.value = [turn];
  sendEvent(view, turn, 'tool', { toolName: 'searchContent', hits: [{ chunkId: 'unused-tool-hit', score: 1 }] });
  sendEvent(view, turn, 'done', {
    status: 'ok',
    answer: '最终回答',
    citations: [
      {
        chunkId: 'final-chunk',
        importId: 'version-2',
        sectionId: 'section-1',
        lessonRecordId: 'snapshot-2',
        textbookId: sources[0].textbookId,
        lessonId: 'lesson-1',
        titlePath: '最终来源章节',
        ref: 'heading-ref',
        score: 0.9,
      },
    ],
  });
  const answer = byClass(view.root(), 'turn-answer')[0];
  const bubbleIndex = answer.children.findIndex((node) => node.props?.class?.includes('answer-bubble'));
  assert.ok(bubbleIndex >= 0);
  assert.ok(answer.children[bubbleIndex + 1].props.class.includes('answer-citations'));
  const citations = byClass(answer, 'answer-citations')[0];
  assert.ok(textOf(citations).includes('参考来源 / 溯源信息'));
  const panels = nodes(citations, 'a-collapse-panel');
  assert.equal(panels[0].props.header, '本轮回答溯源（1 条）');
  assert.equal(panels.length, 2);
  assert.ok(!textOf(citations).includes('unused-tool-hit'));
  assert.ok(textOf(citations).includes('version-2'));
  assert.ok(textOf(citations).includes('标题引用（ref）：heading-ref'));
  assert.ok(!textOf(citations).includes('dataHash'));
  assert.equal(calls.length, 0);
  const hitPanel = panels[1];
  const list = nodes(citations, 'a-collapse')[1];
  const loading = list.props.onChange([hitPanel.key]);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].knowledgeId, 'bound-knowledge');
  assert.equal(calls[0].chunkId, 'final-chunk');
  assert.equal(calls[0].importId, 'version-2');
  assert.ok(textOf(byClass(view.root(), 'answer-citations')[0]).includes('加载中'));
  resolveDetail({
    chunkId: 'final-chunk',
    ref: 'heading-ref',
    content: '干净分片正文',
    startOffset: 99,
    endOffset: 100,
    sourceRefs: [
      { blockId: 'source-block', type: 'paragraph', ref: 'external-ref', text: '前😀后<script>尾</script>', startOffset: 1, endOffset: 4 },
    ],
  });
  await loading;
  const expanded = byClass(view.root(), 'answer-citations')[0];
  for (const expected of ['干净分片正文', 'source-block', 'paragraph', 'external-ref', '[1, 4)', 'snapshot-2', '标题引用（ref）：heading-ref']) {
    assert.ok(textOf(expanded).includes(expected), `Missing final source value: ${expected}`);
  }
  assert.equal(view.state.answerCitations.value[turn.rowKey][0].detail.ref, 'heading-ref');
  assert.equal(textOf(expanded).split('标题引用（ref）').length - 1, 1);
  assert.equal(textOf(nodes(expanded, 'mark')[0]), '😀后');
  assert.equal(nodes(expanded, 'script').length, 0);
  assert.ok(!nodes(expanded, 'mark')[0].props?.innerHTML);
  await nodes(expanded, 'a-collapse')[1].props.onChange([hitPanel.key]);
  assert.equal(calls.length, 1);
});

test('streaming and legacy turns aggregate tool hits by importId and chunkId, retaining the best score in descending order', async () => {
  const calls = [];
  const view = component(
    'AiTextbookDebugPanel.vue',
    { textbookChunkDetail: async (params) => (calls.push(params), { content: '旧分片正文' }) },
    { appId: 'app-1' }
  );
  view.state.activeSession.value = { knowledgeId: 'know-1' };
  const tools = [
    {
      toolName: 'first',
      hits: [
        { chunkId: 'same', importId: 'v1', score: 0.2 },
        { chunkId: 'same', importId: 'v2', score: 0.5 },
        { chunkId: 'legacy' },
        { chunkId: 'zero', score: 0 },
      ],
    },
    {
      toolName: 'second',
      hits: [
        { chunkId: 'same', importId: 'v1', score: 0.9 },
        { chunkId: 'legacy', importId: '' },
      ],
    },
  ];
  const turn = view.state.createTurn('问题', 'request-1', 'session-1');
  view.state.turns.value = [turn];
  sendEvent(view, turn, 'tool', tools[0]);
  let panels = nodes(byClass(view.root(), 'answer-citations')[0], 'a-collapse-panel');
  assert.equal(panels[0].props.header, '本轮回答溯源（4 条）');
  sendEvent(view, turn, 'tool', tools[1]);
  sendEvent(view, turn, 'done', { status: 'ok', answer: '旧协议回答' });
  const restored = view.state.toDebugTurn({ turnId: 'history', tools, status: 'completed', answer: '历史回答' }, 'session-1');
  for (const current of [turn, restored]) {
    view.state.turns.value = [current];
    const citations = byClass(view.root(), 'answer-citations')[0];
    panels = nodes(citations, 'a-collapse-panel');
    assert.equal(panels[0].props.header, '本轮回答溯源（4 条）');
    assert.equal(panels.length, 5);
    for (const [index, panel] of panels.slice(1).entries()) {
      await nodes(citations, 'a-collapse')[1].props.onChange([panel.key]);
      assert.equal(calls.at(-1).chunkId, ['same', 'same', 'zero', 'legacy'][index]);
      assert.equal(calls.at(-1).importId, ['v1', 'v2', undefined, undefined][index]);
    }
  }
});

test('empty final citations are authoritative, finished turns without hits explain the absence, and retry clears final sources', () => {
  const view = component('AiTextbookDebugPanel.vue', {}, { appId: 'app-1' });
  const turn = view.state.createTurn('问题', 'request-1', 'session-1');
  view.state.turns.value = [turn];
  assert.ok(!textOf(view.root()).includes('本轮回答未命中'));
  sendEvent(view, turn, 'tool', { toolName: 'searchContent', hits: [{ chunkId: 'unused' }] });
  sendEvent(view, turn, 'done', { status: 'ok', answer: '回答', citations: [] });
  assert.equal(byClass(view.root(), 'answer-citations').length, 0);
  assert.ok(textOf(byClass(view.root(), 'turn-answer')[0]).includes('本轮回答未命中可展开的教材分片来源'));
  sendEvent(view, turn, 'done', { status: 'ok', answer: '回答', citations: [{ chunkId: 'final' }] });
  assert.equal(byClass(view.root(), 'answer-citations').length, 1);
  view.state.resetTurnForRetry(turn);
  assert.equal(byClass(view.root(), 'answer-citations').length, 0);
  assert.ok(!textOf(view.root()).includes('本轮回答未命中'));
  sendEvent(view, turn, 'error', { message: '失败' });
  assert.ok(textOf(byClass(view.root(), 'turn-answer')[0]).includes('本轮回答未命中可展开的教材分片来源'));
});

test('a late source-list response cannot replace a newer knowledge selection', async () => {
  let resolveOld;
  const props = Vue.reactive({ knowledgeId: 'old-knowledge' });
  const view = component(
    'TextbookSourcePanel.vue',
    {
      textbookSourceList: (params) =>
        params.knowledgeId === 'old-knowledge' ? new Promise((resolve) => (resolveOld = resolve)) : result([sources[2]]),
    },
    props
  );
  const oldRequest = view.state.loadSources();
  props.knowledgeId = 'new-knowledge';
  await view.state.loadSources();
  resolveOld(result(sources));
  await oldRequest;
  assert.equal(view.state.selectedTextbookId.value, sources[2].textbookId);
  assert.equal(view.state.sources.value.length, 1);
  assert.equal(view.state.loading.value, false);
});

test('failed lesson uploads remain queued for retry and failed list loads disable build', async () => {
  let failList = false;
  const view = component(
    'TextbookSourcePanel.vue',
    {
      textbookSourceList: async () => (failList ? { success: false, message: '加载失败' } : result(sources.slice(0, 2))),
      textbookSourceUpload: async () => ({ success: false }),
    },
    { knowledgeId: 'know-1' }
  );
  await view.state.loadSources();
  assert.equal(view.state.canBuild.value, true);
  view.state.onPickTextbook({ name: 'failed.json' });
  await view.state.uploadTextbooks();
  assert.equal(view.state.pendingFiles.value[0].name, 'failed.json');
  failList = true;
  await view.state.loadSources();
  assert.equal(view.state.canBuild.value, false);
  assert.ok(view.messages.includes('加载失败'));
});
