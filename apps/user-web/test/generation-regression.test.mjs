import { workSettings, imageMime, imageExtension, draftFromWork } from '../src/work-image.js';
import * as localeRuntime from '../src/i18n.js';
import * as submissionCard from '../src/submission-card.js';
import { modeFor, promptUsage, quoteInput } from '../src/generation-selection.js';
import {isVideo} from '../src/video-selection.js';
import { newGenerationDraft, draftFromTask, requestedSize, priceTier, estimatedPoints, IMAGE_RATIOS, IMAGE_RESOLUTIONS, IMAGE_QUALITIES, IMAGE_COUNTS, IMAGE_FORMATS } from '../src/generation-parameters.js';
await localeRuntime.setLocale('zh-CN');
// Isolated tests of the actual UI handlers. No browser account, real API or model calls.
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import assert from 'node:assert/strict';

const source = readFileSync(new URL('../src/user-interface.js', import.meta.url), 'utf8');
function excerpt(start, end) {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  assert.ok(from >= 0 && to > from, start);
  return source.slice(from, to);
}
function handler(start, end, context) {
  const code = excerpt(start, end);
  return runInNewContext(`(${code.trim()})`, {...localeRuntime, ...context});
}

function fakeElement(initial = {}) {
  const node = {
    dataset: {},
    className: '',
    classList: {
      contains(name) { return node.className.split(/\s+/).includes(name); },
      toggle(name, enabled) {
        const classes = new Set(String(node.className || '').split(/\s+/).filter(Boolean));
        if (enabled) classes.add(name); else classes.delete(name);
        node.className = [...classes].join(' ');
      },
      add(name) { this.toggle(name, true); },
      remove(name) { this.toggle(name, false); }
    },
    children: [],
    parentNode: null,
    style: { setProperty(name,value) { this[name]=value; } },
    clientWidth: 0,
    textContent: '',
    append(...items) { for (const item of items) { item.parentNode = node; node.children.push(item); } },
    prepend(...items) { for (const item of items.reverse()) { item.parentNode = node; node.children.unshift(item); } },
    appendChild(item) { node.append(item); return item; },
    replaceChildren(...items) { node.children = []; node.append(...items); },
    remove() { node.removed = true; if (node.parentNode) node.parentNode.children = node.parentNode.children.filter(item => item !== node); },
    removeAttribute(name) { delete node[name]; },
    setAttribute(name, value) { node[name] = value; },
    querySelector(selector) { return node.querySelectorAll(selector)[0] || null; },
    querySelectorAll(selector) {
      if (selector.includes(',')) return selector.split(',').flatMap(part => node.querySelectorAll(part.trim()));
      const matches = [];
      const visit = current => {
        if (selector.startsWith('.') && String(current.className || '').split(/\s+/).includes(selector.slice(1))) matches.push(current);
        else if (selector.startsWith('[')) {
          const match = selector.match(/^\[([^=]+)="([^"]+)"\]$/);
          if (match) {
            const key = match[1].startsWith('data-')
              ? match[1].slice(5).replace(/-([a-z])/g, (_, letter) => letter.toUpperCase())
              : match[1];
            if (current[key] === match[2] || current.dataset?.[key] === match[2]) matches.push(current);
          }
        }
        for (const child of current.children || []) visit(child);
      };
      visit(node);
      return matches;
    },
    scrollIntoView() {},
    getBoundingClientRect() { return { width: 0 }; },
    ...initial
  };
  Object.defineProperty(node, 'innerHTML', {
    get: () => node._innerHTML || '',
    set: value => {
      node._innerHTML = String(value ?? '');
      if (node.tagName === 'article') {
        node.children = [];
        for (const className of ['task-prompt', 'status-line', 'progress-bar', 'progress-meta', 'progress-percent', 'generation-placeholders']) {
          if (!node._innerHTML.includes(`class="${className}`)) continue;
          const child = fakeElement({ className });
          if (className === 'task-prompt' && node._innerHTML.includes('task-prompt-text')) {
            child.append(fakeElement({ className: 'task-prompt-text' }), fakeElement({ className: 'task-params' }));
          }
          node.append(child);
        }
      } else if (String(node.className).split(/\s+/).includes('task-prompt') && node._innerHTML.includes('task-prompt-text')) {
        node.children = [fakeElement({ className: 'task-prompt-text' }), fakeElement({ className: 'task-params' })];
        node.children.forEach(child => { child.parentNode = node; });
      }
    }
  });
  return node;
}

function layoutFixture() {
  let resize;
  class ResizeObserver {
    constructor(callback) { resize = callback; }
    observe() {}
    disconnect() { resize = () => {}; }
  }
  const events = new EventTarget();
  const controller = new AbortController();
  const timeline = fakeElement({ clientHeight: 740, scrollTop: 200.5, lastElementChild: {},
    addEventListener: events.addEventListener.bind(events) });
  Object.defineProperty(timeline, 'scrollHeight', {
    get() { return 800 + parseInt(this.style['--composer-height']); }
  });
  timeline.style.setProperty('--composer-height', '142px');
  const composer = fakeElement({ offsetHeight: 245, parentElement: fakeElement() });
  const detail = fakeElement({ className: 'detail-layout' });
  const document = fakeElement();
  document.append(detail);
  const observe = handler('function observeComposerSpace(', '// Interaction controller', { ResizeObserver, document });
  observe(timeline, composer, controller.signal);
  return { timeline, composer, detail, resize: () => resize(), events, controller };
}

test('the compact composer releases space after an upload notice and sizes the detail view independently', () => {
  const { timeline, composer, detail, resize } = layoutFixture();
  resize();
  composer.offsetHeight = 165;
  resize();
  assert.equal(timeline.style['--composer-height'], '165px');
  assert.equal(timeline.scrollTop, timeline.scrollHeight - timeline.clientHeight);

  composer.classList.add('detail-composer');
  composer.offsetHeight = 251;
  resize();
  assert.equal(detail.style['--quick-height'], '251px');
  assert.equal(timeline.style['--composer-height'], '165px');
  composer.classList.remove('detail-composer');
  composer.offsetHeight = 287;
  resize();
  assert.equal(timeline.style['--composer-height'], '287px');
  assert.equal(timeline.scrollTop, timeline.scrollHeight - timeline.clientHeight);
  assert.equal(detail.style['--quick-height'], '251px');
});

test('a growing composer keeps the last actions above it, even on fractional scroll positions', () => {
  const { timeline, composer, resize, events } = layoutFixture();
  resize();
  assert.equal(timeline.style['--composer-height'], '245px');
  assert.equal(timeline.scrollTop, 305);
  timeline.scrollTop = 90;
  events.dispatchEvent(new Event('scroll'));
  composer.offsetHeight = 160;
  resize();
  events.dispatchEvent(new Event('load'));
  assert.equal(timeline.style['--composer-height'], '160px');
  assert.equal(timeline.scrollTop, 90, 'reading earlier results does not jump back to the end');
});

test('viewport reflow and late images follow the end, but never across conversations', () => {
  const { timeline, resize, events } = layoutFixture();
  events.dispatchEvent(new Event('scroll'));
  timeline.clientHeight = 600;
  events.dispatchEvent(new Event('scroll'));
  resize();
  assert.equal(timeline.scrollTop, 445);
  timeline.clientHeight = 500;
  events.dispatchEvent(new Event('load'));
  assert.equal(timeline.scrollTop, 545);
  timeline.lastElementChild = {};
  timeline.scrollTop = 0;
  resize();
  events.dispatchEvent(new Event('load'));
  assert.equal(timeline.scrollTop, 0);
});

test('the centered new conversation and hidden generation page never force a scroll', () => {
  const { timeline, composer, resize, controller } = layoutFixture();
  composer.parentElement.classList.add('is-empty');
  resize();
  composer.offsetHeight = 0;
  resize();
  controller.abort();
  composer.offsetHeight = 400;
  resize();
  assert.equal(timeline.style['--composer-height'], '245px');
  assert.equal(timeline.scrollTop, 200.5);
});

test('historical drafts and new conversations keep the studio estimate independent of the account balance', () => {
  const state = { creditsRemaining:100, creditsTotal:100,
    draft:draftFromTask({prompt:'保持原文\n  包括空格', resolution:'4K', imageCount:3}) };
  const nodes = {};
  const document = {documentElement:{lang:'zh-CN'},getElementById(id) {
    return nodes[id] ??= fakeElement();
  }};
  let refreshCount = 0;
  const updateQuota = handler('function updateQuota(', 'function syncAccountState(', {
    personalHome: { syncCredits() { refreshCount++; } }
  });
  const quote = {result:{price:{total:60}}};
  const estimate = handler('function estimatedCostLabel(', 'async function chooseModel(', {
    state, video:()=>state.draft.mediaType==='video', quoteState:quote, pricingFailed:false, modelUnavailable:false, generationOptionsLoaded:true, generationAvailable:true
  });
  delete state.draft.requiresModelSelection;
  const apply = handler('function applyDraft(', 'const supported =', {
    document, state, video:()=>state.draft.mediaType==='video',directory:null, updateQuota, referencePreviewUrls:new Map(), updatePromptLengthHint(){}, syncSelection(){}, refreshReferences(){}
  });
  apply();
  assert.equal(nodes.generatePrompt.value, '保持原文\n  包括空格');
  assert.equal(refreshCount, 1);
  assert.equal(estimate(), '预计 60 点');
  state.draft = newGenerationDraft();
  quote.result.price.total = 10;
  apply();
  assert.equal(refreshCount, 2);
  assert.equal(estimate(), '预计 10 点');
  assert.doesNotMatch(source, /quotaCostHint/);
  assert.equal(nodes.generatePrompt.value, '');
});

test('reference transfer waits for capabilities and rejects a stale draft or disabled route', async () => {
  for (const mode of ['enabled','disabled','switched']) {
    const requests = [], files = [];
    const context = {...localeRuntime, imageMime, imageExtension, state:{draft:{}}, referenceImportRequest:null, generationOptionsLoaded:false,
      referenceImageAvailable:false, draftContextVersion:0, File, showToast(){}, renderParameterOptions(){}, scheduleQuote(){},
      loadGenerationOptions:async () => {
        context.referenceImageAvailable = mode !== 'disabled';
        if (mode === 'switched') context.draftContextVersion++;
        return true;
      },
      window:{fetch:async src => {
        requests.push(src);
        return {ok:true,blob:async () => new Blob(['RIFF0000WEBP'],{type:'image/webp'})};
      }},
      upload:{pending:false, upload(file) { files.push(file); this.pending = true; }}
    };
    await runInNewContext(excerpt('async function importPublicReference(', 'function pendingStorageKey(')
      + "\nimportPublicReference('/test.webp')", context);
    assert.deepEqual(requests, mode === 'enabled' ? ['/test.webp'] : []);
    assert.equal(files.length, mode === 'enabled' ? 1 : 0);
    assert.equal(context.referenceImportRequest, null);
    assert.equal(context.state.draft.importFailed, mode === 'disabled' ? '/test.webp' : undefined);
  }
});

test('uncertain results hide codes, failure progress and repeat actions, including after a running task', async () => {
  const article = fakeElement({className:'task'});
  const line = fakeElement({className:'status-line'});
  article.append(fakeElement({className:'task-created-at'}), fakeElement({className:'task-prompt'}), line);
  const update = handler('function updateTaskStatus(', 'function updateClipProgress(', {
    serverTasks: new Map(), document:{createElement: tag => fakeElement({tagName:tag})}, window:{}, Date,
    cssAspectRatio: () => '1 / 1', taskPromptMeta: () => '4K', updateTaskPromptLayout() {}, applyResultPreviewLayout() {}
  });
  const task = {id:'sample', prompt:'landscape', createdAt:new Date().toISOString(), imageCount:1, chargedPoints:0,
    failureReason:'upstream diagnostics', error_message:'SQLSTATE', requestId:'secret-debug'};
  try {
    for (const locale of ['zh-CN','en']) {
      await localeRuntime.setLocale(locale);
      for (const status of ['reconciliation_required','future_status','not_succeeded','constructor','<img src=x>',null,undefined,{}]) {
        article.append(fakeElement({className:'progress-bar'}),fakeElement({className:'progress-meta'}));
        assert.equal(update({...task,status:'running'},article),true);
        assert.equal(update({...task,status},article),false);
        assert.equal(article.querySelectorAll('.progress-bar,.progress-meta,.generation-placeholders,.task-actions').length,0);
        assert.ok(line.classList.contains('uncertain'));
        assert.ok(!line.classList.contains('processing') && !line.classList.contains('error'));
        assert.match(line.innerHTML,/data-lucide="info"/);
        assert.ok(line.innerHTML.includes(localeRuntime.t(status==='reconciliation_required'?'generation.awaitingResult':'generation.statusUnknown')));
        assert.doesNotMatch(line.innerHTML,/reconciliation_required|future_status|constructor|not_succeeded|<img|SQLSTATE|upstream|secret-debug|退回|refund|released/i);
      }
      update({...task,status:'failed'},article);
      assert.ok(line.classList.contains('error') && !line.classList.contains('uncertain'));
      assert.ok(line.innerHTML.includes(localeRuntime.t('generation.failedReleased')));
      assert.ok(article.querySelector('.task-actions'));
    }
  } finally { await localeRuntime.setLocale('zh-CN'); }
});

test('held tasks show a local deadline or manual review, then the exact release from the ledger', async () => {
  const article = fakeElement({className:'task'});
  const line = fakeElement({className:'status-line'});
  article.append(fakeElement({className:'task-created-at'}), fakeElement({className:'task-prompt'}), line);
  const update = handler('function updateTaskStatus(', 'function updateClipProgress(', {
    serverTasks:new Map(), document:{createElement: tag => fakeElement({tagName:tag})}, window:{}, Date,
    cssAspectRatio: () => '1 / 1', taskPromptMeta: () => '4K', updateTaskPromptLayout() {}, applyResultPreviewLayout() {}
  });
  const task = {id:'test', createdAt:new Date().toISOString(), prompt:'landscape', imageCount:2,
    status:'reconciliation_required', reservedPoints:40, chargedPoints:0, releasedPoints:0};
  try {
    for (const locale of ['zh-CN','en']) {
      await localeRuntime.setLocale(locale);
      assert.equal(localeRuntime.t('generation.failed'), locale === 'en' ? 'Failed' : '失败');
      for (const [when, expected] of [
        [null, /需要平台核对|needs review/],
        [new Date(Date.now()+900000).toISOString(), /预计.*\d{1,2}:\d{2}|until about.*\d{1,2}:\d{2}/],
        [new Date(Date.now()-1000).toISOString(), /比预计更长|longer than expected/]
      ]) {
        assert.equal(update({...task,reconciliationDeadline:when},article),true);
        assert.equal(article.dataset.operation,'待核对');
        assert.match(line.innerHTML,/40/);
        assert.match(line.innerHTML,expected);
        assert.match(line.innerHTML,/data-task-action="check"/);
        assert.equal(article.querySelector('.task-actions'),null);
        assert.doesNotMatch(line.innerHTML,/failed|reconciliation_required|已恢复可用|已退回|available again|refund/i);
      }
      update({...task,status:'failed'},article);
      assert.ok(line.innerHTML.includes(localeRuntime.t('generation.failedCheckHistory')));
      update({...task,status:'failed',releasedPoints:40},article);
      assert.equal(article.dataset.operation,'失败');
      assert.ok(line.innerHTML.includes(localeRuntime.t('generation.failedAmount',{p0:40})));
      assert.doesNotMatch(line.innerHTML,/data-task-action="check"/);
      assert.match(article.querySelector('.task-actions').innerHTML,/data-task-action="delete"/);
      update({...task,status:'partially_succeeded',chargedPoints:15,releasedPoints:25},article);
      assert.ok(line.innerHTML.includes(localeRuntime.t('generation.partialAmounts',{p0:15,p1:25})));
    }
  } finally { await localeRuntime.setLocale('zh-CN'); }
});

for (const status of ['succeeded','partially_succeeded','failed','rejected','cancelled','running','queued','reviewing']) {
  test(`status ${status}: terminal actions replace progress, running retains animation`, () => {
    const article = fakeElement({ className: 'task' });
    const prompt = fakeElement({ className: 'task-prompt' });
    prompt.append(fakeElement({ className: 'task-prompt-text' }), fakeElement({ className: 'task-params' }));
    article.append(
      fakeElement({ className: 'task-created-at' }), prompt,
      fakeElement({ className: 'status-line' }),
      fakeElement({ className: 'progress-bar' }),
      fakeElement({ className: 'progress-percent' }),
      fakeElement({ className: 'generation-placeholders' })
    );
    let appliedLayout = null;
    const update = handler('function updateTaskStatus(', 'function updateClipProgress(', {
      serverTasks:new Map(), document:{documentElement:{lang:'zh'},createElement:tag => fakeElement({tagName:tag}),}, window:{}, Date,
      cssAspectRatio: ratio => ratio.replace(':',' / '), taskPromptMeta: task => `${task.aspectRatio} ${task.imageCount}p`, updateTaskPromptLayout() {},
      applyResultPreviewLayout: (panel, ratio) => { appliedLayout = { panel, ratio }; }
    });
    const task={id:'test',status,createdAt:new Date().toISOString(),prompt:'landscape',aspectRatio:'9:16',resolution:'4K',imageCount:3,chargedPoints:2};
    const processing=update(task,article);
    assert.equal(processing, ['running','queued','reviewing'].includes(status));
    assert.equal(Boolean(article.querySelector('.progress-bar')),processing);
    if (!processing) {
      const actions = article.querySelector('.task-actions');
      assert.ok(actions);
      assert.match(actions.innerHTML,/data-task-action="delete"/);
      assert.match(actions.innerHTML,/data-task-action="retry"/);
      assert.equal(article.querySelector('.generation-placeholders'),null);
    } else {
      assert.match(article.querySelector('.generation-placeholders').innerHTML,/%/);
      assert.equal(appliedLayout.panel,article.querySelector('.generation-placeholders'));
      assert.equal(appliedLayout.ratio,task.aspectRatio);
    }
  });
}

test('in-progress preview layout follows completed result sizes for every supported aspect ratio', () => {
  const layout = handler('function applyResultPreviewLayout(', 'function updateTaskPromptLayout(', {
    cssAspectRatio: value => {
      const match = String(value || '1:1').match(/^(\d+)\s*:\s*(\d+)$/);
      return match ? `${match[1]} / ${match[2]}` : '1 / 1';
    }
  });
  const expected = {
    '21:9': ['400px','2','1'], '16:9': ['400px','2','1'], '3:2': ['350px','2','1'],
    '4:3': ['320px','3','1'], '1:1': ['280px','3','2'], '4:5': ['248px','4','2'], '3:4': ['240px','4','2'],
    '2:3': ['231px','4','2'], '9:16': ['220px','4','2'], '智能': ['280px','3','2']
  };
  assert.deepEqual(Object.keys(expected).sort(), [...IMAGE_RATIOS].sort());
  for (const [ratio, values] of Object.entries(expected)) {
    const style = { values:{}, setProperty(name,value) { this.values[name]=value; } };
    layout({ style },ratio);
    assert.deepEqual([
      style.values['--result-width'], style.values['--result-columns'], style.values['--result-mobile-columns']
    ],values,ratio);
  }
});

function submissionFixture({maxPromptLength,invalidReferences=()=>false,switchSession=false,fail=false,status,body,offline=false,renderFailure=false,upload={},
  referenceImageAvailable=true,newGenerationId=()=>'new-idempotency-key',onRequest,expires=60_000, respond}={}) {
  let article;
  const timeline = fakeElement({tagName:'div',addEventListener(event,fn){this.handle=fn;}});
  timeline.appendChild = value => { article=value; timeline.append(value); };
  const state={page:'generate',authToken:'isolated-token',currentSessionId:'original-session',draft:newGenerationDraft(),creditsRemaining:100};
  const editor={accepted:0,opened:0};
  const requests=[], refreshes=[], quoteRequests=[];
  const sessions=new Map([['original-session',''],['other-session','']]);
  const pending = new Map();
  const tasks = new Map();
  const mode = {aspectRatios:IMAGE_RATIOS,resolutions:IMAGE_RESOLUTIONS,imageCounts:IMAGE_COUNTS,
    qualities:IMAGE_QUALITIES,outputFormats:IMAGE_FORMATS,backgrounds:['auto','opaque','transparent'],compressionFormats:['webp','jpeg']};
  const options = {model:{id:'gpt-publication',version:7,name:'GPT Image 2',maxPromptLength},modes:[{...mode,id:'text'},
    ...(referenceImageAvailable ? [{...mode,id:'reference',reference:{max:1}}] : [])]};
  const taskPromptMeta=handler('function taskPromptMeta(', 'function cssAspectRatio(', {workSettings});
  const context={...localeRuntime,state,upload,invalidReferences,referenceImportRequest:null,submissionCard,quoteInput, switchingModel:null,
    workspace:{onAccepted:()=>()=>{ editor.accepted++; },open(){editor.opened++;}},
    selectedOptions:options,currentMode:null,quoteState:null,unconfirmedSubmissions:pending,pricingNotice:null,
    currentUnconfirmed:()=>[...pending.values()].find(item=>item.body.sessionId===state.currentSessionId),
    clearQuote(){context.quoteState=null;}, scheduleQuote(){quoteRequests.push(state.currentSessionId);},
    pairedDrafts:new WeakMap(),isVideo,video:()=>isVideo(state.draft),
    draftContextVersion:0,renderParameterOptions(){},draftFromTask,taskPromptMeta,serverTasks:tasks,
    phoneTaskChanges:new Set(),generationTagIds:tags=>tags.map(tag=>tag.id),
    changeDraftContext(){context.draftContextVersion++;context.clearQuote();},applyDraft(){context.scheduleQuote();},
    loadGenerationOptions:async opts=>{refreshes.push(opts);return true;},historyReady:true,submitting:false,sessionTimelines:sessions,newGenerationId,Date,
    lifecycle:new AbortController(), pendingStorageKey:()=>null,
    document:{documentElement:{lang:'zh'},createElement(tag){
      if (tag==='article') return fakeElement({tagName:tag,className:'task',ownerDocument:context.document});
      if (tag==='div' && state.currentSessionId==='other-session' && article) return timeline;
      return fakeElement({tagName:tag});
    },getElementById(id){return id==='timeline'?timeline:fakeElement();},querySelector(){return fakeElement({dataset:{}});}},
    window:{},showToast(){},refreshBalance(){state.creditsRemaining=96;},persistCurrentSession(){},addDateHeadings(){},sortSessionRows(){},applyGenerationFilters(){},
    updateTaskStatus(task,target){target.dataset.taskId=task.id; if (renderFailure) throw new Error('render');},updateTaskPromptLayout(){},pollGenerationTask:async()=>{},
    fetch:async(url,request)=>{
      requests.push({url,key:request.headers['Idempotency-Key'],...JSON.parse(request.body)});
      onRequest?.(state);
      if(switchSession) state.currentSessionId='other-session';
      if (offline) throw new TypeError('offline');
      if (respond) return respond(requests.length);
      return {ok:!fail,status,json:async()=> body ?? (fail?{message:'isolated rejection'}:{id:'new-task',createdAt:new Date().toISOString(),reservedPoints:4})};
    }};
  const flow = excerpt('function pendingStorageKey(', "document.querySelectorAll('[data-route]')");
  const actions = excerpt('function removeSubmissionCard(', "listenDocument('keydown'");
  const submit = runInNewContext(flow + actions + '\nsubmitGeneration', context);
  return {requests,state,editor,pending,refreshes,quoteRequests,getArticle:()=>article,
    async action(key, value, target=article) {
      const button={dataset:{[key]:value},closest:()=>target};
      await timeline.handle({target:{closest:()=>button}});
    },
    async restore(task) {
      tasks.set(task.id,task);
      await this.action('taskAction','retry',fakeElement({dataset:{taskId:task.id}}));
    },
    quote() {
      const draft = state.draft;
      const activeMode = context.currentMode = modeFor(options,draft);
      const input = draft.requiresModelSelection ? null : quoteInput(draft,options,activeMode,localeRuntime.t('generation.referencePrompt'));
      context.quoteState = input ? {draft,session:state.currentSessionId,signature:JSON.stringify(input),result:{
        quoteId:'quote-1',modelVersion:options.model.version,aspectRatio:input.aspectRatio,resolution:input.resolution,
        expiresAt:new Date(Date.now()+expires).toISOString(),price:{total:estimatedPoints(draft,{'2K':10,'4K':20})}
      }} : null;
    },
    run({quote=true}={}) { if(quote) this.quote(); return submit(); }
  };
}
test('a model-specific limit counts code points in text and edits, keeps the full draft and blocks stale prices',async()=>{
  const limited={model:{maxPromptLength:800}};
  for (const reference of [null,'reference/test']) {
    const f=submissionFixture({maxPromptLength:800});
    const prompt='云'.repeat(799)+'🌊';
    f.state.draft={...newGenerationDraft(),reference,prompt};
    assert.deepEqual(promptUsage(f.state.draft,limited),{length:800,limit:800,over:false,limited:true});
    f.quote();
    f.state.draft.prompt+='山';
    assert.equal(promptUsage(f.state.draft,limited).over,true);
    await f.run({quote:false});
    assert.equal(f.requests.length,0);
    assert.equal(f.state.draft.prompt,prompt+'山');
    assert.equal(promptUsage(f.state.draft,null).limit,8000);
    assert.equal(promptUsage(f.state.draft,{model:{maxPromptLength:8000}}).over,false);
    assert.equal(promptUsage({...f.state.draft,mediaType:'video'},limited).limit,8000);
    f.state.draft.prompt=prompt;
    await f.run();
    assert.equal(f.requests.length,1);
    assert.equal(f.requests[0].prompt,prompt);
    assert.equal(f.requests[0].referenceObjectKey,reference);
  }
});

test('a stale price cannot submit an incompatible reference left in the draft after switching',async()=>{
  const fixture=submissionFixture({invalidReferences:()=>true});
  fixture.state.draft.reference='reference:old';
  fixture.state.draft.prompt='retain this';
  await fixture.run();
  assert.equal(fixture.requests.length,0);
  assert.equal(fixture.state.draft.reference,'reference:old');
});
test('only an accepted submission of the current, unchanged draft can fold the phone editor', async () => {
  for (const config of [
    { accepted: 1 }, { fail: true, status: 409 }, { fail: true, status: 504 }, { switchSession: true },
    { onRequest: state => { state.page = 'profile'; } },
    { onRequest: state => { state.draft.prompt = '新的内容'; } },
    { onRequest: state => { state.draft.reference = 'reference/new'; } }
  ]) {
    const f = submissionFixture(config);
    f.state.draft = { ...newGenerationDraft(), prompt: '原稿' };
    await f.run();
    assert.equal(f.requests.length, 1);
    assert.equal(f.editor.accepted, config.accepted ?? 0);
  }
});
test('an unsupported browser creates neither a pending task nor a request', async () => {
  const f = submissionFixture({newGenerationId: () => null});
  f.state.draft = {...newGenerationDraft(), prompt:'retained'};
  await f.run();
  assert.equal(f.getArticle(), undefined);
  assert.deepEqual(f.requests, []);
  assert.equal(f.state.draft.prompt, 'retained');
});

test('new smart tasks submit the selected tier, preserve the prompt and show no invented pixel size',async()=>{
  for (const [resolution, cost] of [['2K',10],['4K',20]]) {
    const f=submissionFixture();
    f.state.draft={...newGenerationDraft(),prompt:'雪山湖泊',resolution};
    await f.run();
    assert.deepEqual(f.requests,[{url:'/api/user/generation/tasks',key:'new-idempotency-key',modelId:'gpt-publication',modelVersion:7,mode:'text',
      prompt:'雪山湖泊',aspectRatio:'智能',resolution,imageCount:1,referenceObjectKey:null,sessionId:'original-session',quoteId:'quote-1',privateContent:false,
      sourceTaskId:null,quality:'medium',outputFormat:'jpeg',outputCompression:100,background:'opaque'}]);
    assert.equal(f.getArticle().querySelector('.task-params').textContent, 'GPT Image 2 · 智能 · '+resolution+' · 1 张 · 质量 中 · 格式 JPEG · 预计 '+cost+' 点');
  }
});
test('4:5 keeps its tier and can be selected, restored and submitted with a long prompt', async () => {
  for (const [resolution, size, cost] of [['2K','1600x2000',10],['4K','2560x3200',20]]) {
    const f = submissionFixture();
    const prompt = '约4:5竖版\n采用约4:5竖版。'.padEnd(8000, '山');
    const draft = { ...newGenerationDraft(), ratio:'4:5', prompt, resolution };
    assert.equal(requestedSize(draft), size);
    assert.equal(estimatedPoints(draft, {'2K':10,'4K':20}), cost);
    f.state.draft = draft;
    await f.run();
    assert.equal(f.requests.length, 1);
    assert.equal(f.requests[0].aspectRatio, '4:5');
    assert.equal(f.requests[0].prompt, prompt);
    assert.equal(draftFromTask(f.requests[0]).ratio, '4:5');
    assert.equal(draftFromWork({ratio:'4:5',resolution},choices).draft.ratio, '4:5');
  }
});

test('an unbound old task requires a model choice before a fresh quote', async () => {
  const prompt = '比例5:7，另一幅画面比例16:9';
  const ref = 'reference/02b76902-232e-4620-96a9-70b413c050a8';
  for (const ratio of ['5:7', undefined, null, '']) {
    const f = submissionFixture();
    await f.restore({id:'old-task', sessionId:'original-session', prompt, aspectRatio:ratio,
      resolution:'4K', imageCount:1, referenceObjectKey:ref, privateContent:true});
    assert.equal(f.state.draft.requiresModelSelection,true);
    assert.equal(f.state.draft.prompt,prompt);
    assert.equal(f.state.draft.reference,ref);
    await f.run();
    assert.deepEqual(f.requests,[]);
    assert.equal(f.editor.opened,1);
  }
  const stale = submissionFixture();
  stale.state.draft = {...newGenerationDraft(), prompt, ratio:'37:100', resolution:'8K'};
  await stale.run();
  assert.deepEqual(stale.requests,[]);
});
test('downloaded assets keep the right extension when reused as a reference', () => {
  for (const [mime, extension] of [['image/jpeg','jpg'], ['image/webp','webp'], ['image/png','png']]) {
    const link = fakeElement({click(){ this.clicked = true; }});
    const source = 'blob:local-result';
    const download = handler('function downloadGeneratedImage(', 'let imagePreviewTrigger', {
      assetTypes: new Map([[source, mime]]), showToast(){},
      document: {createElement:() => link, body:fakeElement()}
    });
    download(source);
    assert.equal(link.clicked, true);
    assert.equal(link.href, source);
    assert.equal(link.download.split('.').at(-1), extension);
  }
});

test('a new edit retains the server-issued reference and the whole Chinese prompt',async()=>{
  const f=submissionFixture();
  const reference='reference/02b76902-232e-4620-96a9-70b413c050a8';
  const prompt='保持木屋和雪山的位置，\n改为夜景，增加极光。';
  f.state.draft={...newGenerationDraft(), prompt, reference};
  await f.run();
  assert.equal(f.requests.length,1);
  assert.equal(f.requests[0].referenceObjectKey,reference);
  assert.equal(f.requests[0].prompt,prompt);
  assert.equal(f.requests[0].outputFormat,'jpeg');
});

test('a pending or failed local preview and a disabled reference route cannot silently send text-only tasks',async()=>{
  for (const config of [{upload:{busy:true}},{upload:{pending:true,preview:'blob:failed'}},{upload:{pending:true,preview:null}},{referenceImageAvailable:false}]) {
    const f=submissionFixture(config);
    f.state.draft={...newGenerationDraft(), prompt:'existing',reference:config.upload ? null : 'reference/old'};
    await f.run();
    assert.deepEqual(f.requests,[]);
    assert.equal(f.state.creditsRemaining,100);
  }
});
test('retry restores the original spec and privacy, then a user click submits a fresh quote',async()=>{
  const f=submissionFixture();
  await f.restore({id:'old-task',sessionId:'original-session',modelId:'gpt-publication',modelName:'GPT Image 2',
    prompt:'original prompt',aspectRatio:'9:16',resolution:'4K',imageCount:4,referenceObjectKey:'reference/test',
    privateContent:true,imageParameters:{quality:'auto',outputFormat:'png',outputCompression:null,background:'opaque'}});
  assert.equal(f.editor.opened,1);
  assert.equal(f.quoteRequests.length,1);
  assert.deepEqual(f.requests,[]);
  assert.equal(f.state.draft.modelId,'gpt-publication');
  await f.run();
  assert.deepEqual(f.requests,[{url:'/api/user/generation/tasks',key:'new-idempotency-key',modelId:'gpt-publication',modelVersion:7,mode:'reference',
    prompt:'original prompt',aspectRatio:'9:16',resolution:'4K',imageCount:4,referenceObjectKey:'reference/test',
    sessionId:'original-session',quoteId:'quote-1',privateContent:true,sourceTaskId:'old-task',quality:'auto',outputFormat:'png',outputCompression:null,background:'opaque'}]);
  assert.equal(f.state.creditsRemaining,96);
  assert.equal(f.getArticle().dataset.taskId,'new-task');
});

test('expired or changed settings cannot submit on a stale quote',async()=>{
  const expired=submissionFixture({expires:-1});
  expired.state.draft={...newGenerationDraft(),prompt:'old quote'};
  await expired.run();
  assert.deepEqual(expired.requests,[]);
  assert.deepEqual(expired.quoteRequests,['original-session']);
  const changed=submissionFixture();
  changed.state.draft={...newGenerationDraft(),prompt:'was 1 image'};
  changed.quote();
  changed.state.draft.count=2;
  await changed.run({quote:false});
  assert.deepEqual(changed.requests,[]);
  assert.deepEqual(changed.quoteRequests,['original-session']);
});

test('a timed-out submission shows an advisory without retrying or reporting a refund',async()=>{
  const f=submissionFixture({fail:true,status:504});
  f.state.draft={...newGenerationDraft(),prompt:'山与湖'};
  await f.run();
  const line=f.getArticle().querySelector('.status-line');
  assert.ok(line.classList.contains('uncertain'));
  assert.ok(line.innerHTML.includes(localeRuntime.t('errors.submissionUncertain')));
  assert.doesNotMatch(line.innerHTML,/isolated rejection|退回|504/);
  assert.equal(f.getArticle().querySelector('.progress-bar'),null);
  assert.equal(f.state.creditsRemaining,100);
  assert.equal(f.requests.length,1);
});
test('failed submission while switching conversations stops the original pending indicator',async()=>{
  const f=submissionFixture({switchSession:true,fail:true,status:400,body:{code:'INVALID_REQUEST'}});
  f.state.draft={...newGenerationDraft(),prompt:'test',ratio:'1:1',count:2};
  await f.run();
  assert.equal(f.getArticle().dataset.operation,'失败');
  assert.equal(f.state.creditsRemaining,100);
});

test('a declined creation keeps the complete prompt and settings but removes the estimate and progress', async () => {
  try {
    for (const locale of ['zh-CN', 'en']) {
      await localeRuntime.setLocale(locale);
      for (const [status, code, messageKey, key] of [
        [400, 'INVALID_REQUEST', 'errors.operationFailed', 'errors.invalidRequest'],
        [400, 'PROMPT_TOO_LONG', 'errors.promptTooLong', 'errors.promptTooLong'],
        [401, 'UNAUTHORIZED', 'errors.sessionExpired', 'errors.sessionExpired'],
        [404, 'NOT_FOUND', 'errors.taskNotFound', 'errors.taskNotFound'],
        [409, 'REFERENCE_IMAGE_UNAVAILABLE', 'errors.referenceUnavailable', 'errors.referenceUnavailable'],
        [409, 'PRICING_CHANGED', 'errors.pricingChanged', 'errors.pricingChanged'],
        [409, 'QUOTE_EXPIRED', 'errors.quoteExpired', 'errors.quoteExpired'],
        [409, 'MODEL_CHANGED', 'errors.imageModelChanged', 'errors.imageModelChanged'],
        [409, 'CONFLICT', 'errors.insufficientCredits', 'errors.insufficientCredits'],
        [429, 'RATE_LIMITED', 'errors.rateLimited', 'errors.rateLimited']
      ]) {
        const f = submissionFixture({fail:true, status, body:{code, messageKey, params:{p0:8000}, message:'private-debug'}});
        const draft = {...newGenerationDraft(),prompt:'彩色森林\n  <作品>'.repeat(320),resolution:'4K',reference:'reference/test'};
        f.state.draft = {...draft};
        await f.run();
        const node = f.getArticle();
        assert.equal(node.dataset.operation, '失败');
        assert.equal(node.dataset.submission, 'declined');
        assert.equal(node.querySelector('.progress-bar'),null);
        assert.equal(node.querySelector('.task-prompt-text').textContent,draft.prompt);
        const meta = node.querySelector('.task-params').textContent;
        assert.match(meta,/4K.*JPEG/);
        assert.doesNotMatch(meta,/20|预计|Est\./);
        const line = node.querySelector('.status-line');
        assert.ok(line.innerHTML.includes(localeRuntime.t('generation.noReservation')));
        assert.ok(line.innerHTML.includes(localeRuntime.t(key,{p0:8000})),key);
        assert.doesNotMatch(line.innerHTML,/private-debug|退回|released/);
        const actions = node.querySelector('.task-actions').innerHTML;
        assert.match(actions,/data-submission-action="copy"/);
        assert.match(actions,/data-submission-action="remove"/);
        assert.doesNotMatch(actions,/data-task-action/);
        assert.equal(f.requests.length,1);
        assert.equal(f.state.creditsRemaining,100);
        assert.deepEqual(f.state.draft,draft);
        assert.equal(f.editor.accepted,0);
        assert.equal(f.refreshes.length,['PRICING_CHANGED','QUOTE_EXPIRED','MODEL_CHANGED'].includes(code)?1:0);
      }
    }
  } finally { await localeRuntime.setLocale('zh-CN'); }
});

test('ambiguous replies expose only an explicit check, without promising a refund or retrying', async () => {
  for (const config of [
    {offline:true}, {body:{}}, {fail:true,status:400,body:{code:'UNKNOWN'}},
    {fail:true,status:400,body:{code:'INVALID_REQUEST',id:'existing-task'}},
    {fail:true,status:409,body:{code:'CONFLICT',messageKey:'errors.operationFailed'}},
    {fail:true,status:408,body:{code:'INVALID_REQUEST'}},
    {fail:true,status:503,body:{code:'UPSTREAM_UNAVAILABLE',messageKey:'errors.modelUnavailable'}},
    {fail:true,status:504,body:{code:'CONFLICT',messageKey:'errors.insufficientCredits'}}
  ]) {
    const f = submissionFixture(config);
    f.state.draft = {...newGenerationDraft(),prompt:'rain'};
    await f.run();
    const node = f.getArticle();
    assert.equal(node.dataset.operation,'待核对');
    const actions=node.querySelector('.task-actions');
    assert.equal(actions.children.length,1);
    assert.equal(actions.children[0].dataset.submissionAction,'check');
    assert.equal(node.querySelector('.progress-bar'),null);
    assert.doesNotMatch(node.querySelector('.task-params').textContent,/预计|Est\./);
    const line = node.querySelector('.status-line');
    assert.ok(line.classList.contains('uncertain'));
    assert.ok(line.innerHTML.includes(localeRuntime.t('errors.submissionUncertain')));
    assert.doesNotMatch(line.innerHTML,/未预占|已退|退回|offline/);
    assert.equal(f.requests.length,1);
    assert.equal(f.state.creditsRemaining,100);
  }
});

test('a receipt check replays the original payload and key, even after editing the draft', async () => {
  const f=submissionFixture({respond:async n=> n===1 ? {ok:false,status:504,json:async()=>({})}
    : {ok:true,status:200,json:async()=>({id:'new-task',reservedPoints:10})}});
  f.state.draft={...newGenerationDraft(),prompt:'keep this payload',privateContent:true};
  await f.run();
  f.state.draft.prompt='unsent edit';
  assert.equal(f.requests.length,1);
  assert.equal(f.pending.size,1);
  await f.action('submissionAction','check');
  assert.equal(f.requests.length,2);
  assert.deepEqual(f.requests[1],f.requests[0]);
  assert.equal(f.getArticle().dataset.taskId,'new-task');
  assert.equal(f.pending.size,0);
  assert.equal(f.editor.accepted,0);
  assert.equal(f.state.draft.prompt,'unsent edit');
});

test('a rendering error after acceptance cannot convert a real task into a local rejection', async () => {
  const f = submissionFixture({renderFailure:true});
  f.state.draft = {...newGenerationDraft(),prompt:'rain'};
  await f.run();
  const article = f.getArticle();
  assert.equal(article.dataset.taskId,'new-task');
  assert.equal(article.dataset.submission,undefined);
  assert.notEqual(article.dataset.operation,'失败');
  assert.equal(article.querySelector('.task-actions'),null);
  assert.equal(f.requests.length,1);
});

test('copy uses the entire prompt, and denied access selects the text for manual copying', async () => {
  const textContent = '星空\n   <tree> & "light" '.repeat(160);
  let copied, selected, focused;
  const node = fakeElement({textContent, isConnected:true, focus(){focused = this;},
    ownerDocument:{getSelection:()=>({isCollapsed:false,selectAllChildren(el){selected=el.textContent;}})}});
  assert.equal(await submissionCard.copyPrompt(node,{clipboard:{writeText:async text=>{copied=text;}}}), 'generation.promptCopied');
  assert.equal(copied,textContent);
  assert.equal(selected,undefined);
  for (const browser of [{}, {clipboard:{writeText:async()=>{throw new Error('blocked');}}}]) {
    selected=focused=null;
    assert.equal(await submissionCard.copyPrompt(node,browser), 'generation.promptSelected');
    assert.equal(selected,textContent);
    assert.equal(focused,node);
    assert.ok(node.classList.contains('manual-copy'));
  }
  node.isConnected=false;
  selected=focused=null;
  assert.equal(await submissionCard.copyPrompt(node,{}),'errors.copyPrompt');
  assert.equal(selected,null);
  assert.equal(focused,null);
});

test('local removal bypasses the task API, keeps other tasks and drafts, and restores focus', async () => {
  for (const mode of ['only-card', 'mixed', 'parked', 'server-session', 'uncertain', 'server-task']) {
    const existing = mode === 'mixed';
    const rejected = !['uncertain','server-task'].includes(mode);
    const article = fakeElement({className:'task',dataset:{
      taskId:mode === 'server-task' ? 'server-id' : 'pending-32',
      submission:mode === 'uncertain' ? 'uncertain' : 'declined'
    }});
    const draft = {...newGenerationDraft(),prompt:'unsent',reference:'reference/test',resolution:'4K'};
    const state = {currentSessionId:'A',draft:{...draft}};
    const row = fakeElement({dataset:mode === 'server-session' ? {} : {localOnly:'true'}});
    const sessions = new Map([['A','current'],['B','untouched']]);
    const parked = new Map(mode === 'parked' ? [[null,{prompt:'separate'}]] : []);
    const events = [];
    const control = id => ({focus:()=>events.push(id),getAttribute:()=> 'false'});
    const sibling = fakeElement({className:'task',querySelector:()=>control('neighbor')});
    const timeline = fakeElement({addEventListener(event,fn){this.handle=fn;}});
    if (existing) timeline.append(sibling);
    timeline.append(article);
    const query = timeline.querySelectorAll;
    timeline.querySelectorAll = selector => selector === '.task:not([hidden])' ? timeline.children : query(selector);
    const context = {state, sessionTimelines:sessions, phoneDrafts:parked, workspace:{compact:true},
      document:{getElementById:id=>id==='timeline'?timeline:control(id),querySelector:()=>row},
      addDateHeadings(){}, applyGenerationFilters(){}, persistSessions(){events.push('sessions');},
      persistCurrentSession(){events.push('timeline');},
      renderNewConversationState(options){assert.equal(options.keepEditor,true);events.push('new');},
      clearQuote(){}, scheduleQuote(){}, renderParameterOptions(){},
      fetch:()=>assert.fail('a local action must never call the server')};
    const from=source.indexOf('function removeSubmissionCard(');
    runInNewContext(source.slice(from,source.indexOf("listenDocument('keydown'",from)),context);
    const button={dataset:{submissionAction:'remove'},closest:()=>article};
    await timeline.handle({target:{closest:()=>button}});
    assert.equal(Boolean(article.removed),rejected);
    assert.equal(Boolean(row.removed),mode === 'only-card');
    assert.equal(sessions.has('A'),mode !== 'only-card');
    assert.equal(sessions.get('B'),'untouched');
    assert.deepEqual(state.draft,draft);
    if (existing) assert.deepEqual(timeline.children,[sibling]);
    if (mode === 'parked') assert.equal(parked.get(null).prompt,'separate');
    assert.deepEqual(events, !rejected ? [] : mode === 'only-card' ? ['new','sessions','composerOpen']
      : ['timeline',existing ? 'neighbor' : 'composerOpen']);
  }
});

const choices = {ratio:IMAGE_RATIOS,resolution:IMAGE_RESOLUTIONS,count:IMAGE_COUNTS,quality:IMAGE_QUALITIES,outputFormat:IMAGE_FORMATS};
test('an unknown ratio alone never asks the user to review a recreated work', () => {
  for (const ratio of ['5:7', undefined, null, '']) {
    const item = {prompt:'画幅5:7', ratio, resolution:'4K', imageCount:2, quality:'medium', outputFormat:'jpeg'};
    const {draft, missing} = draftFromWork(item, choices);
    assert.deepEqual(missing, []);
    assert.equal(draft.ratio, '智能');
    assert.equal(draft.prompt, item.prompt);
    assert.equal(estimatedPoints(draft, {'4K':20}), 40);
    assert.deepEqual(draftFromWork({...item, quality:undefined}, choices).missing, ['quality']);
  }
});
test('recreate transfers only the public prompt and five settings, not private inputs', () => {
  const item = {prompt:'公开\n  提示词', ratio:'16:9', resolution:'4K', imageCount:3, quality:'high',
    outputFormat:'png', referenceObjectKey:'private', taskId:'private', model:'private'};
  const { draft, missing } = draftFromWork(item,choices);
  assert.deepEqual(missing,[]);
  assert.deepEqual(draft,{...newGenerationDraft(), requiresModelSelection:true, prompt:item.prompt, ratio:'16:9', resolution:'4K', count:3,
    quality:'high', outputFormat:'png',outputCompression:null});
  assert.equal(estimatedPoints(draft,{'4K':20}),60);
});
test('a published 1K work keeps its public model without accepting hidden inputs or the old price', () => {
  const item = {prompt:'A', modelId:'public',modelName:'Brand',resolution:'1K',ratio:'3:2',imageCount:2,
    privateContent:true, referenceObjectKey:'private',taskId:'private',taskChargedPoints:9,modelVersion:1};
  const {draft,missing}=draftFromWork(item,choices);
  assert.deepEqual(missing,[]);
  assert.deepEqual(draft,{...newGenerationDraft(),prompt:'A',modelId:'public',modelName:'Brand',ratio:'3:2',
    resolution:'1K',count:2,quality:null,outputFormat:null,outputCompression:null,background:null});
});
test('legacy work does not claim current defaults and differs from private retry', () => {
  const item={ratio:'3:4', resolution:'4K', imageCount:2};
  const {draft, missing}=draftFromWork(item,choices);
  assert.deepEqual(missing,['quality','outputFormat']);
  assert.equal(workSettings(item).quality,'未记录');
  assert.equal(workSettings(item).outputFormat,'未记录');
  assert.equal(draft.quality,'medium');
  assert.equal(draft.outputFormat,'jpeg');
  assert.equal(draftFromTask(item).outputFormat,'png');
  const meta=handler('function taskPromptMeta(', 'function cssAspectRatio(', {workSettings});
  assert.equal(meta({...item, aspectRatio:'3:4', hasImageParameters:false,
    imageParameters:{quality:'auto', outputFormat:'png'},reservedPoints:40}),'历史配置 · 3:4 · 4K · 2 张 · 预占 40 点');
});
test('closing the detail composer restores a draft only on an ordinary cancel, never on account reset', () => {
  for (const keep of [true, false]) {
    const original={prompt:'private',reference:'old'}, state={draft:{prompt:'public'}};
    const preview=state.draft;
    const context={state, previousDraft:original, document:{getElementById:fakeElement,querySelector:fakeElement},
      changeDraftContext(){}, applyDraft(){}};
    const close=handler('function closeQuickComposer(', 'function transferToGenerate(',context);
    close(keep);
    assert.equal(state.draft,keep?preview:original);
    state.draft={prompt:'new'};
    close(false);
    assert.equal(state.draft.prompt,'new');
  }
});
test('a failed reference cannot silently become a text task through studio navigation', () => {
  for(const input of [{pending:true,preview:'blob:failed'}, {pending:true,preview:null}, {busy:true}, {importFailed:'/missing'}]){
    const state={page:'detail',loggedIn:true,draft:{importFailed:input.importFailed}};
    let warning;
    const route=handler('function route(', 'let paymentReturn =',{
      clips:{close(){}},state,accountSection:()=>null,previousDraft:{},protectedRoutes:new Set(['generate']),upload:input,referenceImportRequest:null,
      showToast:read=>{warning=read();}
    });
    route('generate');
    assert.equal(state.page,'detail');
    assert.ok(warning);
  }
});
test('historical task preview and download correct a compatibility PNG header', async () => {
  const assetUrls = new Map(), assetTypes = new Map(), received = [];
  const render = handler('async function renderTaskAssets(', 'async function importPublicReference(', {
    state:{authToken:'fixture'}, assetUrls, assetTypes, serverTasks:new Map([['task',{aspectRatio:'16:9'}]]),
    document:{createElement:()=>fakeElement()}, bindAttr(){}, applyResultPreviewLayout(){}, imageMime,
    URL:{createObjectURL(blob){received.push(blob.type);return 'blob:result';}},
    fetch:async url=>url.endsWith('/assets')
      ? {ok:true,json:async()=>[{id:'asset',downloadable:true}]}
      : {ok:true,blob:async()=>new Blob(['RIFF0000WEBP'],{type:'image/png'})}
  });
  await render('task',fakeElement(),'session');
  assert.deepEqual(received,['image/webp']);
  assert.equal(assetTypes.get(assetUrls.get('asset')),'image/webp');
});
test('download type uses the real signature, including legacy mislabeled files',async()=>{
  for (const [bytes,ext] of [[[255,216,255],'jpg'],[[137,80,78,71],'png'],[[82,73,70,70,0,0,0,0,87,69,66,80],'webp']]) {
    assert.equal(imageExtension(await imageMime(new Blob([new Uint8Array(bytes)],{type:'image/png'}))),ext);
  }
  await assert.rejects(imageMime(new Blob(['<html>'])));
});
