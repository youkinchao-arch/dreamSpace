// Browser-native component tests: no API, business writes, or extra dependency.
const moduleUrl = new URL('./date-range-picker.js', import.meta.url);
if (new URLSearchParams(location.search).has('baseline')) moduleUrl.search = '?baseline';
const { mountDateRangePicker, dateRangeForPreset } = await import(moduleUrl);
const fixtures = document.querySelector('#fixtures');
const results = document.querySelector('#results');
const frame = () => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
const equal = (actual, expected) => { if (JSON.stringify(actual) !== JSON.stringify(expected)) throw new Error(`Expected ${JSON.stringify(expected)}, received ${JSON.stringify(actual)}`); };
const ok = (value, message) => { if (!value) throw new Error(message); };
const tests = [];
function test(name, options, action) { tests.push({ name, options, action }); }
function fixture(options = {}) {
  const host = document.createElement('div'); fixtures.append(host);
  const calls = [], events = [];
  host.addEventListener('range-apply', event => events.push(event.detail));
  const picker = mountDateRangePicker(host, { from: '2026-11-23', to: '2026-11-29', ...options, onApply: value => calls.push(value) });
  const query = selector => host.shadowRoot.querySelector(selector);
  return { host, picker, query, calls, events, open: () => query('.trigger').click(), apply: () => query('.apply').click(), input(edge, value) { const input = query(`[data-edge="${edge}"]`); input.value = value; input.dispatchEvent(new Event('input', { bubbles: true })); }, close() { this.picker.destroy(); host.remove(); } };
}
test('calendar is a bounded 18px outline, never a filled black block', {}, f => {
  const icon = f.query('svg'), box = icon.getBoundingClientRect(), style = getComputedStyle(icon);
  equal([box.width, box.height, style.fill], [18, 18, 'none']); ok(style.stroke !== 'none', 'Missing outline');
  const trigger = f.query('.trigger').getBoundingClientRect(); ok(box.top >= trigger.top && box.bottom <= trigger.bottom, 'Icon escapes trigger');
});
test('long summaries have an accessible complete title without growing the host', {}, f => {
  f.host.style.width = '160px'; equal(f.query('.trigger').title, '2026-11-23 ~ 2026-11-29');
  ok(f.query('.summary').scrollWidth > f.query('.summary').clientWidth, 'Expected truncated summary'); equal(f.query('svg').getBoundingClientRect().width, 18);
});
test('initial disabled option disables the native button and prevents opening', { disabled: true }, f => {
  equal(f.query('.trigger').disabled, true); f.open(); equal(f.query('.popover').hidden, true); equal(f.calls.length, 0);
});
test('disabling an open picker closes it without applying', {}, f => {
  f.open(); equal(f.host.hasAttribute('data-date-picker-open'), true); f.picker.setDisabled(true); equal(f.host.hasAttribute('data-date-picker-open'), false); f.apply(); equal(f.query('.popover').hidden, true); equal(f.calls.length, 0);
  f.picker.setDisabled(false); f.open(); equal(f.query('.popover').hidden, false);
});
test('opening places focus on the start input', {}, async f => { f.open(); await frame(); ok(f.host.shadowRoot.activeElement === f.query('input'), 'Start input is not focused'); });
test('Escape cancels drafts and restores trigger focus', {}, async f => {
  f.open(); await frame(); f.input('from', '2026-11-01'); f.query('input').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  equal(f.query('.popover').hidden, true); equal(f.host.hasAttribute('data-date-picker-open'), false); ok(f.host.shadowRoot.activeElement === f.query('.trigger'), 'Trigger focus was not restored'); equal(f.calls.length, 0); f.open(); equal(f.query('input').value, '2026-11-23');
});
test('outside pointer cancels without committing a changed date', {}, f => {
  f.open(); f.input('from', '2026-11-01'); document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true })); equal(f.host.hasAttribute('data-date-picker-open'), false); equal(f.query('.popover').hidden, true); equal(f.calls.length, 0); f.open(); equal(f.query('input').value, '2026-11-23');
});
test('apply emits exactly one callback and one event even with a second click', {}, f => {
  f.open(); f.apply(); f.apply(); equal(f.calls.length, 1); equal(f.events.length, 1); equal(f.calls[0], {from:'2026-11-23',to:'2026-11-29',mode:'date-range',preset:''}); equal(f.query('.popover').hidden, true);
});
test('a reversed range remains open and cannot emit a query', {}, f => {
  f.open(); f.input('from', '2026-11-30'); f.apply(); equal(f.calls.length, 0); equal(f.query('.popover').hidden, false); ok(f.query('.error').textContent.length, 'Missing error');
});
test('complete-range fields reject one missing endpoint', {requireCompleteRange:true}, f => { f.open(); f.input('to',''); f.apply(); equal(f.calls.length,0); ok(f.query('.error').textContent.length,'Missing required error'); });
test('all-time range remains valid when both endpoints are empty', {requireCompleteRange:true,presets:['all']}, f => {f.open(); f.query('.preset').click(); f.apply(); equal([f.calls[0].from,f.calls[0].to],['','']);});
test('a permitted one-sided date range keeps existing API semantics', {}, f => {f.open();f.input('to','');f.apply();equal([f.calls[0].from,f.calls[0].to],['2026-11-23','']);});
test('native minimum validation prevents an invalid historical date', {}, f => {f.open();f.input('from','1899-12-31');f.apply();equal(f.calls.length,0);ok(f.query('.error').textContent.length,'Missing native validation');});
test('datetime seconds survive a manual selection', {mode:'datetime-range',from:'2026-11-23T12:34:56',to:'2026-11-29T23:59:59'}, f => {f.open();f.apply();equal([f.calls[0].from,f.calls[0].to],['2026-11-23T12:34:56','2026-11-29T23:59:59']);});
test('datetime presets use full inclusive days and preserve seconds', {mode:'datetime-range',presets:['yesterday']}, f => {f.open();f.query('.preset').click();f.apply();const expected=dateRangeForPreset('yesterday','datetime-range');equal([f.calls[0].from,f.calls[0].to],[expected.from,expected.to]);});
test('single date requires a value and applies the same day to both endpoints', {mode:'single-date',from:'',to:''}, f => {f.open();f.apply();equal(f.calls.length,0);f.input('from','2026-11-29');f.apply();equal([f.calls[0].from,f.calls[0].to],['2026-11-29','2026-11-29']);});
test('canceling a preset discards its selection metadata as well as dates', {presets:['7d','all']}, f => {f.open();f.query('.preset').click();f.query('input').dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));f.open();f.apply();equal(f.calls[0].preset,'');});
test('keyboard focus survives selecting a shortcut', {presets:['today','7d']}, f => {f.open();const button=f.query('.preset');button.focus();button.click();ok(f.host.shadowRoot.activeElement === button,'Shortcut lost keyboard focus');});
test('locale changes update labels, dialog, action, and summary', {from:'',to:''}, f => {f.picker.setLocale('en');equal(f.query('.trigger').title,'All time');equal(f.query('.apply').textContent,'Apply');equal(f.query('.popover').getAttribute('aria-label'),'Choose date range');f.picker.setLocale('zh');equal(f.query('.apply').textContent,'确认执行');});
test('dark tokens cross the shadow boundary with matching native input theme', {}, f => {f.host.style.setProperty('--date-picker-surface','#111a2c');f.host.style.setProperty('--date-picker-text','#e2e8f0');f.host.style.colorScheme='dark';equal(getComputedStyle(f.query('.trigger')).backgroundColor,'rgb(17, 26, 44)');equal(getComputedStyle(f.query('input')).colorScheme,'dark');});
test('external range updates are reflected on an open panel', {}, f => {f.open();f.picker.setRange({from:'2026-10-01',to:'2026-10-31'});equal([f.query('input').value,f.query('[data-edge="to"]').value],['2026-10-01','2026-10-31']);});
test('open panel is inside the viewport with a reachable confirmation button', {}, f => {f.open();const r=f.query('.popover').getBoundingClientRect();ok(r.left>=0 && r.right<=innerWidth+1 && r.top>=0 && r.bottom<=innerHeight+1,JSON.stringify(r));if(innerWidth<=560){equal(f.query('.popover').style.top,'');equal(f.query('.popover').style.left,'');}});
test('scrolling the anchor outside the viewport keeps the open panel reachable', {}, f => {if(innerWidth<=560)return;f.host.style.marginTop='1500px';f.open();const r=f.query('.popover').getBoundingClientRect();ok(r.top>=0 && r.bottom<=innerHeight+1,JSON.stringify(r));});
test('destroy clears shadow contents and the same host can be remounted', {}, f => {f.open();f.picker.destroy();equal(f.host.hasAttribute('data-date-picker-open'),false);equal(f.host.shadowRoot.childElementCount,0);f.picker=mountDateRangePicker(f.host,{onApply:v=>f.calls.push(v)});f.open();f.apply();equal(f.calls.length,1);});

async function run() {
  results.replaceChildren(); document.querySelector('#status').textContent='Running';
  let passed=0;
  for (const item of tests) {
    let f; const li=document.createElement('li');
    try { f=fixture(item.options); await item.action(f);li.textContent=`PASS ${item.name}`;li.dataset.pass='true';passed++; }
    catch(error){li.textContent=`FAIL ${item.name}: ${error.message}`;li.dataset.pass='false';}
    finally { f?.close(); }
    results.append(li);
  }
  document.querySelector('#status').textContent=`${passed}/${tests.length} passed`;
  document.querySelector('#status').dataset.passed=String(passed);
  document.querySelector('#status').dataset.total=String(tests.length);
}
document.querySelector('#run').addEventListener('click',run);
let interactivePickers=[],disabled=false,english=false,count=0;
function mountInteractive(){interactivePickers.forEach(p=>p.destroy());interactivePickers=['date-range','datetime-range','single-date'].map((mode,index)=>mountDateRangePicker(document.querySelector(['#range','#datetime','#single'][index]),{mode,locale:english?'en':'zh',disabled,from:mode==='datetime-range'?'2026-11-23T00:00:00':'2026-11-23',to:mode==='datetime-range'?'2026-11-29T23:59:59':'2026-11-29',presets:['today','7d','month','all'],onApply:value=>{document.querySelector('#selection').textContent=JSON.stringify({count:++count,...value},null,2);}}));}
document.querySelector('#theme').addEventListener('click',()=>document.querySelector('#interactive').classList.toggle('dark'));
document.querySelector('#locale').addEventListener('click',()=>{english=!english;interactivePickers.forEach(p=>p.setLocale(english?'en':'zh'));});
document.querySelector('#remount').addEventListener('click',mountInteractive);
document.querySelector('#disable').addEventListener('click',()=>{disabled=!disabled;interactivePickers.forEach(p=>p.setDisabled(disabled));});
mountInteractive();
