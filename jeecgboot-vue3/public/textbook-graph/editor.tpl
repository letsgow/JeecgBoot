<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>图谱数据在线表格编辑器</title>
<style>
  * { box-sizing: border-box; }
  [hidden] { display: none !important; }
  html { height: 100%; }
  body { font-family: "PingFang SC", "Microsoft YaHei", system-ui, sans-serif; margin: 0; height: 100%; height: 100dvh; display: flex; flex-direction: column; overflow: hidden; background: #fff; color: #222; font-size: 14px; }
  header { flex: none; background: #fff; border-bottom: 1px solid #e2e4e8; padding: 8px 12px; }
  header h1 { font-size: 15px; margin: 0; }
  body.embedded header, body.focus-mode header, body.focus-mode .statusbar { display: none; }
  .statusbar { display: flex; flex: none; align-items: center; gap: 12px; min-height: 26px; padding: 4px 12px; border-top: 1px solid #e2e4e8; font-size: 11px; color: #8590a1; overflow: hidden; white-space: nowrap; }
  .stats { color: #667; display: flex; gap: 12px; flex: none; }
  #savedAt, .version-tag { overflow: hidden; text-overflow: ellipsis; }
  #saveState { font-size: 12px; white-space: nowrap; }
  .editor-commands { display: flex; align-items: center; gap: 6px; margin-left: auto; flex: none; }
  .map-tools { display: flex; align-items: center; gap: 4px; }
  .map-tools button { padding: 5px 8px; font-size: 12px; }
  button:focus-visible, input:focus-visible, select:focus-visible { outline: 2px solid #1a66c2; outline-offset: 2px; }
  .stats b { color: #1a66c2; }
  #saveState.dirty { color: #c2621a; font-weight: bold; }
  .lock-banner { margin: 0; padding: 10px 20px; background: #fff4e5; color: #8a4b00; border-bottom: 1px solid #f0d3a8; font-size: 13px; line-height: 1.6; }
  .lock-banner[hidden] { display: none; }
  #saveState.clean { color: #1d8a3e; }
  .version-tag { color: #1a66c2; font-family: ui-monospace, Menlo, monospace; font-size: 12px; }
  .spacer { flex: 1; }
  button { font: inherit; padding: 6px 14px; border-radius: 6px; border: 1px solid #c8ccd4; background: #fff; cursor: pointer; }
  button:hover { background: #f0f2f5; }
  button.primary { background: #1a66c2; border-color: #1a66c2; color: #fff; }
  button.primary:hover { background: #1556a5; }
  button.danger { color: #b02a2a; }
  button:disabled { opacity: .5; cursor: not-allowed; }
  main { display: flex; flex: 1; min-height: 0; min-width: 0; }
  .panel { display: flex; flex-direction: column; flex: 1; min-height: 0; min-width: 0; background: #fff; }
  .toolbar { display: flex; flex: none; gap: 6px; padding: 7px 12px; border-bottom: 1px solid #e2e4e8; flex-wrap: wrap; align-items: center; }
  .toolbar > *, .editor-commands > * { min-width: 0; }
  .toolbar input[type=search], .toolbar select { padding: 5px 8px; border: 1px solid #c8ccd4; border-radius: 5px; font: inherit; font-size: 12px; }
  .toolbar input[type=search] { width: clamp(140px, 16vw, 220px); }
  .toolbar select { max-width: 140px; }
  .toolbar button { white-space: nowrap; }
  #tableView { flex: 1; min-height: 0; min-width: 0; overflow: auto; padding: 0 12px 12px; }
  #mapView { display: flex; flex-direction: column; flex: 1; min-height: 0; min-width: 0; }
  table { width: 100%; border-collapse: collapse; }
  th, td { text-align: left; padding: 7px 9px; border-bottom: 1px solid #eef0f3; vertical-align: top; }
  th { background: #f7f8fa; font-weight: 600; white-space: nowrap; position: sticky; top: 0; }
  th.sortable { cursor: pointer; user-select: none; }
  th.sortable:hover { background: #ebeef2; }
  .sarrow { color: #667; font-size: 11px; }
  td .code { color: #667; font-family: ui-monospace, Menlo, monospace; font-size: 12px; }
  td .desc { color: #777; }
  .rowbtns { white-space: nowrap; }
  .rowbtns button { padding: 3px 10px; font-size: 12px; margin-right: 4px; }
  .pager { display: flex; gap: 8px; align-items: center; margin-top: 12px; }
  .count { color: #888; }
  .seg { display: inline-flex; border: 1px solid #c8ccd4; border-radius: 6px; overflow: hidden; }
  .seg button { border: 0; border-radius: 0; padding: 7px 14px; background: #fff; color: #445; }
  .seg button + button { border-left: 1px solid #d8dce4; }
  .seg button.active { background: #1a66c2; color: #fff; }
  .seg button.active:hover { background: #1556a5; }
  .map-hint { color: #98a; font-size: 11px; overflow: hidden; text-overflow: ellipsis; }
  .mind { min-width: 100%; min-height: 100%; }
  .map-split { display: flex; flex: 1; min-height: 0; min-width: 0; align-items: stretch; }
  .map-side { flex: 0 0 250px; min-width: 0; overflow: auto; overscroll-behavior: contain; border-right: 1px solid #e4e8ef; background: #fbfcfe; padding: 8px 6px; }
  .map-canvas { flex: 1; min-width: 0; min-height: 0; overflow: auto; overscroll-behavior: contain; background: #fbfcfe; }
  .mind > .map-lesson-title, .mind > .mind-empty { margin: 12px; }
  .dir-unit { margin-bottom: 6px; }
  .dir-unit-head { display: flex; align-items: center; gap: 6px; padding: 5px 7px; border-radius: 7px; cursor: pointer; font-weight: 600; font-size: 13px; color: #33405a; background: #eef3fb; }
  .dir-unit-head:hover { background: #e3ecfb; }
  .dir-unit-head .tri { font-size: 9px; color: #7b8ba3; width: 10px; }
  .dir-unit-head .cnt { margin-left: auto; font-weight: 400; font-size: 11px; color: #8794a7; }
  .dir-lessons { margin: 4px 0 0 10px; padding-left: 8px; border-left: 1px dashed #dbe3ee; }
  .dir-lesson { display: flex; align-items: center; gap: 6px; padding: 4px 8px; margin: 2px 0; border-radius: 7px; font-size: 12.5px; color: #4a5670; cursor: pointer; }
  .dir-lesson:hover { background: #f0f5fd; }
  .dir-lesson.active { background: #dceafd; color: #1656a8; font-weight: 600; }
  .dir-lesson .cnt { margin-left: auto; font-size: 11px; color: #8a97a9; font-weight: 400; flex: none; }
  .dir-unit-head .dname, .dir-lesson .dname { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .dir-orphans { margin-top: 8px; border-top: 1px dashed #e3e8f0; padding-top: 8px; }
  .map-lesson-title { font-size: 13px; font-weight: 600; color: #33405a; margin: 2px 0 10px; display: flex; gap: 8px; align-items: baseline; }
  .map-lesson-title .cnt { font-weight: 400; font-size: 11px; color: #8794a7; }
  .mind ul.children { list-style: none; margin: 0 0 0 12px; padding-left: 20px; border-left: 1px solid #d8dee7; }
  .mind > ul.children { margin-left: 2px; }
  .mind ul.children > li { position: relative; padding: 3px 0; }
  .mind ul.children > li::before { content: ""; position: absolute; left: -20px; top: 16px; width: 16px; border-top: 1px solid #d8dee7; }
  .mind ul.children > li:last-child::after { content: ""; position: absolute; left: -21px; top: 16px; bottom: 0; border-left: 2px solid #fff; }
  .mind-node { display: inline-flex; align-items: center; gap: 7px; padding: 4px 10px; border: 1px solid #dde3ec; border-radius: 7px; background: #fff; }
  .mind-node.unit { background: #eef4fd; border-color: #c4d8f5; color: #174a86; font-weight: 600; }
  .mind-node.lesson { background: #f7f9fc; color: #33445c; font-weight: 600; }
  .mind-node.orphans { background: #fff8ec; border-color: #f0dcb8; color: #8a5b00; font-weight: 600; }
  .mind-toggle { cursor: pointer; user-select: none; display: inline-flex; align-items: center; gap: 7px; }
  .mind-toggle .tri { display: inline-block; width: 9px; color: #7b8796; font-size: 10px; transition: transform .12s ease; }
  .mind-toggle.collapsed .tri { transform: rotate(-90deg); }
  .mind-node .cnt { font-weight: normal; font-size: 12px; color: #667; }
  .mind-entity { display: inline-flex; align-items: center; gap: 8px; max-width: min(100%, 760px); padding: 3px 7px 3px 10px; border: 1px solid #e5e8ee; border-radius: 7px; background: #fff; transition: border-color .12s, box-shadow .12s; }
  .mind-entity:hover { border-color: #9dbce8; box-shadow: 0 1px 4px rgba(26, 102, 194, .14); }
  .mind-entity .mtext { font-weight: 500; }
  .mind-entity .mtype { font-size: 11px; color: #5b6b7f; background: #f1f3f6; border-radius: 10px; padding: 1px 7px; white-space: nowrap; }
  .mind-entity .mcode { font-size: 11px; color: #889; font-family: ui-monospace, Menlo, monospace; }
  .mind-entity .acts { display: flex; gap: 4px; opacity: 0; transition: opacity .12s; }
  .mind-entity:hover .acts, .mind-entity:focus-within .acts { opacity: 1; }
  .mind-entity .acts button { padding: 1px 7px; font-size: 11px; }
  .mind-entity.conflict { background: #fff1f0; border-color: #d93025; box-shadow: inset 3px 0 0 #d93025; }
  .mind-empty { color: #99a; font-size: 13px; padding: 8px 2px; }
  .mind-orphans { margin-top: 10px; }
  .lesson-graph { position: relative; background: #fbfcfe; }
  .mm-edges { position: absolute; left: 0; top: 0; overflow: visible; }
  .mm-edge { fill: none; stroke: #c3ccda; stroke-width: 1.5; }
  .mm-edge.outer { stroke: #d8c59b; stroke-dasharray: 5 4; }
  .mm-edge.hl { stroke: #1a66c2; stroke-width: 2.2; }
  .mm-elabel { font-size: 10.5px; fill: #7c8798; paint-order: stroke; stroke: #fbfcfe; stroke-width: 3.5px; }
  .mm-elabel.outer { fill: #a8843c; }
  .mm-elabel.clink { fill: #6f7d92; }
  .mm-clink { fill: none; stroke: #b9c6d8; stroke-width: 1.3; stroke-dasharray: 4 4; }
  .mm-clink.hl { stroke: #1a66c2; stroke-width: 2; stroke-dasharray: none; }
  .mm-node { position: absolute; box-sizing: border-box; padding: 4px 10px; background: #fff; border: 1px solid #cfd8e3; border-radius: 4px; box-shadow: 0 1px 2px rgba(20, 40, 80, .06); overflow: hidden; }
  .mm-node .mm-text { font-size: 13px; line-height: 18px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .mm-node .mm-tag { font-size: 11px; line-height: 15px; color: #8b97a8; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .mm-root { background: #2f6fd0; border-color: #2f6fd0; }
  .mm-root .mm-text { font-size: 15px; line-height: 21px; font-weight: 600; color: #fff; }
  .mm-root .mm-tag { color: rgba(255, 255, 255, .82); }
  .mm-branch { border-color: #9dbce8; cursor: pointer; padding-left: 16px; }
  .mm-branch .mm-text { font-weight: 500; }
  .mm-branch:hover { border-color: #1a66c2; z-index: 3; }
  .mm-branch .mm-count { color: #2f6fd0; }
  .mm-leaf { background: #f7f9fc; border-color: #d5dde8; cursor: pointer; }
  .mm-leaf:hover { border-color: #9dbce8; z-index: 3; }
  .mm-leaf.mm-outer { padding: 8px 10px; background: #fffdf6; border-color: #e4d3ac; border-style: dashed; }
  .mm-leaf.mm-outer .mm-text { color: #805818; font-weight: 600; }
  .mm-outer-badge { margin: 2px 0 3px; color: #a07837; font-size: 10px; line-height: 14px; }
  .mm-location { display: flex; gap: 4px; color: #846e49; font-size: 11px; line-height: 16px; }
  .mm-location-label { flex: none; color: #a18e70; }
  .mm-location-value { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .mm-location.lesson .mm-location-value { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; white-space: normal; overflow-wrap: anywhere; }
  .mm-toggle { position: absolute; left: 3px; top: 50%; transform: translateY(-50%); font-size: 9px; color: #7d90a8; }
  .mm-node .acts { position: absolute; right: 4px; top: 50%; transform: translateY(-50%); display: none; gap: 3px; padding-left: 6px; background: rgba(255, 255, 255, .96); }
  .mm-node:hover .acts, .mm-node:focus-within .acts { display: flex; }
  .mm-node .acts button { padding: 1px 6px; font-size: 11px; }
  .mm-node.hl { border-color: #1a66c2; box-shadow: 0 0 0 3px rgba(26, 102, 194, .16); }
  .mm-node.conflict { background: #fff1f0; border-color: #d93025; box-shadow: inset 3px 0 0 #d93025; }
  .focus-flash { animation: mindFlash 2.2s ease-out; box-shadow: 0 0 0 3px rgba(26, 102, 194, .28); border-color: #1a66c2 !important; }
  @keyframes mindFlash { 0%, 55% { background: #e4efff; } 100% { background: #fff; } }
  .overlay { position: fixed; inset: 0; background: rgba(20,25,35,.45); display: none; align-items: flex-start; justify-content: center; z-index: 100; overflow: hidden; padding: 24px 12px; }
  .overlay.open { display: flex; }
  .modal { background: #fff; border-radius: 10px; width: 760px; max-width: 96vw; padding: 20px 24px; min-height: min(560px, calc(100vh - 48px)); max-height: calc(100vh - 48px); overflow: auto; }
  .modal h2 { margin: 0 0 14px; font-size: 16px; }
  .field { margin-bottom: 12px; }
  .field label { display: block; font-weight: 600; margin-bottom: 4px; }
  .field input[type=text], .field textarea, .field select { width: 100%; padding: 7px 10px; border: 1px solid #c8ccd4; border-radius: 6px; font: inherit; }
  .field textarea { min-height: 70px; resize: vertical; }
  .field .readonly { background: #f5f6f8; color: #667; font-family: ui-monospace, Menlo, monospace; font-size: 12px; padding: 7px 10px; border-radius: 6px; word-break: break-all; }
  .field .hint { color: #999; font-size: 12px; margin-top: 3px; }
  .courses { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 6px; border: 1px solid #e2e4e8; border-radius: 6px; padding: 10px; max-height: 180px; overflow: auto; }
  .courses label { font-weight: normal; display: flex; gap: 6px; align-items: center; }
  .attr-row { display: flex; gap: 6px; margin-bottom: 6px; }
  .attr-row input { padding: 6px 8px; border: 1px solid #c8ccd4; border-radius: 6px; font: inherit; }
  .attr-row .k { width: 150px; }
  .attr-row .v { flex: 1; }
  .modal-btns { display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px; }
  .src-row { display: flex; gap: 6px; margin-bottom: 6px; }
  .src-row input { flex: 1; padding: 6px 8px; border: 1px solid #c8ccd4; border-radius: 6px; font: inherit; }
  .picker { position: relative; }
  .dir-toggle { background: #f4f7fb; border: 1px solid #dbe3ee; border-radius: 8px; padding: 10px 12px; }
  .dir-toggle .radio-label { display: inline-flex; align-items: center; gap: 5px; margin-right: 18px; font-weight: normal; cursor: pointer; }
  .dir-toggle .radio-label input { margin: 0; }
  .chips { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 6px; }
  .chips:empty { display: none; }
  .chip { display: inline-flex; align-items: center; gap: 6px; background: #e8f0fb; border: 1px solid #b8d0ee; color: #1a4d8f; border-radius: 14px; padding: 3px 6px 3px 11px; font-size: 13px; }
  .chip .code { color: #5a7db0; font-size: 11px; font-family: ui-monospace, Menlo, monospace; }
  .chip .x { cursor: pointer; border: none; background: #cddff4; color: #1a4d8f; border-radius: 50%; width: 18px; height: 18px; padding: 0; line-height: 1; font-size: 13px; }
  .chip .x:hover { background: #b02a2a; color: #fff; }
  .conflict-row td { background: #fff1f0; box-shadow: inset 3px 0 0 #d93025; }
  .picker-list { position: absolute; top: 100%; left: 0; right: 0; background: #fff; border: 1px solid #c8ccd4; border-radius: 6px; max-height: 220px; overflow: auto; z-index: 30; display: none; box-shadow: 0 4px 14px rgba(0,0,0,.12); }
  .picker-list.open { display: block; }
  .picker-item { padding: 7px 10px; cursor: pointer; border-bottom: 1px solid #f2f3f5; }
  .picker-item:hover { background: #eef3fb; }
  .picker-item .code { color: #667; font-size: 12px; }
  .drawer-mask { position: fixed; inset: 0; background: rgba(20,25,35,.45); display: none; z-index: 90; }
  .drawer-mask.open { display: block; }
  .drawer { position: fixed; top: 0; right: 0; height: 100%; width: 460px; max-width: 92vw; background: #fff; box-shadow: -4px 0 20px rgba(0,0,0,.18); z-index: 91; transform: translateX(100%); transition: transform .22s ease; display: flex; flex-direction: column; }
  .drawer.open { transform: translateX(0); }
  .drawer-head { padding: 16px 20px; border-bottom: 1px solid #eef0f3; }
  .drawer-head h2 { margin: 0 0 4px; font-size: 16px; }
  .drawer-head .sub { color: #778; font-size: 12px; font-family: ui-monospace, Menlo, monospace; }
  .drawer-head .close { position: absolute; top: 14px; right: 16px; padding: 4px 10px; }
  .drawer-body { flex: 1; overflow: auto; padding: 14px 20px; }
  .drawer-graph { background: #f9fafb; border: 1px solid #e6e8ec; border-radius: 8px; margin-bottom: 16px; padding: 10px; }
  .drawer-graph svg { display: block; margin: 0 auto; }
  .drawer-body h3 { font-size: 13px; color: #556; margin: 16px 0 8px; border-bottom: 1px solid #f0f1f4; padding-bottom: 4px; }
  .drawer-body h3:first-child { margin-top: 0; }
  .rel-item { border: 1px solid #e6e8ec; border-radius: 8px; padding: 9px 11px; margin-bottom: 8px; }
  .rel-item .line { font-size: 13px; line-height: 1.5; }
  .rel-item .arrow { color: #2a6dd0; font-weight: 600; }
  .rel-item .peer-code { color: #889; font-size: 11px; font-family: ui-monospace, Menlo, monospace; }
  .rel-item .btns { margin-top: 7px; display: flex; gap: 6px; }
  .rel-item .btns button { padding: 2px 10px; font-size: 12px; }
  .drawer-empty { color: #999; font-size: 13px; padding: 4px 0; }
  .drawer-foot { padding: 14px 20px; border-top: 1px solid #eef0f3; }
  .ego-wrap { background: #f9fafb; border: 1px solid #e6e8ec; border-radius: 8px; margin-bottom: 16px; padding: 10px; position: relative; }
  .ego-ctrls { position: absolute; top: 8px; right: 8px; display: flex; flex-direction: column; gap: 4px; z-index: 2; }
  .ego-ctrls .ego-zoom { width: 26px; height: 26px; padding: 0; font-size: 15px; line-height: 1; border: 1px solid #cbd5e0; background: #fff; border-radius: 5px; cursor: pointer; color: #445; }
  .ego-ctrls .ego-zoom:hover { background: #eef2f7; border-color: #2a6dd0; }
  .ego-svg { display: block; margin: 0 auto; max-width: 100%; height: auto; cursor: grab; touch-action: none; }
  .ego-svg.grabbing { cursor: grabbing; }
  .ego-center { fill: #f8f9fa; stroke: #2c3e50; stroke-width: 2; }
  .ego-clabel { text-anchor: middle; dominant-baseline: middle; font-size: 12px; font-weight: 600; fill: #2c3e50; pointer-events: none; }
  .ego-peer { fill: #fff; stroke: #cbd5e0; stroke-width: 1.5; cursor: pointer; transition: all .15s; }
  .ego-peer:hover { stroke-width: 2.5; }
  .ego-out { stroke: #2a6dd0; stroke-width: 1.5; }
  .ego-out-fill { fill: #e3f2fd; stroke: #2a6dd0; }
  .ego-in { stroke: #c76a1f; stroke-width: 1.5; }
  .ego-in-fill { fill: #fff3e0; stroke: #c76a1f; }
  .ego-plabel { text-anchor: middle; dominant-baseline: middle; font-size: 10px; fill: #556; pointer-events: none; }
  .ego-elabel { text-anchor: middle; dominant-baseline: text-after-edge; font-size: 10px; fill: #778; pointer-events: none; }
  .ego-legend { font-size: 11px; fill: #667; }
  .ego-out-t { fill: #2a6dd0; }
  .ego-in-t { fill: #c76a1f; }
  .ego-hidden { text-anchor: end; font-size: 11px; fill: #889; }
  .ego-empty { text-anchor: middle; dominant-baseline: middle; font-size: 12px; fill: #999; }
  .ego-tip { font-size: 11px; color: #889; text-align: center; margin-top: 8px; }
  #toast { position: fixed; left: 50%; transform: translateX(-50%); bottom: 26px; padding: 10px 20px; border-radius: 8px; display: none; z-index: 200; max-width: 80vw; box-shadow: 0 4px 14px rgba(0,0,0,.2); white-space: pre-wrap; }
  #toast.ok { display: block; background: #1d8a3e; color: #fff; }
  #toast.err { display: block; background: #b02a2a; color: #fff; }
  @media (max-width: 1100px) {
    .toolbar { gap: 6px; }
    .editor-commands { flex: 1 0 100%; justify-content: flex-end; }
    .map-side { flex-basis: 220px; }
  }
  @media (max-width: 600px) {
    .toolbar { padding: 6px 8px; }
    .toolbar input[type=search] { flex: 1; width: 0; min-width: 120px; }
    .toolbar select { flex: 1; max-width: none; width: 0; }
    .map-tools { margin-left: auto; }
    .editor-commands { flex-wrap: wrap; gap: 4px; }
    .editor-commands button { padding: 5px 8px; font-size: 12px; }
    #saveState { flex: 1 0 100%; text-align: right; font-size: 11px; }
    .map-side { flex-basis: 160px; }
    .dir-unit-head .cnt { display: none; }
    .statusbar .map-hint, #savedAt { display: none; }
    .statusbar { padding: 4px 8px; gap: 8px; }
  }
</style>
</head>
<body>
<header>
  <h1>图谱数据编辑器</h1>
</header>
<div id="lockBanner" class="lock-banner" hidden></div>

<main>
  <div class="panel" id="panelEntity">
    <div class="toolbar">
      <div class="seg" id="viewSwitch">
        <button type="button" data-view="map">导图</button>
        <button type="button" data-view="table">表格</button>
      </div>
      <input type="search" id="entitySearch" aria-label="搜索知识点" placeholder="搜索名称、code、类型…">
      <select id="entityTypeFilter" aria-label="按类型筛选"><option value="">全部类型</option></select>
      <select id="entityCourseFilter" aria-label="按课程筛选"><option value="">全部课程</option></select>
      <div class="map-tools" id="mapTools">
        <button type="button" id="mapOuterToggle" aria-controls="mindMap" aria-pressed="true" title="显示或隐藏跨课时的外部关联节点">隐藏外部</button>
      </div>
      <div class="editor-commands">
        <span id="saveState" class="clean">✓ 无未保存修改</span>
        <button type="button" id="focusModeBtn" aria-pressed="false" title="隐藏书籍版本栏和底部状态栏；Esc 退出">专注模式</button>
        <button id="reloadBtn" title="放弃未保存修改并重新加载（会再次确认）">重新加载</button>
        <button id="addEntityBtn">＋ 新增实体</button>
        <button id="saveBtn" class="primary">保存为新版本</button>
      </div>
    </div>
    <div id="tableView">
      <table>
        <thead><tr><th class="sortable" data-sort="code" style="width:190px">code<span class="sarrow"></span></th><th class="sortable" data-sort="text">名称<span class="sarrow"></span></th><th class="sortable" data-sort="label">类型<span class="sarrow"></span></th><th>描述预览</th><th class="sortable" data-sort="course">课程位置<span class="sarrow"></span></th><th>操作</th></tr></thead>
        <tbody id="entityRows"></tbody>
      </table>
      <div class="pager" id="entityPager"></div>
    </div>
    <div id="mapView" hidden>
      <div class="map-split">
        <aside class="map-side" id="mapSide"></aside>
        <section class="map-canvas"><div class="mind" id="mindMap"></div></section>
      </div>
    </div>
  </div>
</main>
<footer class="statusbar">
  <div class="stats">
    <span>实体 <b id="statEntities">0</b></span>
    <span>关系 <b id="statRelations">0</b></span>
  </div>
  <span class="count" id="entityCount" hidden></span>
  <span class="count" id="mapCount"></span>
  <span class="map-hint">选择课时查看子图谱 · 虚线节点表示跨课时关联</span>
  <div class="spacer"></div>
  <span id="savedAt"></span>
  <span id="versionInfo" class="version-tag"></span>
</footer>

<!-- 实体弹窗 -->
<div class="overlay" id="entityOverlay">
  <div class="modal">
    <h2 id="entityModalTitle">新增实体</h2>
    <div class="field"><label>名称（必填）</label><input type="text" id="fText"></div>
    <div class="field"><label>规范化名称</label><input type="text" id="fNorm" placeholder="留空则与名称相同"><div class="hint">通常与名称一致；如设置了不同的规范化名称，改名时将不会被自动同步。</div></div>
    <div class="field"><label>类型（可选择或输入新类型）</label><div class="picker"><input type="text" id="fLabel" autocomplete="off" placeholder="点击选择或输入新类型"><div class="picker-list" id="fLabelList"></div></div></div>
    <div class="field"><label>描述</label><textarea id="fDesc"></textarea></div>
    <div class="field"><label>所属课程（至少选择一个，可多选）</label><div class="courses" id="fCourses"></div></div>
    <div class="field"><label>data-hash（只读）</label><div class="readonly" id="fDataHash">（无）</div></div>
    <div class="field"><label>内容属性（开放键值对）</label><div id="fAttrs"></div><button type="button" id="addAttrBtn">＋ 添加属性</button></div>
    <div class="field"><label>ID / code（只读，系统自动生成）</label><div class="readonly" id="fIds">ID: 保存时自动生成；code: 保存时自动重算</div></div>
    <div class="modal-btns">
      <button id="entityCancel">取消</button>
      <button id="entitySave" class="primary">保存实体</button>
    </div>
  </div>
</div>

<!-- 关系弹窗 -->
<div class="overlay" id="relationOverlay">
  <div class="modal">
    <h2 id="relationModalTitle">新增关系</h2>
    <div class="field dir-toggle" id="dirToggleField" style="display:none">
      <label>方向选择</label>
      <label class="radio-label"><input type="radio" name="relDir" value="out" checked> 从本节点出发（本节点 → 终点）</label>
      <label class="radio-label"><input type="radio" name="relDir" value="in"> 指向本节点（起点 → 本节点）</label>
    </div>
    <div class="field"><label id="lblSource">起点知识点（必选）</label><div class="picker"><div id="fSourceChips" class="chips"></div><input type="text" id="fSource" placeholder="点击选择起点知识点" autocomplete="off"><div class="picker-list" id="fSourceList"></div></div></div>
    <div class="field"><label id="lblTarget">终点知识点（必选）</label><div class="picker"><div id="fTargetChips" class="chips"></div><input type="text" id="fTarget" placeholder="点击选择终点知识点" autocomplete="off"><div class="picker-list" id="fTargetList"></div></div></div>
    <div class="field"><label>关系类型（必填，可选择或输入新类型）</label><div class="picker"><input type="text" id="fRelLabel" autocomplete="off" placeholder="点击选择或输入新类型"><div class="picker-list" id="fRelLabelList"></div></div></div>
    <div class="field"><label>来源（markdown 文件路径，可逐条增删，可为空）</label><div id="fSources"></div><button type="button" id="addSourceBtn">＋ 添加来源</button></div>
    <div class="modal-btns">
      <button id="relationCancel">取消</button>
      <button id="relationSave" class="primary">保存关系</button>
    </div>
  </div>
</div>

<!-- 关系抽屉 -->
<div class="drawer-mask" id="relDrawerMask"></div>
<aside class="drawer" id="relDrawer">
  <div class="drawer-head">
    <h2 id="relDrawerTitle">节点关系</h2>
    <div class="sub" id="relDrawerSub"></div>
    <button class="close" id="relDrawerClose">关闭</button>
  </div>
  <div class="drawer-body" id="relDrawerBody"></div>
  <div class="drawer-foot">
    <button class="primary" id="relDrawerAdd">＋ 从此节点新增关系</button>
  </div>
</aside>

<div id="toast"></div>

<script>
"use strict";
/* ---------------- 运行上下文（宿主页面可通过 URL 参数覆盖） ---------------- */
// api     : 接口基地址。默认 /api/graph（配合本目录的 editor_server.py 单独运行）
//            被项目页面嵌入时由宿主传入 /graph-editor-api/graph
// bookId  : 书籍 ID（版本模式下必填）
// version : 当前打开的版本，current 表示 graph.json
const CTX = new URLSearchParams(location.search);
const API_BASE = CTX.get("api") || "/api/graph";
const BOOK_ID = window.__TEXTBOOK_BOOK_ID__ || CTX.get("bookId") || "";
const EMBEDDED = window.parent !== window;
document.body.classList.toggle("embedded", EMBEDDED);
let focusMode = false;
const VERSION_MODE = API_BASE !== "/api/graph";
// 编辑锁挂在 /graph-editor-api/lock 上(与 /graph 同源)
const API_ROOT = API_BASE.replace(/\/graph$/, "");
let CURRENT_VERSION = CTX.get("version") || "current";

function apiUrl() {
  if (!BOOK_ID) return API_BASE;
  const params = new URLSearchParams();
  params.set("bookId", BOOK_ID);
  params.set("version", CURRENT_VERSION);
  return API_BASE + "?" + params.toString();
}
function notifyHost(type, detail) {
  if (!EMBEDDED) return;
  try {
    // 只发给同源父页面，不使用通配 origin
    window.parent.postMessage(Object.assign({ type: "graph-editor:" + type }, detail || {}), location.origin);
  } catch (_) { /* 忽略跨域异常 */ }
}
function versionText() {
  return CURRENT_VERSION === "current" ? "graph.json（当前）" : CURRENT_VERSION;
}
function renderVersionInfo() {
  const el = $("versionInfo");
  if (!el) return;
  el.textContent = state.opsMode ? "数据库协同 · v" + state.docVersion : (BOOK_ID ? "版本：" + versionText() : "");
  el.title = el.textContent;
}
function syncVersionInUrl() {
  if (!BOOK_ID) return;
  try {
    const params = new URLSearchParams(location.search);
    params.set("version", CURRENT_VERSION);
    history.replaceState(null, "", location.pathname + "?" + params.toString() + location.hash);
  } catch (_) { /* file:// 等场景忽略 */ }
}

/* ---------------- 状态 ---------------- */
// baseline：加载/上次保存成功时的快照（含 _rev），保存时和 graph 对比生成变更集
// opsMode：服务端启用了行级存储时会返回 capabilities.ops，此时不再整份提交
let state = {
  graph: null,
  baseline: null,
  fingerprint: "",
  docVersion: 0,
  opsMode: false,
  conflicts: new Set(),
  dirty: false,
  savedAt: null,
  catalog: null,   // 书 → 单元 → 课时名称，导图视图用来分层显示
};
let saving = false;
let editingEntityId = null;   // null = 新增
let editingRelationId = null;
const PAGE_SIZE = 50;
let entityPage = 0;
let entitySort = { key: null, dir: 1 };  // 实体表排序：key=code/text/label/course，dir=1 升序 / -1 降序
let normSync = true;          // 规范化名称是否跟随名称自动同步
let entityLabelOpts = [];     // 实体类型下拉选项
let relationLabelOpts = [];   // 关系类型下拉选项
const MANAGED_ATTRS = ["textbookId", "unitId", "lessonId"]; // 由所属课程控件维护
const LOCATION_FILTER = new Set(MANAGED_ATTRS.concat(["data-hash"]));

function $(id) { return document.getElementById(id); }
function esc(s) {
  return String(s == null ? "" : s).replace(/[&<>"']/g, c =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}
function toast(msg, ok) {
  const t = $("toast");
  t.textContent = msg;
  t.className = ok ? "ok" : "err";
  clearTimeout(t._timer);
  t._timer = setTimeout(() => { t.className = ""; }, ok ? 4000 : 12000);
}
function markDirty() {
  state.dirty = true;
  $("saveState").textContent = "● 有未保存修改";
  $("saveState").className = "dirty";
  $("saveState").id = "saveState";
  notifyHost("dirty", { dirty: true });
}
function markClean(msg) {
  state.dirty = false;
  $("saveState").textContent = "✓ 无未保存修改";
  $("saveState").className = "clean";
  $("saveState").id = "saveState";
  $("savedAt").textContent = msg || ($("savedAt").textContent || "");
  notifyHost("dirty", { dirty: false });
}

/* ---------------- 课程选项（动态提取） ---------------- */
let courses = []; // {chapter_no, section_no, textbook_id, unit_id, lesson_id, title}
function buildCourses() {
  const map = new Map();
  for (const e of state.graph.entities) {
    for (const lc of (e.location_codes || [])) {
      const key = [lc.chapter_no, lc.section_no, lc.textbook_id, lc.unit_id, lc.lesson_id].join("|");
      if (!map.has(key)) map.set(key, {
        chapter_no: lc.chapter_no, section_no: lc.section_no,
        textbook_id: String(lc.textbook_id), unit_id: String(lc.unit_id), lesson_id: String(lc.lesson_id),
        title: e.text
      });
    }
  }
  courses = [...map.values()].sort((a, b) =>
    (a.chapter_no - b.chapter_no) || (a.section_no - b.section_no));
}
function courseName(c) {
  return "第" + c.chapter_no + "章 第" + c.section_no + "节 · " + (c.title || ("章节 " + c.chapter_no + "-" + c.section_no));
}

/* ---------------- 实体位置 → attributes ---------------- */
function entitySelectedCourses(entity) {
  const attrs = entity.attributes || [];
  const units = attrs.filter(a => a.label === "unitId").map(a => a.text);
  const lessons = attrs.filter(a => a.label === "lessonId").map(a => a.text);
  const selected = new Set();
  if (units.length === lessons.length) {
    units.forEach((u, i) => selected.add(u + "|" + lessons[i]));
  } else if (units.length === 1) {
    lessons.forEach(l => selected.add(units[0] + "|" + l));
  } else if (lessons.length === 1) {
    units.forEach(u => selected.add(u + "|" + lessons[0]));
  }
  return courses.filter(c => selected.has(c.unit_id + "|" + c.lesson_id));
}
function applyCoursesToAttributes(entity, selected) {
  const rest = (entity.attributes || []).filter(a => !MANAGED_ATTRS.includes(a.label));
  const attrs = rest.slice();
  if (selected.length) {
    const tids = [...new Set(selected.map(c => c.textbook_id))];
    for (const tid of tids) attrs.push({ text: tid, label: "textbookId" });
    for (const c of selected) attrs.push({ text: c.unit_id, label: "unitId" });
    for (const c of selected) attrs.push({ text: c.lesson_id, label: "lessonId" });
  }
  entity.attributes = attrs;
}

/* ---------------- 渲染 ---------------- */
function entityById(id) { return state.graph.entities.find(e => e.id === id); }
function codeOf(id) { const e = entityById(id); return e ? (e.code || "") : "（未知实体）"; }

function renderAll() {
  buildCourses();
  $("statEntities").textContent = state.graph.entities.length;
  $("statRelations").textContent = state.graph.relations.length;
  renderLabelOptions();
  renderEntities();
  renderMindMap();
  if (drawerEntityId) renderRelDrawer();
}
function renderLabelOptions() {
  const labels = [...new Set(state.graph.entities.map(e => e.label).filter(Boolean))].sort();
  const rlabels = [...new Set(state.graph.relations.map(r => r.label).filter(Boolean))].sort();
  entityLabelOpts = labels;
  relationLabelOpts = rlabels;
  fillSelect($("entityTypeFilter"), labels, "全部类型");
  fillCourseFilter();
}
function fillCourseFilter() {
  const sel = $("entityCourseFilter");
  if (!sel) return;
  const current = sel.value;
  const opts = courses.map(c => {
    const key = c.chapter_no + "|" + c.section_no;
    return '<option value="' + esc(key) + '">' + esc(courseName(c)) + "</option>";
  }).join("");
  sel.innerHTML = '<option value="">全部课程位置</option>' + opts;
  const keys = courses.map(c => c.chapter_no + "|" + c.section_no);
  sel.value = keys.includes(current) ? current : "";
}
function fillSelect(sel, values, allText) {
  const current = sel.value;
  sel.innerHTML = '<option value="">' + esc(allText) + "</option>" +
    values.map(v => '<option value="' + esc(v) + '">' + esc(v) + "</option>").join("");
  sel.value = values.includes(current) ? current : "";
}
function locText(e) {
  return (e.location_codes || []).map(lc => "第" + lc.chapter_no + "章·第" + lc.section_no + "节").join("、") || "（未设置）";
}
function filteredEntities() {
  const q = $("entitySearch").value.trim().toLowerCase();
  const type = $("entityTypeFilter").value;
  const course = $("entityCourseFilter") ? $("entityCourseFilter").value : "";
  return state.graph.entities.filter(e => {
    if (type && e.label !== type) return false;
    if (course) {
      const hit = (e.location_codes || []).some(lc => lc.chapter_no + "|" + lc.section_no === course);
      if (!hit) return false;
    }
    if (!q) return true;
    const desc = (e.attributes || []).filter(a => !LOCATION_FILTER.has(a.label))
      .map(a => a.label + ":" + a.text).join(" ");
    return (e.text || "").toLowerCase().includes(q) || (e.code || "").toLowerCase().includes(q)
      || (e.label || "").toLowerCase().includes(q) || (e.description || "").toLowerCase().includes(q)
      || desc.toLowerCase().includes(q);
  });
}
function paginate(total, page) {
  const pages = Math.max(1, Math.ceil(total / PAGE_SIZE));
  if (page >= pages) page = pages - 1;
  return { page, pages };
}
function renderPager(el, total, pages, page, onChange) {
  el.innerHTML = "";
  if (pages <= 1) { el.innerHTML = '<span class="count">共 ' + total + " 条</span>"; return; }
  const mk = (label, target, disabled) => {
    const b = document.createElement("button");
    b.textContent = label; b.disabled = disabled;
    b.onclick = () => onChange(target);
    return b;
  };
  el.appendChild(mk("‹ 上一页", page - 1, page === 0));
  el.appendChild(mk("下一页 ›", page + 1, page >= pages - 1));
  const span = document.createElement("span");
  span.className = "count";
  span.textContent = "第 " + (page + 1) + " / " + pages + " 页，共 " + total + " 条";
  el.appendChild(span);
}
function renderEntities() {
  const all = filteredEntities();
  sortEntities(all);
  const { page, pages } = paginate(all.length, entityPage);
  entityPage = page;
  $("entityCount").textContent = "匹配 " + all.length + " 条";
  const slice = all.slice(page * PAGE_SIZE, page * PAGE_SIZE + PAGE_SIZE);
  const relCount = {};
  for (const r of state.graph.relations) {
    if (r.source_id) relCount[r.source_id] = (relCount[r.source_id] || 0) + 1;
    if (r.target_id) relCount[r.target_id] = (relCount[r.target_id] || 0) + 1;
  }
  $("entityRows").innerHTML = slice.map(e => {
    const desc = (e.description || "").slice(0, 40) + ((e.description || "").length > 40 ? "…" : "");
    const n = relCount[e.id] || 0;
    const conflict = state.conflicts && state.conflicts.has(e.id);
    return '<tr' + (conflict ? ' class="conflict-row" title="这条内容已被其他老师修改，需要重新加载后重做"' : "") + ">" +
      '<td><span class="code">' + esc(e.code || "—") + "</span></td>" +
      "<td>" + esc(e.text) + "</td>" +
      "<td>" + esc(e.label) + "</td>" +
      '<td><span class="desc">' + esc(desc) + "</span></td>" +
      "<td>" + esc(locText(e)) + "</td>" +
      '<td class="rowbtns"><button data-act="edit" data-id="' + e.id + '">编辑</button>' +
      '<button data-act="rels" data-id="' + e.id + '">关系(' + n + ')</button>' +
      '<button data-act="del" data-id="' + e.id + '" class="danger">删除</button></td></tr>';
  }).join("");
  renderPager($("entityPager"), all.length, pages, page, p => { entityPage = p; renderEntities(); });
  updateSortArrows();
}
function courseSortKey(e) {
  const lc = (e.location_codes || [])[0];
  if (!lc) return "￿"; // 无课程位置排最后
  return String(lc.chapter_no).padStart(4, "0") + "|" + String(lc.section_no).padStart(4, "0") + "|" + String(lc.knowledge_no || 0).padStart(4, "0");
}
function sortEntities(arr) {
  const k = entitySort.key;
  if (!k) return;
  const dir = entitySort.dir;
  arr.sort((a, b) => {
    let va, vb;
    if (k === "course") { va = courseSortKey(a); vb = courseSortKey(b); }
    else { va = (a[k] || "").toString(); vb = (b[k] || "").toString(); }
    return va.localeCompare(vb, "zh-Hans-CN", { numeric: true }) * dir;
  });
}
function updateSortArrows() {
  document.querySelectorAll("th.sortable").forEach(th => {
    const arrow = th.querySelector(".sarrow");
    if (!arrow) return;
    if (th.dataset.sort === entitySort.key) arrow.textContent = entitySort.dir === 1 ? " ▲" : " ▼";
    else arrow.textContent = "";
  });
}
/* ---------------- 导图视图（书 → 单元 → 课时 → 知识点） ---------------- */
// 单元默认展开、课时默认收起；筛选时全部临时展开，保证命中项可见。
let viewMode = "map";
try { if (localStorage.getItem("graphEditorView") === "table") viewMode = "table"; } catch (_) { /* 隐私模式 */ }
const closedUnits = new Set();
let selectedLessonKey = "";
try { selectedLessonKey = localStorage.getItem("graphEditorLesson") || ""; } catch (_) { /* 隐私模式 */ }
let showOuterNodes = true;    // 外部关联节点显示开关，专注编辑课时内部时可关闭
let catalogUnitOrder = [];
let catalogUnits = new Map();

function buildCatalogIndex() {
  catalogUnitOrder = [];
  catalogUnits = new Map();
  const units = (state.catalog && state.catalog.units) || [];
  for (const u of units) {
    const id = String((u && u.unitId) || "");
    if (!id || catalogUnits.has(id)) continue;
    const entry = { title: String((u && u.title) || ""), lessonOrder: [], lessons: new Map() };
    catalogUnits.set(id, entry);
    catalogUnitOrder.push(id);
    for (const l of (u.lessons || [])) {
      const lid = String((l && l.lessonId) || "");
      if (!lid || entry.lessons.has(lid)) continue;
      entry.lessons.set(lid, { title: String((l && l.title) || "") });
      entry.lessonOrder.push(lid);
    }
  }
  rebuildHiddenEntities();
}

/**
 * 书级容器实体（教材 / 单元 / 章节）只描述目录层级，不是课时里的知识点。
 * 它们带多个 lessonId，会在每个课时里重复出现，导图里一律隐藏（表格视图仍可见/可编辑）。
 */
const hiddenMapEntityIds = new Set();
const CONTAINER_LABELS = new Set(["教材", "单元", "章节", "书本", "书籍", "图书", "课程", "教科书"]);
function rebuildHiddenEntities() {
  hiddenMapEntityIds.clear();
  const names = new Set();
  const bookName = String((state.catalog && state.catalog.bookName) || "").trim();
  if (bookName) names.add(bookName);
  for (const e of ((state.graph && state.graph.entities) || [])) {
    const label = String(e.label || "").trim();
    const text = String(e.text || "").trim();
    if (CONTAINER_LABELS.has(label) || /^(book|textbook|unit|chapter|catalog)$/i.test(label)) {
      hiddenMapEntityIds.add(e.id);
      continue;
    }
    // 名称与书名/单元名相同、且横跨多个课时的实体，才是目录容器（同名知识点本身只有 1 个课时）
    if (!text || !names.has(text)) continue;
    const lessonIds = new Set((e.attributes || []).filter(a => a.label === "lessonId").map(a => String(a.text)));
    if (lessonIds.size >= 2) hiddenMapEntityIds.add(e.id);
  }
}

/** 课时取自 attributes；所属单元优先按目录核对，避免多 unitId/lessonId 数组错配。 */
function entityLessonPairs(entity) {
  const attrs = entity.attributes || [];
  const units = attrs.filter(a => a.label === "unitId").map(a => String(a.text));
  const lessons = attrs.filter(a => a.label === "lessonId").map(a => String(a.text));
  const pairs = [];
  if (units.length && lessons.length) {
    if (units.length === lessons.length) units.forEach((u, i) => pairs.push([u, lessons[i]]));
    else if (units.length === 1) lessons.forEach(l => pairs.push([units[0], l]));
    else if (lessons.length === 1) units.forEach(u => pairs.push([u, lessons[0]]));
    else { const n = Math.min(units.length, lessons.length); for (let i = 0; i < n; i++) pairs.push([units[i], lessons[i]]); }
  } else {
    for (const lc of (entity.location_codes || [])) {
      if (lc.unit_id && lc.lesson_id) pairs.push([String(lc.unit_id), String(lc.lesson_id)]);
    }
  }
  // 教材中存在跨单元实体，unitId 和 lessonId 并不总是等长/对应顺序。
  const catalogParents = new Map();
  for (const [uid, unit] of catalogUnits) for (const lid of unit.lessonOrder) {
    if (!catalogParents.has(lid)) catalogParents.set(lid, []);
    catalogParents.get(lid).push(uid);
  }
  const resolved = [];
  for (const lid of new Set([...lessons, ...pairs.map(([, l]) => l)])) {
    const parents = catalogParents.get(lid);
    if (parents && parents.length === 1) resolved.push([parents[0], lid]);
    else resolved.push(...pairs.filter(([, l]) => l === lid));
  }
  const seen = new Set();
  return resolved.filter(([u, l]) => {
    const key = u + "|" + l;
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

function courseLabelMap() {
  const map = new Map();
  for (const c of courses) {
    const key = c.unit_id + "|" + c.lesson_id;
    if (!map.has(key)) map.set(key, "第" + c.chapter_no + "章 第" + c.section_no + "节");
  }
  return map;
}

function unitTitle(u) {
  if (u.title) return u.title;
  const known = catalogUnits.get(u.id);
  if (known && known.title) return known.title;
  return "单元 " + u.id.slice(-6);
}
function lessonTitle(unitId, lessonId, title, labels) {
  if (title) return title;
  const fromCatalog = catalogUnits.get(unitId);
  const known = fromCatalog && fromCatalog.lessons.get(lessonId);
  if (known && known.title) return known.title;
  return labels.get(unitId + "|" + lessonId) || ("课时 " + lessonId.slice(-6));
}
function filteringActive() {
  return Boolean(
    $("entitySearch").value.trim() ||
    $("entityTypeFilter").value ||
    ($("entityCourseFilter") && $("entityCourseFilter").value)
  );
}

function buildMapTree(list) {
  const units = [];
  const unitMap = new Map();
  const ensureUnit = (unitId, title) => {
    let u = unitMap.get(unitId);
    if (!u) {
      u = { id: unitId, title: title || "", lessons: new Map(), lessonOrder: [] };
      unitMap.set(unitId, u);
      units.push(u);
    } else if (!u.title && title) {
      u.title = title;
    }
    return u;
  };
  const ensureLesson = (unit, lessonId, title) => {
    let l = unit.lessons.get(lessonId);
    if (!l) {
      l = { id: lessonId, title: title || "", entities: [] };
      unit.lessons.set(lessonId, l);
      unit.lessonOrder.push(l);
    } else if (!l.title && title) {
      l.title = title;
    }
    return l;
  };
  // 先按目录顺序铺出空骨架，再把实体往课时里挂
  for (const id of catalogUnitOrder) {
    const cu = catalogUnits.get(id);
    const u = ensureUnit(id, cu.title);
    for (const lid of cu.lessonOrder) ensureLesson(u, lid, cu.lessons.get(lid).title);
  }
  const orphans = [];
  for (const e of list) {
    if (hiddenMapEntityIds.has(e.id)) continue;
    const pairs = entityLessonPairs(e);
    if (!pairs.length) { orphans.push(e); continue; }
    for (const [unitId, lessonId] of pairs) ensureLesson(ensureUnit(unitId, ""), lessonId, "").entities.push(e);
  }
  const byCode = (a, b) => String(a.code || "￿").localeCompare(String(b.code || ""), "zh", { numeric: true });
  for (const u of units) {
    for (const l of u.lessonOrder) l.entities.sort(byCode);
  }
  orphans.sort(byCode);
  return { units, orphans };
}

function relCountOf(id) {
  let n = 0;
  for (const r of state.graph.relations) {
    if (r.source_id === id) n++;
    if (r.target_id === id) n++;
  }
  return n;
}
function entityNodeHtml(e) {
  const conflict = state.conflicts && state.conflicts.has(e.id);
  return '<li><div class="mind-entity' + (conflict ? " conflict" : "") + '" data-id="' + esc(e.id) + '"' +
    (conflict ? ' title="这条内容已被其他老师修改，需要重新加载后重做"' : "") + ">" +
    '<span class="mtext">' + esc(e.text) + "</span>" +
    '<span class="mtype">' + esc(e.label || "未分类") + "</span>" +
    '<span class="mcode">' + esc(e.code || "保存后生成 code") + "</span>" +
    '<span class="acts">' +
    '<button data-act="edit" data-id="' + esc(e.id) + '">编辑</button>' +
    '<button data-act="rels" data-id="' + esc(e.id) + '">关系(' + relCountOf(e.id) + ")</button>" +
    '<button data-act="del" data-id="' + esc(e.id) + '" class="danger">删除</button>' +
    "</span></div></li>";
}

/* ---- 课时关系导图：课时 → 知识点 → 关联知识点（经典思维导图布局） ---- */
const collapsedMindBranches = new Set();   // unitId|lessonId|entityId

function nodeWidth(text, perChar, min, max) {
  return Math.round(Math.max(min, Math.min(max, String(text || "").length * perChar + 26)));
}
function round1(n) { return Math.round(n * 10) / 10; }

function externalLocations(e, labels) {
  const locations = entityLessonPairs(e).map(([unitId, lessonId]) => ({
    unitId, lessonId,
    unit: unitTitle({ id: unitId }),
    lesson: lessonTitle(unitId, lessonId, "", labels),
  }));
  const first = locations[0] || { unit: "未归属单元", lesson: "未归属课时" };
  return {
    unit: first.unit, lesson: first.lesson, count: locations.length,
    tooltip: [e.text, "外部知识点", ...locations.map(l => "单元：" + l.unit + " / 课时：" + l.lesson),
      locations.length ? "点击跳转到第一个所属课时" : "未设置单元 / 课时，点击查看未归属实体"].join("\n"),
  };
}

/** 课时内实体 → 邻居 → 关系标签与方向（1 = 实体是关系起点）。 */
function lessonRelationIndex(lessonEntities) {
  const idx = new Map();
  for (const e of lessonEntities) idx.set(e.id, new Map());
  for (const r of state.graph.relations) {
    if (!r || r.source_id === r.target_id) continue;
    if (hiddenMapEntityIds.has(r.source_id) || hiddenMapEntityIds.has(r.target_id)) continue;
    const record = (fromId, toId, dir) => {
      const m = idx.get(fromId);
      if (!m) return;
      let entry = m.get(toId);
      if (!entry) { entry = { labels: new Set(), dirs: new Set() }; m.set(toId, entry); }
      entry.dirs.add(dir);
      if (r.label) entry.labels.add(r.label);
    };
    record(r.source_id, r.target_id, 1);
    record(r.target_id, r.source_id, -1);
  }
  return idx;
}

function countLessonRelations(lessonEntities) {
  const ids = new Set(lessonEntities.map(e => e.id));
  let n = 0;
  for (const r of state.graph.relations) {
    if (!r || r.source_id === r.target_id) continue;
    if (hiddenMapEntityIds.has(r.source_id) || hiddenMapEntityIds.has(r.target_id)) continue;
    if (ids.has(r.source_id) || ids.has(r.target_id)) n++;
  }
  return n;
}

/** 课时内层级：包含/属于 作为父子关系，其余关系画成带箭头的交叉连线。 */
function buildLessonMindTree(unit, lesson, labels, mindKey) {
  const idx = lessonRelationIndex(lesson.entities);
  const root = {
    kind: "root", id: "root",
    text: lessonTitle(unit.id, lesson.id, lesson.title, labels),
    meta: lesson.entities.length + " 个知识点 · " + countLessonRelations(lesson.entities) + " 条关系",
  };
  root.children = [];
  const nodeOf = new Map();
  for (const e of lesson.entities) {
    nodeOf.set(e.id, {
      kind: "branch", id: e.id, text: e.text,
      meta: e.label || "未分类", key: mindKey + "|" + e.id,
      kids: [], children: [], hierKids: [], outerKids: [],
    });
  }

  // 1) 包含 / 属于 → 父子层级；多父或成环的降级为交叉连线
  const parentOf = new Map();
  const used = new Set();
  const isAncestor = (startId, targetId) => {
    let cur = startId, guard = 0;
    while (cur && guard++ < 500) {
      if (cur === targetId) return true;
      const info = parentOf.get(cur);
      cur = info ? info.p : null;
    }
    return false;
  };
  for (const r of state.graph.relations) {
    if (!r || r.source_id === r.target_id) continue;
    let p = null, c = null;
    if (r.label === "包含") { p = r.source_id; c = r.target_id; }
    else if (r.label === "属于") { p = r.target_id; c = r.source_id; }
    if (!p || !nodeOf.has(p) || !nodeOf.has(c)) continue;
    if (parentOf.has(c) || isAncestor(p, c)) continue;
    parentOf.set(c, { p, rel: r });
    used.add(r);
  }
  for (const [cid, info] of parentOf) {
    const node = nodeOf.get(cid);
    node.parentId = info.p;
    node.link = { labels: info.rel.label, arrows: info.rel.label === "属于" ? "in" : "out" };
    nodeOf.get(info.p).hierKids.push(node);
  }

  // 2) 课时内其余关系 → 交叉连线（按无向对聚合）
  const cross = new Map();
  for (const r of state.graph.relations) {
    if (!r || r.source_id === r.target_id || used.has(r)) continue;
    if (!nodeOf.has(r.source_id) || !nodeOf.has(r.target_id)) continue;
    const a = r.source_id < r.target_id ? r.source_id : r.target_id;
    const b = r.source_id < r.target_id ? r.target_id : r.source_id;
    const key = a + "|" + b;
    let entry = cross.get(key);
    if (!entry) { entry = { a, b, labels: new Set(), dirs: new Set() }; cross.set(key, entry); }
    entry.dirs.add(r.source_id === a ? 1 : -1);
    if (r.label) entry.labels.add(r.label);
  }
  root.links = [...cross.values()];

  // 3) 跨课时关系 → 外部虚拟节点，挂在对应知识点下
  for (const e of lesson.entities) {
    const node = nodeOf.get(e.id);
    const rels = idx.get(e.id) || new Map();
    const entries = [...rels.entries()].filter(([nid]) => !nodeOf.has(nid)).sort((a, b) => {
      const ea = entityById(a[0]) || {}, eb = entityById(b[0]) || {};
      return String(ea.code || "\uffff").localeCompare(String(eb.code || ""), "zh", { numeric: true });
    });
    if (!showOuterNodes) break;   // 关闭外部关联时只保留课时内层级与内部连线
    for (const [nid, info] of entries) {
      if (hiddenMapEntityIds.has(nid)) continue;
      const other = entityById(nid);
      if (!other) continue;
      const arrows = info.dirs.has(1) && info.dirs.has(-1) ? "both" : info.dirs.has(1) ? "out" : "in";
      node.outerKids.push({
        kind: "outer", id: nid, text: other.text,
        location: externalLocations(other, labels),
        key: mindKey + "|" + e.id + "|" + nid,
        link: { labels: [...info.labels].slice(0, 3).join("/") || "关联", arrows },
      });
    }
  }

  // 4) 组装：内部与外部一起折叠；布局时外部引用放到单独的外围列
  for (const e of lesson.entities) {
    const node = nodeOf.get(e.id);
    node.kids = [...node.hierKids, ...node.outerKids];
    node.collapsed = collapsedMindBranches.has(node.key);
    node.children = node.collapsed ? [] : node.kids;
  }
  for (const e of lesson.entities) {
    const node = nodeOf.get(e.id);
    if (!node.parentId) root.children.push(node);
  }
  if (!root.children.length && lesson.entities.length) {
    for (const e of lesson.entities) root.children.push(nodeOf.get(e.id));
  }
  return root;
}

const MIND_ROW_GAP = 10;
const MIND_COL_GAP = 52;
const MIND_OUTER_GAP = 200;   // 外部节点在课时内图谱边界之外，留出独立的连线通道
const MIND_OUTER_ROW_GAP = 18;

/** 内部层级先排，外部引用再放到左右外围；外部节点数量不再撑开内部子树。 */
function layoutMindTree(root) {
  const measure = node => {
    node.w = node.kind === "outer" ? 260 : nodeWidth(node.text, 15, node.kind === "root" ? 180 : 130, node.kind === "root" ? 280 : 240);
    // 外部卡片：名称、外部标识、单元、课时（允许两行），高度独立于内部知识点。
    node.h = node.kind === "outer" ? 108 : node.kind === "root" ? 58 : 44;
    const children = node.children || [];
    children.forEach(measure);
    node.innerChildren = children.filter(c => c.kind !== "outer");
    const innerH = node.innerChildren.reduce((sum, c) => sum + c.subH + MIND_ROW_GAP, -MIND_ROW_GAP);
    node.subH = Math.max(node.h, innerH);
    return node.subH;
  };
  measure(root);

  const sides = { right: [], left: [] };
  const heights = { right: 0, left: 0 };
  for (const b of root.children) {
    const side = heights.right <= heights.left ? "right" : "left";
    sides[side].push(b);
    heights[side] += b.subH + MIND_ROW_GAP;
  }
  const groupH = { right: Math.max(0, heights.right - MIND_ROW_GAP), left: Math.max(0, heights.left - MIND_ROW_GAP) };
  const span = Math.max(groupH.right, groupH.left);

  const place = (node, left, top, dir) => {
    node.left = left;
    node.dir = dir;
    if (node.innerChildren.length) {
      let y = top;
      for (const c of node.innerChildren) {
        place(c, dir > 0 ? left + node.w + MIND_COL_GAP : left - MIND_COL_GAP - c.w, y, dir);
        y += c.subH + MIND_ROW_GAP;
      }
      const first = node.innerChildren[0];
      const last = node.innerChildren[node.innerChildren.length - 1];
      node.cy = (first.cy + last.cy) / 2;
    } else {
      node.cy = top + node.h / 2;
    }
    node.top = node.cy - node.h / 2;
  };

  root.cy = span / 2;
  root.left = -root.w / 2;
  root.top = root.cy - root.h / 2;

  let y = (span - groupH.right) / 2;
  for (const b of sides.right) {
    place(b, root.w / 2 + MIND_COL_GAP, y, 1);
    y += b.subH + MIND_ROW_GAP;
  }
  y = (span - groupH.left) / 2;
  for (const b of sides.left) {
    place(b, -root.w / 2 - MIND_COL_GAP - b.w, y, -1);
    y += b.subH + MIND_ROW_GAP;
  }

  const all = [];
  const visitInner = n => { all.push(n); n.innerChildren.forEach(visitInner); };
  visitInner(root);
  const innerLeft = Math.min(...all.map(n => n.left));
  const innerRight = Math.max(...all.map(n => n.left + n.w));
  const outerSides = { left: new Map(), right: new Map() };
  const outerEdges = [];
  // 同侧同一外部实体只画一张卡片，保留来自各内部节点的关系和箭头。
  for (const from of all) {
    const side = from.dir === -1 ? "left" : "right";
    for (const child of (from.children || []).filter(n => n.kind === "outer")) {
      let entry = outerSides[side].get(child.id);
      if (!entry) {
        entry = { node: child, parents: [] };
        outerSides[side].set(child.id, entry);
      }
      entry.parents.push(from);
      outerEdges.push({ from, to: entry.node, link: child.link });
    }
  }
  for (const [side, entries] of Object.entries(outerSides)) {
    const rail = [...entries.values()];
    for (const entry of rail) entry.idealY = entry.parents.reduce((sum, p) => sum + p.cy, 0) / entry.parents.length;
    rail.sort((a, b) => a.idealY - b.idealY || a.node.id.localeCompare(b.node.id));
    let bottom = -Infinity;
    for (const entry of rail) {
      const n = entry.node;
      n.left = side === "right" ? innerRight + MIND_OUTER_GAP : innerLeft - MIND_OUTER_GAP - n.w;
      n.top = Math.max(entry.idealY - n.h / 2, bottom + MIND_OUTER_ROW_GAP);
      n.cy = n.top + n.h / 2;
      bottom = n.top + n.h;
    }
    // 整列平移消除单向向下挤压，让外围卡片围绕关联知识点分布。
    const shift = rail.length ? rail.reduce((sum, e) => sum + e.idealY - e.node.cy, 0) / rail.length : 0;
    for (const { node } of rail) {
      node.top += shift;
      node.cy += shift;
      all.push(node);
    }
  }
  // 画布归一化只看内部节点，外部开关切换时内部坐标保持不变（外圈由 overflow 展示）。
  let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity;
  for (const n of all) {
    minX = Math.min(minX, n.left);
    minY = Math.min(minY, n.top);
    maxX = Math.max(maxX, n.left + n.w);
    maxY = Math.max(maxY, n.top + n.h);
  }
  const pad = 26;
  for (const n of all) {
    n.left = n.left - minX + pad;
    n.top = n.top - minY + pad;
    n.cy = n.cy - minY + pad;
  }
  return {
    root, all, outerEdges,
    W: Math.max(340, Math.round(maxX - minX + pad * 2)),
    H: Math.max(220, Math.round(maxY - minY + pad * 2)),
  };
}

/** 课时展开体：有关系画思维导图，没关系退回普通列表。 */
function lessonMindHtml(unit, lesson, labels) {
  const listHtml = '<ul class="children">' + lesson.entities.map(entityNodeHtml).join("") + "</ul>";
  if (!lesson.entities.length) return listHtml;
  const mindKey = String(unit.id) + "|" + String(lesson.id);
  const root = buildLessonMindTree(unit, lesson, labels, mindKey);
  const hasLinks = root.children.some(b => b.hierKids.length) || (root.links && root.links.length) ||
    (showOuterNodes && root.children.some(b => b.outerKids.length));
  if (!hasLinks) return listHtml;

  const laid = layoutMindTree(root);
  const edges = [];
  const walk = node => { for (const c of node.innerChildren) { edges.push({ from: node, to: c, link: c.link }); walk(c); } };
  walk(root);
  edges.push(...laid.outerEdges);

  const arrowId = "mm-arrow-" + mindKey.replace(/\W/g, "");
  const edgeHtml = edges.map(({ from, to, link }) => {
    const rightSide = (to.left + to.w / 2) >= (from.left + from.w / 2);
    const x1 = rightSide ? from.left + from.w : from.left;
    const y1 = from.cy;
    const x2 = rightSide ? to.left : to.left + to.w;
    const y2 = to.cy;
    const dx = Math.max(26, Math.abs(x2 - x1) * 0.5) * (rightSide ? 1 : -1);
    const marker = "url(#" + arrowId + (to.kind === "outer" ? "-outer" : "") + ")";
    let markers = "";
    if (link) {
      if (link.arrows === "out") markers = ' marker-end="' + marker + '"';
      else if (link.arrows === "in") markers = ' marker-start="' + marker + '"';
      else markers = ' marker-start="' + marker + '" marker-end="' + marker + '"';
    }
    const c1x = x1 + dx, c2x = x2 - dx;
    const path = '<path class="mm-edge' + (to.kind === "outer" ? " outer" : "") + '"' +
      ' data-a="' + esc(from.id || "") + '" data-b="' + esc(to.id || "") + '"' + markers +
      ' d="M' + round1(x1) + "," + round1(y1) +
      " C" + round1(c1x) + "," + round1(y1) + " " + round1(c2x) + "," + round1(y2) +
      " " + round1(x2) + "," + round1(y2) + '"></path>';
    if (!link || !link.labels) return path;
    const mx = (x1 + 3 * c1x + 3 * c2x + x2) / 8;
    const my = (y1 + 3 * y1 + 3 * y2 + y2) / 8;
    return path + '<text class="mm-elabel' + (to.kind === "outer" ? " outer" : "") + '" x="' + round1(mx) +
      '" y="' + round1(my - 5) + '" text-anchor="middle">' + esc(link.labels) + "</text>";
  }).join("");

  // 交叉连线：课时内非层级关系（影响/导致/调适…），带箭头与关系名
  const nodeById = new Map(laid.all.map(n => [n.id, n]));
  const boxPoint = (n, tx, ty) => {
    const cx = n.left + n.w / 2, cy = n.top + n.h / 2;
    const dx = tx - cx, dy = ty - cy;
    if (!dx && !dy) return { x: cx, y: cy };
    const sx = dx ? (n.w / 2 + 4) / Math.abs(dx) : Infinity;
    const sy = dy ? (n.h / 2 + 4) / Math.abs(dy) : Infinity;
    const s = Math.min(sx, sy);
    return { x: cx + dx * s, y: cy + dy * s };
  };
  const clinkHtml = (root.links || []).map(link => {
    const na = nodeById.get(link.a), nb = nodeById.get(link.b);
    if (!na || !nb) return "";
    const ca = { x: na.left + na.w / 2, y: na.top + na.h / 2 };
    const cb = { x: nb.left + nb.w / 2, y: nb.top + nb.h / 2 };
    const p1 = boxPoint(na, cb.x, cb.y);
    const p2 = boxPoint(nb, ca.x, ca.y);
    const len = Math.max(1, Math.hypot(p2.x - p1.x, p2.y - p1.y));
    const sign = link.a < link.b ? 1 : -1;
    const off = Math.min(90, 28 + len * 0.12) * sign;
    const qx = (p1.x + p2.x) / 2 - (p2.y - p1.y) / len * off;
    const qy = (p1.y + p2.y) / 2 + (p2.x - p1.x) / len * off;
    const marker = "url(#" + arrowId + "-link)";
    let markers = "";
    if (link.dirs.has(1) && link.dirs.has(-1)) markers = ' marker-start="' + marker + '" marker-end="' + marker + '"';
    else if (link.dirs.has(1)) markers = ' marker-end="' + marker + '"';
    else markers = ' marker-start="' + marker + '"';
    const lx = 0.25 * p1.x + 0.5 * qx + 0.25 * p2.x;
    const ly = 0.25 * p1.y + 0.5 * qy + 0.25 * p2.y;
    const label = [...link.labels].slice(0, 2).join("/") || "关联";
    return '<path class="mm-clink" data-a="' + esc(link.a) + '" data-b="' + esc(link.b) + '"' + markers +
      ' d="M' + round1(p1.x) + "," + round1(p1.y) + " Q" + round1(qx) + "," + round1(qy) +
      " " + round1(p2.x) + "," + round1(p2.y) + '"></path>' +
      '<text class="mm-elabel clink" x="' + round1(lx) + '" y="' + round1(ly - 5) + '" text-anchor="middle">' +
      esc(label) + "</text>";
  }).join("");

  const nodeHtml = laid.all.map(n => {
    const isLeaf = n.kind === "leaf" || n.kind === "outer";
    const cls = n.kind === "root" ? "mm-node mm-root" :
      n.kind === "branch" ? "mm-node mm-branch" : "mm-node mm-leaf" + (n.kind === "outer" ? " mm-outer" : "");
    const conflict = n.kind === "branch" && state.conflicts && state.conflicts.has(n.id);
    let inner = '<div class="mm-text">' + esc(n.text) + "</div>";
    if (n.kind === "root") {
      inner += '<div class="mm-tag">' + esc(n.meta) + "</div>";
    } else if (n.kind === "outer") {
      const where = n.location;
      inner += '<div class="mm-outer-badge">外部知识点' + (where.count > 1 ? " · 共 " + where.count + " 个课时" : "") + '</div>' +
        '<div class="mm-location unit"><span class="mm-location-label">单元</span><span class="mm-location-value" title="' + esc(where.unit) + '">' + esc(where.unit) + '</span></div>' +
        '<div class="mm-location lesson"><span class="mm-location-label">课时</span><span class="mm-location-value" title="' + esc(where.lesson) + '">' + esc(where.lesson) + '</span></div>';
    } else if (isLeaf) {
      inner += '<div class="mm-tag">' + esc(n.tag) + "</div>";
    } else {
      inner += '<div class="mm-tag">' + esc(n.meta) +
        (n.kids.length ? ' · <span class="mm-count">' + n.kids.length + " 关联</span>" : "") + "</div>";
    }
    const acts = n.kind === "branch"
      ? '<span class="acts">' +
        '<button data-act="edit" data-id="' + esc(n.id) + '">编辑</button>' +
        '<button data-act="rels" data-id="' + esc(n.id) + '">关系(' + relCountOf(n.id) + ")</button>" +
        '<button data-act="del" data-id="' + esc(n.id) + '" class="danger">删除</button></span>'
      : "";
    const toggle = n.kind === "branch" && n.kids.length
      ? '<span class="mm-toggle">' + (n.collapsed ? "▸" : "▾") + "</span>" : "";
    const tooltip = conflict ? "这条内容已被其他老师修改，需要重新加载后重做" : (n.location ? n.location.tooltip : n.text);
    return '<div class="' + cls + (conflict ? " conflict" : "") + '" data-id="' + esc(n.id) + '"' +
      ' data-kind="' + n.kind + '" title="' + esc(tooltip) + '"' +
      ' style="left:' + Math.round(n.left) + "px;top:" + Math.round(n.top) + "px;width:" + n.w + "px;height:" + n.h + 'px">' +
      inner + toggle + acts + "</div>";
  }).join("");

  return '<div class="lesson-graph" data-mind="' + esc(mindKey) + '" style="width:' + laid.W + "px;height:" + laid.H + 'px">' +
    '<svg class="mm-edges" width="' + laid.W + '" height="' + laid.H + '" viewBox="0 0 ' + laid.W + " " + laid.H + '">' +
    '<defs>' +
    '<marker id="' + arrowId + '" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6.5" markerHeight="6.5" orient="auto-start-reverse">' +
    '<path d="M0,0 L10,5 L0,10 z" fill="#aeb9c9"></path></marker>' +
    '<marker id="' + arrowId + '-outer" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6.5" markerHeight="6.5" orient="auto-start-reverse">' +
    '<path d="M0,0 L10,5 L0,10 z" fill="#c9b280"></path></marker>' +
    '<marker id="' + arrowId + '-link" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">' +
    '<path d="M0,0 L10,5 L0,10 z" fill="#9fb3cc"></path></marker>' +
    "</defs>" + clinkHtml + edgeHtml + "</svg>" + nodeHtml + "</div>";
}

/** 悬停高亮：点亮相连的边与邻居节点。 */
function highlightLessonNode(id, on) {
  const box = $("mindMap");
  if (!box) return;
  const linked = new Set([id]);
  for (const edge of box.querySelectorAll(".mm-edge, .mm-clink")) {
    if (edge.dataset.a === id) linked.add(edge.dataset.b);
    if (edge.dataset.b === id) linked.add(edge.dataset.a);
    if (edge.dataset.a === id || edge.dataset.b === id) edge.classList.toggle("hl", on);
  }
  for (const node of box.querySelectorAll(".mm-node")) {
    node.classList.toggle("hl", on && linked.has(node.dataset.id));
  }
}

/** 无位置实体、筛选等场景仍用列表渲染。 */
function lessonListHtml(lesson) {
  return '<ul class="children">' + lesson.entities.map(entityNodeHtml).join("") + "</ul>";
}

function flatLessonList(tree) {
  const out = [];
  for (const u of tree.units) for (const l of u.lessonOrder) out.push({ u, l, key: u.id + "|" + l.id });
  return out;
}

function selectLesson(key) {
  selectedLessonKey = key || "";
  try { localStorage.setItem("graphEditorLesson", selectedLessonKey); } catch (_) { /* 隐私模式 */ }
  renderMindMap();
}

/** 左右布局：左侧单元/课时目录，右侧选中课时的子图谱。 */
function renderMindMap() {
  const side = $("mapSide");
  const box = $("mindMap");
  if (!box || !state.graph) return;
  const canvas = box.closest(".map-canvas");
  const previousGraph = box.querySelector(".lesson-graph");
  const previousRoot = box.querySelector(".mm-root");
  const previousBounds = previousRoot && previousRoot.getBoundingClientRect();
  const previousKey = previousGraph && previousGraph.dataset.mind;
  const all = filteredEntities();
  const filtering = filteringActive();
  const labels = courseLabelMap();
  const tree = buildMapTree(all);
  $("mapCount").textContent = "匹配 " + all.length + " 条";

  const lessons = flatLessonList(tree);
  let sel = lessons.find(x => x.key === selectedLessonKey) || null;
  if (!sel && selectedLessonKey !== "__orphans__") {
    const withEntities = lessons.filter(x => x.l.entities.length);
    sel = withEntities[0] || lessons[0] || null;
    selectedLessonKey = sel ? sel.key : (tree.orphans.length ? "__orphans__" : "");
  }
  if (selectedLessonKey === "__orphans__" && !tree.orphans.length && lessons.length) {
    sel = lessons.find(x => x.l.entities.length) || lessons[0] || null;
    selectedLessonKey = sel ? sel.key : "";
  }
  if (sel) selectedLessonKey = sel.key;
  try { localStorage.setItem("graphEditorLesson", selectedLessonKey); } catch (_) { /* 隐私模式 */ }


  // 左侧目录：单元 → 课时
  let dir = "";
  for (const u of tree.units) {
    const unitOpen = !closedUnits.has(u.id);
    const seen = new Set();
    for (const l of u.lessonOrder) for (const e of l.entities) seen.add(e.id);
    dir += '<div class="dir-unit"><div class="dir-unit-head" data-toggle="unit" data-key="' + esc(u.id) + '">' +
      '<span class="tri">' + (unitOpen ? "▼" : "▶") + '</span><span class="dname">' + esc(unitTitle(u)) +
      '</span><span class="cnt">' + u.lessonOrder.length + " 课时 · " + seen.size + " 知识点</span></div>";
    if (unitOpen) {
      dir += '<div class="dir-lessons">' + u.lessonOrder.map(l => {
        const key = u.id + "|" + l.id;
        const t = lessonTitle(u.id, l.id, l.title, labels);
        return '<div class="dir-lesson' + (key === selectedLessonKey ? " active" : "") + '" data-lesson="' + esc(key) + '" title="' + esc(t) + '">' +
          '<span class="dname">' + esc(t) + "</span>" +
          '<span class="cnt">' + l.entities.length + "</span></div>";
      }).join("") + "</div>";
    }
    dir += "</div>";
  }
  if (tree.orphans.length) {
    dir += '<div class="dir-lesson dir-orphans' + (selectedLessonKey === "__orphans__" ? " active" : "") +
      '" data-lesson="__orphans__">未归属单元/课时的实体<span class="cnt">' + tree.orphans.length + "</span></div>";
  }
  if (!dir) dir = '<div class="mind-empty">还没有任何单元/课时信息</div>';
  side.innerHTML = dir;

  // 右侧：选中课时的子图谱
  if (selectedLessonKey === "__orphans__") {
    box.innerHTML = '<div class="map-lesson-title">未归属单元/课时的实体<span class="cnt">' + tree.orphans.length + " 知识点</span></div>" +
      (tree.orphans.length
        ? '<ul class="children">' + tree.orphans.map(entityNodeHtml).join("") + "</ul>"
        : '<div class="mind-empty">没有匹配的实体</div>');
    return;
  }
  if (!sel) {
    box.innerHTML = '<div class="mind-empty">还没有任何单元 / 课时信息</div>';
    return;
  }
  const title = lessonTitle(sel.u.id, sel.l.id, sel.l.title, labels);
  const header = '<div class="map-lesson-title">' + esc(title) +
    '<span class="cnt">' + sel.l.entities.length + " 知识点</span></div>";
  if (filtering) {
    box.innerHTML = header + (sel.l.entities.length
      ? '<ul class="children">' + sel.l.entities.map(entityNodeHtml).join("") + "</ul>"
      : '<div class="mind-empty">该课时没有匹配的实体</div>');
    return;
  }
  const graphHtml = lessonMindHtml(sel.u, sel.l, labels);
  // 导图自带的根节点已显示课时名，只有回退成列表时才加标题
  box.innerHTML = header && graphHtml.indexOf('lesson-graph') < 0 ? header + graphHtml : graphHtml;
  const currentRoot = box.querySelector(".mm-root");
  requestAnimationFrame(() => {
    if (!canvas || !currentRoot || !currentRoot.isConnected || viewMode !== "map") return;
    const bounds = currentRoot.getBoundingClientRect();
    if (previousBounds && previousKey === sel.key) {
      // 展开/收起时固定根节点在屏幕上的位置，避免外围列变化使视图突然跳动。
      canvas.scrollLeft += bounds.left - previousBounds.left;
      canvas.scrollTop += bounds.top - previousBounds.top;
    } else {
      // 新课时先定位内部根节点，不让较远的外部列占据初始视口。
      const viewport = canvas.getBoundingClientRect();
      canvas.scrollLeft += bounds.left - viewport.left + bounds.width / 2 - canvas.clientWidth / 2;
      canvas.scrollTop += bounds.top - viewport.top + bounds.height / 2 - canvas.clientHeight / 2;
    }
  });
}

function setViewMode(mode) {
  viewMode = mode === "table" ? "table" : "map";
  try { localStorage.setItem("graphEditorView", viewMode); } catch (_) { /* 忽略 */ }
  $("viewSwitch").querySelectorAll("button").forEach(b => b.classList.toggle("active", b.dataset.view === viewMode));
  $("tableView").hidden = viewMode !== "table";
  $("mapView").hidden = viewMode !== "map";
  $("mapTools").hidden = viewMode !== "map";
  $("mapCount").hidden = viewMode !== "map";
  $("entityCount").hidden = viewMode !== "table";
  if (viewMode === "map") renderMindMap();
}

function setOuterNodesVisible(visible) {
  showOuterNodes = Boolean(visible);
  const button = $("mapOuterToggle");
  button.textContent = showOuterNodes ? "隐藏外部" : "显示外部";
  button.setAttribute("aria-pressed", String(showOuterNodes));
  button.title = showOuterNodes
    ? "隐藏跨课时的外部关联节点，只保留当前课时内容"
    : "显示跨课时的外部关联节点";
  renderMindMap();
}

function setFocusMode(enabled) {
  focusMode = Boolean(enabled);
  document.body.classList.toggle("focus-mode", focusMode);
  $("focusModeBtn").textContent = focusMode ? "退出专注" : "专注模式";
  $("focusModeBtn").setAttribute("aria-pressed", String(focusMode));
  notifyHost("focus-mode", { enabled: focusMode });
}

function clearEntityFilters() {
  $("entitySearch").value = "";
  $("entityTypeFilter").value = "";
  if ($("entityCourseFilter")) $("entityCourseFilter").value = "";
  entityPage = 0;
}

/** 展开目标单元/课时并把节点滚到视口中央，带高亮动画。 */
function focusEntity(id, options) {
  options = options || {};
  if (!entityById(id)) return;
  if (options.clearFilters) clearEntityFilters();
  const pairs = entityLessonPairs(entityById(id));
  if (pairs.length) {
    selectedLessonKey = pairs[0].join("|");
    closedUnits.delete(pairs[0][0]);
  } else {
    selectedLessonKey = "__orphans__";
  }
  setViewMode("map");
  requestAnimationFrame(() => {
    const node = [...document.querySelectorAll("#mindMap .mind-entity, #mindMap .mm-node")]
      .find(el => el.dataset.id === id);
    if (!node) return;
    node.scrollIntoView({ block: "center", inline: "center", behavior: "smooth" });
    node.classList.add("focus-flash");
    setTimeout(() => node.classList.remove("focus-flash"), 2400);
  });
}

/** 定位到导图中的某个一级分支（知识点），滚动并高亮。 */
function focusMindBranch(id) {
  const branch = [...document.querySelectorAll("#mindMap .mm-branch")].find(el => el.dataset.id === id);
  if (!branch) return;
  branch.scrollIntoView({ block: "center", inline: "center", behavior: "smooth" });
  branch.classList.add("focus-flash");
  setTimeout(() => branch.classList.remove("focus-flash"), 2400);
}

/* ---------------- 实体弹窗 ---------------- */
function openEntityModal(id) {
  editingEntityId = id || null;
  const e = id ? entityById(id) : null;
  $("entityModalTitle").textContent = e ? "编辑实体：" + e.text : "新增实体";
  $("fText").value = e ? e.text : "";
  $("fNorm").value = e ? (e.normalized_name || "") : "";
  normSync = e ? ((e.normalized_name || "") === e.text) : true;
  $("fLabel").value = e ? e.label : "";
  $("fDesc").value = e ? (e.description || "") : "";
  const selected = e ? new Set(entitySelectedCourses(e).map(c => c.unit_id + "|" + c.lesson_id)) : new Set();
  $("fCourses").innerHTML = courses.map(c => {
    const key = c.unit_id + "|" + c.lesson_id;
    return '<label><input type="checkbox" value="' + esc(key) + '"' +
      (selected.has(key) ? " checked" : "") + "> " + esc(courseName(c)) + "</label>";
  }).join("") || "（图谱中暂无课程位置信息）";
  const hash = e ? (e.attributes || []).find(a => a.label === "data-hash") : null;
  $("fDataHash").textContent = hash ? hash.text : "（新实体不生成 data-hash）";
  $("fAttrs").innerHTML = "";
  if (e) {
    for (const a of (e.attributes || [])) {
      if (LOCATION_FILTER.has(a.label)) continue;
      addAttrRow(a.label, a.text);
    }
  }
  $("fIds").textContent = e
    ? ("ID: " + e.id + "\ncode: " + (e.code || "保存时自动重算"))
    : "ID: 保存时自动生成；code: 保存时自动重算";
  $("fIds").style.whiteSpace = "pre-wrap";
  $("entityOverlay").classList.add("open");
  $("fText").focus();
}
function addAttrRow(k, v) {
  const row = document.createElement("div");
  row.className = "attr-row";
  row.innerHTML = '<input class="k" type="text" placeholder="属性名" value="' + esc(k || "") + '">' +
    '<input class="v" type="text" placeholder="属性值" value="' + esc(v || "") + '">' +
    '<button type="button" class="danger">删除</button>';
  row.querySelector("button").onclick = () => row.remove();
  $("fAttrs").appendChild(row);
}
function closeEntityModal() { $("entityOverlay").classList.remove("open"); }
function saveEntityModal() {
  const text = $("fText").value.trim();
  const label = $("fLabel").value.trim();
  if (!text) { toast("请填写实体名称", false); return; }
  if (!label) { toast("请填写实体类型", false); return; }
  const checked = [...$("fCourses").querySelectorAll("input:checked")].map(i => i.value);
  if (!checked.length) { toast("请至少选择一个所属课程", false); return; }
  const selected = checked.map(k => {
    const [unit_id, lesson_id] = k.split("|");
    return courses.find(c => c.unit_id === unit_id && c.lesson_id === lesson_id);
  }).filter(Boolean);

  let e = editingEntityId ? entityById(editingEntityId) : null;
  const isNew = !e;
  if (isNew) {
    e = { id: newId(), text: "", label: "", normalized_name: "", description: "", attributes: [] };
    state.graph.entities.push(e);
  } else {
    // 编辑名称时，若原 normalized_name 等于原 text，则同步更新
    if (normSync || e.normalized_name === e.text) e.normalized_name = text;
  }
  e.text = text;
  e.label = label;
  const norm = $("fNorm").value.trim();
  if (norm) e.normalized_name = norm;
  else if (isNew) e.normalized_name = text;
  e.description = $("fDesc").value;

  const attrs = [];
  for (const row of $("fAttrs").querySelectorAll(".attr-row")) {
    const k = row.querySelector(".k").value.trim();
    const v = row.querySelector(".v").value.trim();
    if (k) attrs.push({ text: v, label: k });
  }
  const hash = (e.attributes || []).find(a => a.label === "data-hash");
  if (hash) attrs.push({ text: hash.text, label: "data-hash" });
  e.attributes = attrs;
  applyCoursesToAttributes(e, selected);

  closeEntityModal();
  markDirty();
  renderAll();
  if (isNew) focusEntity(e.id, { clearFilters: true });
  toast(isNew ? "已新增实体「" + text + "」（保存后生成 code）" : "已修改实体「" + text + "」", true);
}
function deleteEntity(id) {
  const e = entityById(id);
  if (!e) return;
  const related = state.graph.relations.filter(r => r.source_id === id || r.target_id === id);
  const msg = "确定删除实体「" + e.text + "」？\n\n该实体关联了 " + related.length +
    " 条关系，删除后将一并级联删除这些关系。此操作需点击“保存全部修改”后才写入文件。";
  if (!confirm(msg)) return;
  state.graph.entities = state.graph.entities.filter(x => x.id !== id);
  state.graph.relations = state.graph.relations.filter(r => r.source_id !== id && r.target_id !== id);
  markDirty();
  renderAll();
  toast("已删除实体「" + e.text + "」及 " + related.length + " 条关联关系（未保存）", true);
}

/* ---------------- 关系弹窗 ---------------- */
const pickerState = { source: { ids: [], max: 1 }, target: { ids: [], max: 1 } };
/* 通用实体多选 picker：点选追加至 chips，超出 max 替换；max=1 时为单选 */
function renderChips(holder, chipsEl) {
  chipsEl.innerHTML = holder.ids.map(id => {
    const e = entityById(id);
    if (!e) return "";
    return '<div class="chip">' +
      '<span>' + esc(e.text) + '</span>' +
      '<span class="code">' + esc(e.code || "") + '</span>' +
      '<button class="x" data-id="' + id + '">×</button></div>';
  }).join("");
  chipsEl.querySelectorAll(".chip .x").forEach(btn => {
    btn.onclick = e => {
      e.preventDefault();
      holder.ids = holder.ids.filter(x => x !== btn.dataset.id);
      renderChips(holder, chipsEl);
    };
  });
}
function setupMultiPicker(input, listEl, holder, chipsEl) {
  function renderList(q) {
    const query = (q || "").trim().toLowerCase();
    const items = state.graph.entities.filter(e =>
      !query || (e.text || "").toLowerCase().includes(query)
      || (e.code || "").toLowerCase().includes(query) || (e.label || "").toLowerCase().includes(query)
    ).slice(0, 200);
    listEl.innerHTML = items.map(e =>
      '<div class="picker-item" data-id="' + e.id + '">' +
      '<span class="code">' + esc(e.code || "") + "</span> · " + esc(e.text) + " · " + esc(e.label) + "</div>"
    ).join("") || '<div class="picker-item">无匹配实体</div>';
    listEl.classList.add("open");
    listEl.querySelectorAll(".picker-item[data-id]").forEach(item => {
      item.onmousedown = ev => {
        ev.preventDefault();
        const eid = item.dataset.id;
        if (holder.ids.includes(eid)) { input.value = ""; input.focus(); return; }
        if (holder.max > 0 && holder.ids.length >= holder.max) holder.ids = [eid];
        else holder.ids.push(eid);
        renderChips(holder, chipsEl);
        input.value = "";
        if (holder.max === 1) listEl.classList.remove("open");
        else input.focus();
      };
    });
  }
  input.addEventListener("focus", () => { input.select(); renderList(""); });
  input.addEventListener("input", () => renderList(input.value));
  input.addEventListener("blur", () => setTimeout(() => listEl.classList.remove("open"), 150));
}
/* 自定义类型下拉：点击展开全部选项，输入过滤，也允许输入新值 */
function setupCombo(input, listEl, getOptions) {
  function renderList(q) {
    const query = (q || "").trim().toLowerCase();
    const opts = (getOptions() || []).filter(o => !query || o.toLowerCase().includes(query));
    listEl.innerHTML = opts.map(o =>
      '<div class="picker-item" data-val="' + esc(o) + '">' + esc(o) + "</div>"
    ).join("") || '<div class="picker-item">无匹配选项，可直接输入新类型</div>';
    listEl.classList.add("open");
    listEl.querySelectorAll(".picker-item[data-val]").forEach(item => {
      item.onmousedown = ev => {
        ev.preventDefault();
        input.value = item.dataset.val;
        listEl.classList.remove("open");
      };
    });
  }
  input.addEventListener("focus", () => { input.select(); renderList(""); });
  input.addEventListener("input", () => renderList(input.value));
  input.addEventListener("blur", () => setTimeout(() => listEl.classList.remove("open"), 150));
}
function openRelationModal(id, prefillSourceId, lockSource, multiTarget) {
  editingRelationId = id || null;
  const r = id ? state.graph.relations.find(x => x.id === id) : null;
  $("relationModalTitle").textContent = r
    ? "编辑关系：" + (r.source_text || "") + " → " + r.label + " → " + (r.target_text || "")
    : "新增关系";
  const pre = (!r && prefillSourceId) ? entityById(prefillSourceId) : null;
  const mode = lockSource ? (multiTarget ? "out" : "out") : "free"; // out=从本节点出发, in=指向本节点, free=编辑/自由
  // 方向切换仅在抽屉新增时显示
  if (lockSource && !r) {
    $("dirToggleField").style.display = "";
    document.querySelector('input[name="relDir"][value="out"]').checked = true;
  } else {
    $("dirToggleField").style.display = "none";
  }
  // 默认方向：抽屉新增=out，其他=free
  applyRelDirection(r, pre, mode, multiTarget);
  $("fRelLabel").value = r ? r.label : "";
  $("fSources").innerHTML = "";
  if (r) for (const s of (r.sources || [])) addSourceRow(s);
  $("relationOverlay").classList.add("open");
}
function applyRelDirection(r, prefillNode, mode, multiTarget) {
  const srcInput = $("fSource"), tgtInput = $("fTarget");
  if (mode === "out") {
    // 从本节点出发：源锁定为当前节点（单），目标多选
    pickerState.source.max = 1; pickerState.source.ids = prefillNode ? [prefillNode.id] : [];
    pickerState.target.max = multiTarget ? 0 : 1; pickerState.target.ids = [];
    srcInput.disabled = true; srcInput.style.background = "#f0f2f5";
    tgtInput.disabled = false; tgtInput.style.background = "";
    $("lblSource").textContent = "起点知识点（当前节点）";
    $("lblTarget").textContent = multiTarget ? "终点知识点（可多选，每个终点各生成一条关系）" : "终点知识点（必选）";
  } else if (mode === "in") {
    // 指向本节点：来源多选，目标锁定为当前节点（单）
    pickerState.source.max = 0; pickerState.source.ids = [];
    pickerState.target.max = 1; pickerState.target.ids = prefillNode ? [prefillNode.id] : [];
    srcInput.disabled = false; srcInput.style.background = "";
    tgtInput.disabled = true; tgtInput.style.background = "#f0f2f5";
    $("lblSource").textContent = "起点知识点（可多选，每个起点各生成一条关系）";
    $("lblTarget").textContent = "终点知识点（当前节点）";
  } else {
    // 编辑或自由新增：两侧都单选，可改
    pickerState.source.max = 1; pickerState.source.ids = r ? [r.source_id] : [];
    pickerState.target.max = 1; pickerState.target.ids = r ? [r.target_id] : [];
    srcInput.disabled = false; srcInput.style.background = "";
    tgtInput.disabled = false; tgtInput.style.background = "";
    $("lblSource").textContent = "起点知识点（必选）";
    $("lblTarget").textContent = "终点知识点（必选）";
  }
  srcInput.value = ""; tgtInput.value = "";
  renderChips(pickerState.source, $("fSourceChips"));
  renderChips(pickerState.target, $("fTargetChips"));
}
function addSourceRow(v) {
  const row = document.createElement("div");
  row.className = "src-row";
  row.innerHTML = '<input type="text" placeholder="markdown/xxx.md" value="' + esc(v || "") + '">' +
    '<button type="button" class="danger">删除</button>';
  row.querySelector("button").onclick = () => row.remove();
  $("fSources").appendChild(row);
}
function closeRelationModal() { $("relationOverlay").classList.remove("open"); }
function saveRelationModal() {
  const label = $("fRelLabel").value.trim();
  if (!pickerState.source.ids.length) { toast("请至少选择一个起点知识点", false); return; }
  if (!pickerState.target.ids.length) { toast("请至少选择一个终点知识点", false); return; }
  if (!label) { toast("请填写关系类型", false); return; }
  const sources = [...$("fSources").querySelectorAll(".src-row input")]
    .map(i => i.value.trim()).filter(Boolean);

  // 编辑已有关系：一对一更新（源、目标各一）
  if (editingRelationId) {
    const r = state.graph.relations.find(x => x.id === editingRelationId);
    if (!r) { toast("未找到该关系", false); return; }
    const src = entityById(pickerState.source.ids[0]), tgt = entityById(pickerState.target.ids[0]);
    if (!src || !tgt) { toast("起点或终点知识点不存在", false); return; }
    const triple = src.id + "|" + label + "|" + tgt.id;
    const dup = state.graph.relations.some(x => x.id !== r.id && x.source_id + "|" + x.label + "|" + x.target_id === triple);
    if (dup) { toast("已存在相同关系（同一起点、类型、终点），不能重复添加", false); return; }
    r.source_id = src.id; r.target_id = tgt.id;
    r.source_text = src.text; r.target_text = tgt.text;
    r.label = label; r.text = label;
    r.sources = sources;
    closeRelationModal();
    markDirty();
    renderAll();
    toast("已修改关系（未保存）", true);
    return;
  }

  // 新增模式：源 × 目标 笛卡尔积，每对一条关系（去重跳过）
  let added = 0, skipped = 0;
  for (const sid of pickerState.source.ids) {
    const src = entityById(sid);
    if (!src) { skipped++; continue; }
    for (const tid of pickerState.target.ids) {
      const tgt = entityById(tid);
      if (!tgt || tgt.id === src.id) { skipped++; continue; }
      const triple = src.id + "|" + label + "|" + tgt.id;
      const dup = state.graph.relations.some(x => x.source_id + "|" + x.label + "|" + x.target_id === triple);
      if (dup) { skipped++; continue; }
      const r = { id: newId(), source_id: src.id, target_id: tgt.id, source_text: src.text, target_text: tgt.text, text: label, label, sources: sources.slice() };
      state.graph.relations.push(r);
      added++;
    }
  }
  if (!added && !skipped) { toast("未添加任何关系", false); return; }
  closeRelationModal();
  if (added) {
    markDirty();
    renderAll();
  }
  const msg = added > 0 ? "已新增 " + added + " 条关系" : "";
  const warn = skipped > 0 ? "（" + skipped + " 条已存在/无效/自环，跳过）" : "";
  toast((msg + warn + "（未保存）").trim(), added > 0);
}
function deleteRelation(id) {
  const r = state.graph.relations.find(x => x.id === id);
  if (!r) return;
  if (!confirm("确定删除关系：" + (r.source_text || "") + " → " + r.label + " → " + (r.target_text || "") + "？")) return;
  state.graph.relations = state.graph.relations.filter(x => x.id !== id);
  markDirty();
  renderAll();
  toast("已删除关系（未保存）", true);
}

/* ---------------- 节点关系抽屉 ---------------- */
let drawerEntityId = null;
function openRelDrawer(id) {
  const e = entityById(id);
  if (!e) return;
  drawerEntityId = id;
  renderRelDrawer();
  $("relDrawerMask").classList.add("open");
  $("relDrawer").classList.add("open");
}
function closeRelDrawer() {
  drawerEntityId = null;
  $("relDrawerMask").classList.remove("open");
  $("relDrawer").classList.remove("open");
}
function renderRelDrawer() {
  if (!drawerEntityId) return;
  const e = entityById(drawerEntityId);
  if (!e) { closeRelDrawer(); return; }
  const out = state.graph.relations.filter(r => r.source_id === drawerEntityId);
  const inc = state.graph.relations.filter(r => r.target_id === drawerEntityId);
  $("relDrawerTitle").textContent = e.text || "（未命名）";
  $("relDrawerSub").textContent = (e.code || "—") + " · " + (e.label || "") + " · 共 " + (out.length + inc.length) + " 条关系";
  const outHtml = out.length ? out.map(r => {
    const tgt = entityById(r.target_id);
    return '<div class="rel-item">' +
      '<div class="line">本节点 <span class="arrow">→ ' + esc(r.label) + ' →</span> ' + esc(r.target_text || (tgt && tgt.text) || "—") + '</div>' +
      '<div class="peer-code">' + esc(codeOf(r.target_id)) + '</div>' +
      '<div class="btns"><button data-dact="edit" data-id="' + r.id + '">编辑</button>' +
      '<button data-dact="del" data-id="' + r.id + '" class="danger">删除</button></div></div>';
  }).join("") : '<div class="drawer-empty">未找到从本节点出发的关系</div>';
  const incHtml = inc.length ? inc.map(r => {
    const src = entityById(r.source_id);
    return '<div class="rel-item">' +
      '<div class="line">' + esc(r.source_text || (src && src.text) || "—") + ' <span class="arrow">→ ' + esc(r.label) + ' →</span> 本节点</div>' +
      '<div class="peer-code">' + esc(codeOf(r.source_id)) + '</div>' +
      '<div class="btns"><button data-dact="edit" data-id="' + r.id + '">编辑</button>' +
      '<button data-dact="del" data-id="' + r.id + '" class="danger">删除</button></div></div>';
  }).join("") : '<div class="drawer-empty">未找到指向本节点的关系</div>';
  $("relDrawerBody").innerHTML =
    buildEgoSvg(e, out, inc) +
    '<h3>从本节点出发的关系（' + out.length + '）</h3>' + outHtml +
    '<h3>指向本节点的关系（' + inc.length + '）</h3>' + incHtml;
  setupEgoZoom();
}
function egoLabel(s, n) {
  s = String(s == null ? "" : s);
  n = n || 7;
  return s.length > n ? s.slice(0, n) + "…" : s;
}
function buildEgoSvg(center, out, inc) {
  const W = 420, H = 230, cx = W / 2, cy = H / 2, R = 86;
  // 每条关系一个邻居节点：从本节点出发的放右半、指向本节点的放左半
  const edges = out.map(r => ({ r, dir: "out", peerId: r.target_id, peerText: r.target_text }))
    .concat(inc.map(r => ({ r, dir: "in", peerId: r.source_id, peerText: r.source_text })));
  const MAX = 12;
  const shown = edges.slice(0, MAX);
  const hidden = edges.length - shown.length;
  if (!shown.length) {
    return '<div class="ego-wrap"><svg viewBox="0 0 ' + W + ' ' + H + '" class="ego-svg">' +
      '<circle cx="' + cx + '" cy="' + cy + '" r="30" class="ego-center"/>' +
      '<text x="' + cx + '" y="' + (cy + 4) + '" class="ego-clabel">' + esc(egoLabel(center.text, 8)) + '</text>' +
      '<text x="' + cx + '" y="' + (cy + 50) + '" class="ego-empty">该节点暂无关系</text></svg></div>';
  }
  const n = shown.length;
  // 从正上方开始顺时针均匀分布
  const parts = shown.map((ed, i) => {
    const ang = -Math.PI / 2 + (2 * Math.PI * i) / n;
    const x = cx + R * Math.cos(ang), y = cy + R * Math.sin(ang);
    // 连线端点落在中心圆(30)与邻居圆(18)边缘，避免压住文字
    const dx = x - cx, dy = y - cy, len = Math.hypot(dx, dy) || 1;
    const ux = dx / len, uy = dy / len;
    const x1 = cx + ux * 31, y1 = cy + uy * 31;
    const x2 = x - ux * 19, y2 = y - uy * 19;
    const cls = ed.dir === "out" ? "ego-out" : "ego-in";
    const marker = ed.dir === "out" ? "url(#egoArrOut)" : "url(#egoArrIn)";
    // 从本节点出发的箭头指向邻居；指向本节点的箭头指向中心（线反向画）
    const line = ed.dir === "out"
      ? '<line x1="' + x1.toFixed(1) + '" y1="' + y1.toFixed(1) + '" x2="' + x2.toFixed(1) + '" y2="' + y2.toFixed(1) + '" class="' + cls + '" marker-end="' + marker + '"/>'
      : '<line x1="' + x2.toFixed(1) + '" y1="' + y2.toFixed(1) + '" x2="' + x1.toFixed(1) + '" y2="' + y1.toFixed(1) + '" class="' + cls + '" marker-end="' + marker + '"/>';
    const mx = (cx + x) / 2, my = (cy + y) / 2;
    const peerName = ed.peerText || (entityById(ed.peerId) && entityById(ed.peerId).text) || "—";
    return line +
      '<text x="' + mx.toFixed(1) + '" y="' + (my - 2).toFixed(1) + '" class="ego-elabel">' + esc(egoLabel(ed.r.label, 4)) + '</text>' +
      '<g class="ego-node" data-eid="' + esc(ed.peerId || "") + '">' +
      '<circle cx="' + x.toFixed(1) + '" cy="' + y.toFixed(1) + '" r="18" class="ego-peer ' + cls + '-fill"/>' +
      '<text x="' + x.toFixed(1) + '" y="' + (y + 3).toFixed(1) + '" class="ego-plabel">' + esc(egoLabel(peerName, 5)) + '</text></g>';
  }).join("");
  const defs = '<defs>' +
    '<marker id="egoArrOut" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10 z" fill="#2a6dd0"/></marker>' +
    '<marker id="egoArrIn" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10 z" fill="#c76a1f"/></marker>' +
    '</defs>';
  const legend = '<text x="6" y="14" class="ego-legend ego-out-t">— 从本节点出发</text>' +
    '<text x="100" y="14" class="ego-legend ego-in-t">— 指向本节点</text>' +
    (hidden > 0 ? '<text x="' + (W - 6) + '" y="14" class="ego-hidden">还有 ' + hidden + ' 条未显示</text>' : "");
  return '<div class="ego-wrap">' +
    '<div class="ego-ctrls">' +
    '<button type="button" class="ego-zoom" data-zoom="in" title="放大">＋</button>' +
    '<button type="button" class="ego-zoom" data-zoom="out" title="缩小">－</button>' +
    '<button type="button" class="ego-zoom" data-zoom="reset" title="复位">⟳</button>' +
    '</div>' +
    '<svg id="egoSvg" viewBox="0 0 ' + W + ' ' + H + '" data-vb="0 0 ' + W + ' ' + H + '" class="ego-svg">' + defs + legend + parts +
    '<circle cx="' + cx + '" cy="' + cy + '" r="30" class="ego-center"/>' +
    '<text x="' + cx + '" y="' + (cy + 4) + '" class="ego-clabel">' + esc(egoLabel(center.text, 8)) + '</text></svg>' +
    '<div class="ego-tip">滚轮缩放 · 拖拽平移 · 点击外围节点可跳转</div></div>';
}
function setupEgoZoom() {
  const svg = $("egoSvg");
  if (!svg || !svg.dataset.vb) return;
  const [bx, by, bw, bh] = svg.dataset.vb.split(" ").map(Number);
  let vx = bx, vy = by, vw = bw, vh = bh;
  function apply() {
    svg.setAttribute("viewBox", vx + " " + vy + " " + vw + " " + vh);
  }
  // 按钮缩放
  document.querySelectorAll(".ego-zoom").forEach(btn => {
    btn.onclick = e => {
      e.stopPropagation();
      const z = btn.dataset.zoom;
      if (z === "reset") { vx = bx; vy = by; vw = bw; vh = bh; apply(); return; }
      const f = z === "in" ? 0.8 : 1.25;
      const nw = vw * f, nh = vh * f;
      vx += (vw - nw) / 2; vy += (vh - nh) / 2; vw = nw; vh = nh;
      apply();
    };
  });
  // 滚轮缩放（以鼠标位置为中心）
  svg.onwheel = e => {
    e.preventDefault();
    const rect = svg.getBoundingClientRect();
    const mx = (e.clientX - rect.left) / rect.width, my = (e.clientY - rect.top) / rect.height;
    const cx = vx + vw * mx, cy = vy + vh * my;
    const f = e.deltaY < 0 ? 0.9 : 1.1;
    const nw = vw * f, nh = vh * f;
    vx = cx - nw * mx; vy = cy - nh * my; vw = nw; vh = nh;
    apply();
  };
  // 拖拽平移
  let drag = null;
  svg.onpointerdown = e => {
    if (e.target.closest(".ego-node")) return;
    e.preventDefault();
    svg.classList.add("grabbing");
    const rect = svg.getBoundingClientRect();
    drag = { sx: e.clientX, sy: e.clientY, vx0: vx, vy0: vy, rect };
    svg.setPointerCapture(e.pointerId);
  };
  svg.onpointermove = e => {
    if (!drag) return;
    const dx = (e.clientX - drag.sx) / drag.rect.width * vw;
    const dy = (e.clientY - drag.sy) / drag.rect.height * vh;
    vx = drag.vx0 - dx; vy = drag.vy0 - dy;
    apply();
  };
  svg.onpointerup = svg.onpointercancel = e => {
    if (!drag) return;
    svg.classList.remove("grabbing");
    drag = null;
    svg.releasePointerCapture(e.pointerId);
  };
}

/* ---------------- 保存 / 加载 ---------------- */
function newId() {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return [...bytes].map(b => b.toString(16).padStart(2, "0")).join("");
}
/* ---------------- 编辑锁(共号:同一时刻只有一位老师能改) ---------------- */
let lockTimer = null;
let readOnly = false;

function lockBanner() { return document.getElementById("lockBanner"); }

/** lock 非空且不是自己 → 只读;传 null 恢复可编辑 */
function setReadOnly(lock) {
  readOnly = Boolean(lock) && lock.mine !== true;
  const banner = lockBanner();
  if (banner) {
    banner.hidden = !readOnly;
    if (readOnly) {
      banner.textContent = "🔒 " + (lock.name || "另一位老师") +
        " 正在编辑这份图谱,你当前只能浏览。对方保存或退出后,点「放弃未保存修改并重新加载」即可开始编辑。";
    }
  }
  const saveBtn = $("saveBtn");
  const addBtn = $("addEntityBtn");
  if (saveBtn) saveBtn.disabled = readOnly;
  if (addBtn) addBtn.disabled = readOnly;
}

async function claimLock() {
  if (!VERSION_MODE || !BOOK_ID) return;
  try {
    const resp = await fetch(API_ROOT + "/lock", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ bookId: BOOK_ID }),
    });
    const data = await resp.json().catch(() => null);
    if (resp.ok && data && data.ok) {
      setReadOnly(data.lock && data.lock.mine === false ? data.lock : null);
      startLockHeartbeat();
      return;
    }
    if (resp.status === 409) {
      // 别人正在编辑:只读;等对方释放后重新加载即可
      setReadOnly((data && data.lock) || { name: "另一位老师" });
    }
  } catch (_) {
    // 服务不可用时不锁死编辑器:保存时服务端还会再拦一次
  }
}

function startLockHeartbeat() {
  if (readOnly || lockTimer) return;
  lockTimer = setInterval(async () => {
    try {
      const resp = await fetch(API_ROOT + "/lock/heartbeat", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ bookId: BOOK_ID }),
      });
      const data = await resp.json().catch(() => null);
      if (resp.status === 409) {
        stopLockHeartbeat();
        setReadOnly((data && data.lock) || { name: "另一位老师" });
      }
    } catch (_) { /* 心跳失败:锁会在租约到期后自动失效,不打扰用户 */ }
  }, 30000);
}

function stopLockHeartbeat() {
  if (lockTimer) { clearInterval(lockTimer); lockTimer = null; }
}

/** 只释放自己持有的锁;只读状态下绝不删别人的锁 */
function releaseLock() { if (window.__TEXTBOOK_BOOK_ID__) return;
  stopLockHeartbeat();
  if (!VERSION_MODE || !BOOK_ID || readOnly) return;
  try {
    fetch(API_ROOT + "/lock?bookId=" + encodeURIComponent(BOOK_ID), {
      method: "DELETE",
      keepalive: true,
    }).catch(() => {});
  } catch (_) { /* 关闭页面时失败可忽略:租约会自动过期 */ }
}
window.addEventListener("pagehide", releaseLock);

function computeDerivedGraphCodes(graph, catalog) {
  if (!graph || !Array.isArray(graph.entities)) return graph;
  const entities = graph.entities;
  const relations = graph.relations || [];
  const bookCode =
    (graph.metadata && graph.metadata.entity_code_scheme && graph.metadata.entity_code_scheme.book_code) ||
    (BOOK_ID ? "B" + BOOK_ID.slice(-4) : "BK01");

  const lessonUnit = new Map();
  for (const u of (catalog && catalog.units) || []) {
    for (const l of u.lessons || []) {
      if (l.lessonId && u.unitId) lessonUnit.set(String(l.lessonId), String(u.unitId));
    }
  }

  const toBig = (v) => {
    const s = String(v == null || v === "" ? "0" : v).trim();
    return /^[+-]?\d+$/.test(s) ? BigInt(s) : 0n;
  };
  const cmpNum = (a, b) => {
    const l = toBig(a), r = toBig(b);
    return l < r ? -1 : l > r ? 1 : 0;
  };
  const cmpLoc = (a, b) => {
    for (let i = 0; i < a.length; i++) {
      const d = cmpNum(a[i], b[i]);
      if (d !== 0) return d;
    }
    return 0;
  };
  const attrVals = (e, label) => {
    const out = [];
    for (const a of e.attributes || []) {
      if (!a || a.label !== label || a.text == null) continue;
      const v = String(a.text);
      if (!out.includes(v)) out.push(v);
    }
    return out;
  };

  const SOURCE_RE = /(?:^|\/)(\d+)_(\d+)_(\d+)\.md(?:#part\d+)?$/;
  const inferred = new Map();
  const pushInf = (id, loc) => {
    const k = String(id);
    if (!inferred.has(k)) inferred.set(k, new Set());
    inferred.get(k).add(loc.join("|"));
  };
  for (const r of relations) {
    for (const src of r.sources || []) {
      const m = SOURCE_RE.exec(String(src));
      if (!m) continue;
      const loc = [m[1], m[2], m[3]];
      pushInf(r.source_id, loc);
      pushInf(r.target_id, loc);
    }
  }

  const locById = new Map();
  const allLocs = [];
  for (const e of entities) {
    const tbs = attrVals(e, "textbookId");
    const units = attrVals(e, "unitId");
    const lessons = attrVals(e, "lessonId");
    const tb = tbs[0] || "";
    const direct = new Set();
    if (units.length && lessons.length) {
      if (units.length === lessons.length) units.forEach((u, i) => direct.add([tb, u, lessons[i]].join("|")));
      else if (units.length === 1) lessons.forEach((l) => direct.add([tb, units[0], l].join("|")));
      else if (lessons.length === 1) units.forEach((u) => direct.add([tb, u, lessons[0]].join("|")));
    }
    let locs = [];
    if (direct.size) {
      locs = [...direct].map((s) => s.split("|")).sort(cmpLoc);
    } else {
      const fromRel = [...(inferred.get(String(e.id)) || [])];
      if (fromRel.length) {
        locs = fromRel.map((s) => s.split("|")).sort(cmpLoc);
      } else if (lessons.length) {
        const derived = new Set();
        for (const l of lessons) {
          const u = lessonUnit.get(String(l));
          if (u) derived.add([tb, u, String(l)].join("|"));
        }
        locs = [...derived].map((s) => s.split("|")).sort(cmpLoc);
      }
    }
    locById.set(String(e.id), locs);
    for (const loc of locs) allLocs.push(loc);
  }

  const unitIds = [...new Set(allLocs.map((l) => l[1]))].sort(cmpNum);
  const chapterByUnit = new Map(unitIds.map((u, i) => [u, i + 1]));
  const sectionByLesson = new Map();
  for (const u of unitIds) {
    const ls = [...new Set(allLocs.filter((l) => l[1] === u).map((l) => l[2]))].sort(cmpNum);
    ls.forEach((l, i) => sectionByLesson.set(u + "|" + l, i + 1));
  }

  const counters = new Map();
  const textById = new Map();
  for (const e of entities) {
    textById.set(String(e.id), e.text || "");
    const locs = locById.get(String(e.id)) || [];
    if (!locs.length) continue;
    const primary = locs[0];
    const pk = primary[1] + "|" + primary[2];
    const kpNo = (counters.get(pk) || 0) + 1;
    counters.set(pk, kpNo);
    const ch = chapterByUnit.get(primary[1]) || 0;
    const sec = sectionByLesson.get(pk) || 0;
    e.code = bookCode + "-C" + String(ch).padStart(2, "0") + "-S" + String(sec).padStart(2, "0") + "-KP" + String(kpNo).padStart(3, "0");
    e.book_code = bookCode;
    e.chapter_no = ch;
    e.section_no = sec;
    e.knowledge_no = kpNo;
    e.location_codes = locs.map(([tId, uId, lId]) => ({
      textbook_id: tId,
      unit_id: uId,
      lesson_id: lId,
      chapter_no: chapterByUnit.get(uId) || 0,
      section_no: sectionByLesson.get(uId + "|" + lId) || 0,
    }));
  }
  for (const r of relations) {
    if (!r.source_text) r.source_text = textById.get(String(r.source_id)) || "";
    if (!r.target_text) r.target_text = textById.get(String(r.target_id)) || "";
  }
  return graph;
}

async function loadGraph(silent) {
  let data;
  if (window.__TEXTBOOK_BOOK_ID__) {
    const authHeaders = window.__TEXTBOOK_TOKEN__ ? { "X-Access-Token": window.__TEXTBOOK_TOKEN__ } : {};
    const [gResp, bResp] = await Promise.all([
      fetch("/jeecgboot/airag/textbook/graph/data?bookId=" + encodeURIComponent(BOOK_ID) + "&_t=" + Date.now(), { cache: "no-store", headers: authHeaders }),
      fetch("/jeecgboot/airag/textbook/content/book?bookId=" + encodeURIComponent(BOOK_ID), { cache: "no-store", headers: authHeaders }).catch(() => null),
    ]);
    if (!gResp.ok) { toast("加载图谱失败（HTTP " + gResp.status + "）", false); return false; }
    const gJson = await gResp.json();
    const g = (gJson && gJson.result) ? gJson.result : gJson;
    let catalog = null;
    if (bResp && bResp.ok) {
      try {
        const bJson = await bResp.json();
        const bookRes = bJson && bJson.result ? bJson.result : null;
        const rawCat = bookRes && bookRes.catalog ? bookRes.catalog : null;
        const rawUnits = rawCat && Array.isArray(rawCat.unitList) ? rawCat.unitList : [];
        if (rawUnits.length) {
          catalog = {
            bookName: (bookRes && bookRes.title) || (rawCat && (rawCat.name || rawCat.title)) || "",
            units: rawUnits.map((u) => {
              const uTitle = [u.serialName, u.title].map(s => String(s || "").trim()).filter(Boolean).join(" ") || String(u.name || "").trim();
              return {
                unitId: String(u.id || u.unitId || ""),
                title: uTitle,
                lessons: (u.lessonList || []).map((l) => {
                  const lTitle = [l.serialName, l.title].map(s => String(s || "").trim()).filter(Boolean).join(" ") || String(l.name || "").trim();
                  return {
                    lessonId: String(l.id || l.lessonId || ""),
                    title: lTitle,
                  };
                }),
              };
            }),
          };
        }
      } catch (_) {}
    }
    const graphObj = computeDerivedGraphCodes(
      { metadata: g.metadata || {}, entities: g.entities || [], relations: g.relations || [] },
      catalog
    );
    data = {
      graph: graphObj,
      fingerprint: "v" + (g.docVersion || 0),
      docVersion: Number(g.docVersion || 0),
      capabilities: { ops: true },
      catalog,
    };
  } else {
    const resp = await fetch(apiUrl(), { cache: "no-store" });
    if (!resp.ok) { toast("加载图谱失败（HTTP " + resp.status + "）", false); return false; }
    data = await resp.json();
  }
  setFocusMode(false);
  state.graph = data.graph;
  state.fingerprint = data.fingerprint;
  state.baseline = cloneGraph(data.graph);
  state.opsMode = Boolean(data.capabilities && data.capabilities.ops);
  $("saveBtn").textContent = saveBtnLabel();
  state.docVersion = Number(data.docVersion || 0);
  state.catalog = data.catalog || null;
  buildCatalogIndex();
  state.conflicts.clear();
  // 服务端返回的锁:别人持有时直接进入只读
  if (data.lock) setReadOnly(data.lock);
  state.dirty = false;
  entityPage = 0;
  renderVersionInfo();
  markClean();
  renderAll();
  notifyHost("loaded", {
    version: CURRENT_VERSION,
    entityCount: state.graph.entities.length,
    relationCount: state.graph.relations.length,
    fingerprint: state.fingerprint,
  });
  if (!silent) toast("已加载 " + state.graph.entities.length + " 个实体、" + state.graph.relations.length + " 条关系", true);
  return true;
}
function saveBtnLabel() {
  return state.opsMode ? "保存修改" : (VERSION_MODE ? "保存为新版本" : "保存全部修改");
}
/* ---------------- 变更集（多人协同） ---------------- */
// 只有这些字段是可编辑的；code / location_codes / source_text 等派生字段由服务端重算
const EDITABLE_ENTITY_FIELDS = ["id", "text", "label", "normalized_name", "description", "attributes"];
const EDITABLE_RELATION_FIELDS = ["id", "source_id", "target_id", "text", "label", "sources"];

function cloneGraph(graph) {
  if (!graph) return null;
  try {
    return structuredClone(graph);
  } catch (_) {
    return JSON.parse(JSON.stringify(graph));
  }
}
/** 键顺序无关的序列化，避免同一份内容因为字段顺序不同被当成修改 */
function stableStringify(value) {
  if (value === null || typeof value !== "object") return JSON.stringify(value);
  if (Array.isArray(value)) return "[" + value.map(stableStringify).join(",") + "]";
  const keys = Object.keys(value).sort();
  return "{" + keys.map(k => JSON.stringify(k) + ":" + stableStringify(value[k])).join(",") + "}";
}
function pickFields(item, fields) {
  const out = {};
  for (const key of fields) if (item && item[key] !== undefined) out[key] = item[key];
  return out;
}
function sameContent(a, b, fields) {
  return stableStringify(pickFields(a, fields)) === stableStringify(pickFields(b, fields));
}
/**
 * 对比加载时的快照和当前图谱，生成交给服务端的变更集。
 * 只提交真正改过的条目，别人改的节点不会被我覆盖。
 * 被删除的实体不再单独为它的关系发删除请求：服务端会级联墓碑。
 */
function diffGraph(baseline, current) {
  const ops = [];
  if (!baseline || !current) return ops;
  const beforeEntities = new Map((baseline.entities || []).map(e => [e.id, e]));
  const beforeRelations = new Map((baseline.relations || []).map(r => [r.id, r]));
  const currentEntities = new Map((current.entities || []).map(e => [e.id, e]));
  const removedEntities = new Set();
  for (const id of beforeEntities.keys()) if (!currentEntities.has(id)) removedEntities.add(id);

  for (const entity of current.entities || []) {
    const previous = beforeEntities.get(entity.id);
    const payload = pickFields(entity, EDITABLE_ENTITY_FIELDS);
    if (!previous) { ops.push({ kind: "entity.upsert", entity: payload }); continue; }
    if (!sameContent(previous, entity, EDITABLE_ENTITY_FIELDS)) {
      ops.push({ kind: "entity.upsert", entity: payload, rev: previous._rev });
    }
  }
  for (const id of removedEntities) {
    ops.push({ kind: "entity.delete", id, rev: beforeEntities.get(id)._rev });
  }

  for (const relation of current.relations || []) {
    // 端点已被删除的关系由服务端级联处理，没必要也不应该单独提交
    if (removedEntities.has(relation.source_id) || removedEntities.has(relation.target_id)) continue;
    const previous = beforeRelations.get(relation.id);
    const payload = pickFields(relation, EDITABLE_RELATION_FIELDS);
    if (!previous) { ops.push({ kind: "relation.upsert", relation: payload }); continue; }
    if (!sameContent(previous, relation, EDITABLE_RELATION_FIELDS)) {
      ops.push({ kind: "relation.upsert", relation: payload, rev: previous._rev });
    }
  }
  const currentRelationIds = new Set((current.relations || []).map(r => r.id));
  for (const [id, previous] of beforeRelations.entries()) {
    if (removedEntities.has(previous.source_id) || removedEntities.has(previous.target_id)) continue;
    if (currentRelationIds.has(id)) continue;
    ops.push({ kind: "relation.delete", id, rev: previous._rev });
  }
  return ops;
}
/**
 * 构造保存请求体。故意写成"只依赖入参"的纯函数，方便测试直接调用，
 * 避免客户端与服务端的请求格式再次走偏。
 * - versionMode=true（项目 dev 中间件）：服务端需要 bookId 定位书籍、version 定位基准版本
 * - versionMode=false（本目录的 editor_server.py）：直接提交整份 graph
 * - opsMode=true（数据库行级存储）：只提交变更集，服务端按行做乐观锁
 */
function buildSavePayload(ctx) {
  if (!ctx.versionMode) return ctx.graph;
  if (ctx.opsMode) {
    return {
      bookId: ctx.bookId,
      version: ctx.version,
      ops: ctx.ops || [],
      docVersion: ctx.docVersion || 0,
    };
  }
  return {
    bookId: ctx.bookId,
    graph: ctx.graph,
    version: ctx.version,
    fingerprint: ctx.fingerprint,
  };
}
async function saveAll() {
  if (saving) return;
  const ops = state.opsMode ? diffGraph(state.baseline, state.graph) : null;
  if (state.opsMode && ops.length === 0) {
    toast("没有需要保存的修改", true);
    markClean();
    return;
  }
  saving = true;
  $("saveBtn").disabled = true;
  $("saveBtn").textContent = "保存中…";
  try {
    const payload = buildSavePayload({
      versionMode: VERSION_MODE,
      opsMode: state.opsMode,
      bookId: BOOK_ID,
      graph: state.graph,
      version: CURRENT_VERSION,
      fingerprint: state.fingerprint,
      ops,
      docVersion: state.docVersion,
    });
    let resp, data = null;
    if (window.__TEXTBOOK_BOOK_ID__) {
      const authHeaders = window.__TEXTBOOK_TOKEN__ ? { "X-Access-Token": window.__TEXTBOOK_TOKEN__ } : {};
      resp = await fetch("/jeecgboot/airag/textbook/graph/save", {
        method: "POST",
        headers: Object.assign({ "Content-Type": "application/json" }, authHeaders),
        body: JSON.stringify({
          bookId: BOOK_ID,
          ops: ops || [],
          docVersion: state.docVersion || 0,
        }),
      });
      try {
        const raw = await resp.json();
        if (raw && raw.code === 409) {
          resp = { ok: false, status: 409 };
          data = {
            ok: false,
            code: (raw.result && raw.result.code) || "GRAPH_EDIT_CONFLICT",
            error: raw.message || "保存冲突：部分条目已被其他人修改",
            conflicts: (raw.result && raw.result.conflicts) || [],
          };
        } else if (resp.ok && raw && raw.success !== false) {
          const r = raw.result || {};
          const mergedGraph = r.graph ? computeDerivedGraphCodes(r.graph, state.catalog) : computeDerivedGraphCodes(state.graph, state.catalog);
          data = {
            ok: true,
            graph: mergedGraph,
            fingerprint: "v" + (r.docVersion || (state.docVersion + 1)),
            docVersion: r.docVersion || (state.docVersion + 1),
            applied: r.applied != null ? r.applied : (ops ? ops.length : 0),
            entity_count: r.entityCount ?? mergedGraph.entities.length,
            relation_count: r.relationCount ?? mergedGraph.relations.length,
            storage: "database",
            saved_at: new Date().toLocaleTimeString("zh-CN"),
          };
        } else {
          data = { ok: false, error: (raw && raw.message) || "保存失败" };
        }
      } catch (_) {}
    } else {
      resp = await fetch(apiUrl(), {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-Graph-Fingerprint": state.fingerprint },
        body: JSON.stringify(payload),
      });
      try { data = await resp.json(); } catch (_) { /* 非 JSON 响应 */ }
    }
    if (resp.ok && data && data.ok) {
      state.graph = data.graph;
      state.fingerprint = data.fingerprint;
      state.baseline = cloneGraph(data.graph);
      if (data.doc_version || data.docVersion) state.docVersion = Number(data.doc_version || data.docVersion);
      state.conflicts.clear();
      const savedAtText = "最后保存: " + (data.saved_at || "").replace(/^(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})$/, "$1-$2-$3 $4:$5:$6");
      // 版本模式：每次保存都会生成新版本，随后续保存都以新版本为基准
      // 数据库模式例外：始终读 current（其他人的提交也在里面），不能切到个人快照文件
      if (VERSION_MODE && data.version && data.storage !== "database") {
        CURRENT_VERSION = data.version;
        syncVersionInUrl();
      }
      renderVersionInfo();
      markClean(savedAtText);
      renderAll();
      if (state.opsMode) {
        toast("已保存 " + (data.applied != null ? data.applied + " 项修改" : "修改") + "（多人协同，其他人刷新即可看到）", true);
      } else if (VERSION_MODE) {
        toast("已保存为新版本 " + (data.version || "") + "（已重算实体编码，当前版本 graph.json 未被改动）", true);
      } else {
        toast("保存成功！已备份 " + (data.backup || "") + "，并已重算实体编码。", true);
      }
      notifyHost("saved", {
        version: data.version || CURRENT_VERSION,
        baseVersion: data.base_version || "",
        entityCount: data.entity_count,
        relationCount: data.relation_count,
        savedAt: savedAtText,
        storage: data.storage || "",
        applied: data.applied == null ? null : data.applied,
      });
    } else {
      if (resp.status === 409 && data && data.code === "GRAPH_EDIT_LOCKED") {
        setReadOnly((data && data.lock) || { name: "另一位老师" });
        toast((data && data.error) || "图谱已被其他人锁定", false);
        return;
      }
      if (resp.status === 409 && data && data.code === "GRAPH_EDIT_CONFLICT") {
        // 只有发生冲突的条目需要重新加载；其余修改仍在本地，可稍后重试
        state.conflicts = new Set((data.conflicts || []).map(c => c.id));
        renderAll();
        const names = (data.conflicts || []).slice(0, 5).map(c => c.id.slice(0, 8)).join("、");
        toast((data.error || "保存冲突") + "\n冲突条目已用红色标出：" + names +
          ((data.conflicts || []).length > 5 ? " 等" : "") +
          "\n可以先复制自己的修改，再点「放弃未保存修改并重新加载」后重做这些条目。", false);
        return;
      }
      const err = (data && data.error) || ("HTTP " + resp.status);
      toast(resp.status === 409
        ? err + "\n（图谱在别处被修改过，请点击“放弃未保存修改并重新加载”获取最新数据）"
        : "保存失败：" + err, false);
    }
  } catch (error) {
    toast("保存失败：" + error.message, false);
  } finally {
    saving = false;
    $("saveBtn").disabled = false;
    $("saveBtn").textContent = saveBtnLabel();
  }
}

/* ---------------- 事件绑定 ---------------- */
window.addEventListener("beforeunload", e => {
  if (state.dirty) { e.preventDefault(); e.returnValue = ""; }
});
$("entitySearch").oninput = () => { entityPage = 0; renderEntities(); renderMindMap(); };
$("entityTypeFilter").onchange = () => { entityPage = 0; renderEntities(); renderMindMap(); };
$("entityCourseFilter").onchange = () => { entityPage = 0; renderEntities(); renderMindMap(); };
document.querySelector("#panelEntity thead").addEventListener("click", e => {
  const th = e.target.closest("th.sortable");
  if (!th) return;
  const key = th.dataset.sort;
  if (entitySort.key === key) entitySort.dir *= -1;
  else { entitySort.key = key; entitySort.dir = 1; }
  entityPage = 0;
  renderEntities();
});
$("addEntityBtn").onclick = () => openEntityModal(null);
function handleEntityAction(act, id) {
  if (act === "edit") openEntityModal(id);
  if (act === "rels") openRelDrawer(id);
  if (act === "del") deleteEntity(id);
}
$("entityRows").onclick = e => {
  const btn = e.target.closest("button[data-act]");
  if (!btn) return;
  handleEntityAction(btn.dataset.act, btn.dataset.id);
};
$("viewSwitch").addEventListener("click", e => {
  const btn = e.target.closest("button[data-view]");
  if (btn) setViewMode(btn.dataset.view);
});
$("mapSide").addEventListener("click", e => {
  const lesson = e.target.closest("[data-lesson]");
  if (lesson) { selectLesson(lesson.dataset.lesson); return; }
  const head = e.target.closest('[data-toggle="unit"]');
  if (head) {
    const key = head.dataset.key || "";
    if (closedUnits.has(key)) closedUnits.delete(key); else closedUnits.add(key);
    renderMindMap();
  }
});
$("focusModeBtn").onclick = () => setFocusMode(!focusMode);
window.addEventListener("keydown", e => {
  if (e.key === "Escape" && focusMode) setFocusMode(false);
});
$("mapOuterToggle").onclick = () => setOuterNodesVisible(!showOuterNodes);
$("mindMap").addEventListener("mouseover", e => {
  const node = e.target.closest(".mm-node");
  if (node && node.dataset.kind !== "root") highlightLessonNode(node.dataset.id, true);
});
$("mindMap").addEventListener("mouseout", e => {
  const node = e.target.closest(".mm-node");
  if (!node || node.dataset.kind === "root") return;
  const to = e.relatedTarget && e.relatedTarget.closest ? e.relatedTarget.closest(".mm-node") : null;
  if (to === node) return;
  highlightLessonNode(node.dataset.id, false);
});
$("mindMap").onclick = e => {
  const btn = e.target.closest("button[data-act]");
  if (btn) {
    if (btn.dataset.act === "goto") { focusEntity(btn.dataset.id); return; }
    handleEntityAction(btn.dataset.act, btn.dataset.id);
    return;
  }
  const mmNode = e.target.closest(".mm-node");
  if (mmNode) {
    const kind = mmNode.dataset.kind;
    if (kind === "outer") { focusEntity(mmNode.dataset.id); return; }
    if (kind === "leaf") { focusMindBranch(mmNode.dataset.id); return; }
    if (kind === "branch") {
      const box = mmNode.closest(".lesson-graph");
      const key = (box ? box.dataset.mind || "" : "") + "|" + mmNode.dataset.id;
      if (collapsedMindBranches.has(key)) collapsedMindBranches.delete(key);
      else collapsedMindBranches.add(key);
      renderMindMap();
      return;
    }
  }
  const toggle = e.target.closest(".mind-toggle");
  if (!toggle) return;
  const key = toggle.dataset.key || "";
  if (toggle.dataset.toggle === "unit") {
    if (closedUnits.has(key)) closedUnits.delete(key); else closedUnits.add(key);
  } else if (toggle.dataset.toggle === "lesson") {
    if (openLessons.has(key)) openLessons.delete(key); else openLessons.add(key);
  } else if (toggle.dataset.toggle === "orphans") {
    orphansOpen = !orphansOpen;
  }
  renderMindMap();
};
$("relDrawerBody").onclick = e => {
  // 先检查是否点击 ego 节点
  const egoNode = e.target.closest(".ego-node[data-eid]");
  if (egoNode && egoNode.dataset.eid) {
    openRelDrawer(egoNode.dataset.eid);
    return;
  }
  const btn = e.target.closest("button[data-dact]");
  if (!btn) return;
  if (btn.dataset.dact === "edit") openRelationModal(btn.dataset.id);
  if (btn.dataset.dact === "del") deleteRelation(btn.dataset.id);
};
$("relDrawerClose").onclick = closeRelDrawer;
$("relDrawerMask").onclick = closeRelDrawer;
$("relDrawerAdd").onclick = () => { if (drawerEntityId) openRelationModal(null, drawerEntityId, true, true); };
$("fText").addEventListener("input", () => {
  if (normSync) $("fNorm").value = $("fText").value;
});
$("fNorm").addEventListener("input", () => { normSync = false; });
$("addAttrBtn").onclick = () => addAttrRow("", "");
$("addSourceBtn").onclick = () => addSourceRow("");
$("entityCancel").onclick = closeEntityModal;
$("entitySave").onclick = saveEntityModal;
$("relationCancel").onclick = closeRelationModal;
$("relationSave").onclick = saveRelationModal;
setupMultiPicker($("fSource"), $("fSourceList"), pickerState.source, $("fSourceChips"));
setupMultiPicker($("fTarget"), $("fTargetList"), pickerState.target, $("fTargetChips"));
document.querySelectorAll('input[name="relDir"]').forEach(radio => {
  radio.addEventListener("change", () => {
    const node = drawerEntityId ? entityById(drawerEntityId) : null;
    applyRelDirection(null, node, radio.value, true);
  });
});
setupCombo($("fLabel"), $("fLabelList"), () => entityLabelOpts);
setupCombo($("fRelLabel"), $("fRelLabelList"), () => relationLabelOpts);
document.querySelectorAll(".overlay").forEach(ov => {
  ov.addEventListener("mousedown", e => { if (e.target === ov) ov.classList.remove("open"); });
});
$("saveBtn").onclick = saveAll;
$("reloadBtn").onclick = async () => {
  if (state.dirty && !confirm("有未保存的修改，确定放弃并重新加载？")) return;
  setReadOnly(null);
  await loadGraph(false);
  // 重新加载也是一次「再试一次拿锁」:如果对方已经离开,这里就能恢复编辑
  await claimLock();
};

// 宿主页面切换版本时，无需重建 iframe：直接通知本页重新加载指定版本。
// 只接受同源父窗口的消息，避免任意页面通过 postMessage 触发版本切换/加载。
window.addEventListener("message", (event) => {
  if (!EMBEDDED || event.origin !== location.origin || event.source !== window.parent) return;
  const data = event.data;
  if (!data || typeof data !== "object") return;
  if (data.type === "graph-editor:open-version") {
    if (state.dirty && !confirm("有未保存的修改，确定放弃并切换到版本 " + data.version + "？")) return;
    CURRENT_VERSION = data.version || "current";
    syncVersionInUrl();
    loadGraph(false);
  }
});

$("saveBtn").textContent = saveBtnLabel();
setViewMode(viewMode);
renderVersionInfo();
loadGraph(true).then(claimLock);
</script>
</body>
</html>
