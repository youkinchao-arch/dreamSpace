import { test } from 'node:test';
import assert from 'node:assert/strict';
import { h,reactive } from 'vue';
import Panel from '../.test-dist/components/OperationsMonitorPanel.js';
import Chart from '../.test-dist/components/MonitorLineChart.js';
import { content,element,flush,nodes,renderer } from './support/vue-renderer.mjs';

const metricResult={windowMinutes:1440,granularity:'hour',observedAt:'2026-11-24T08:00:00Z',points:[{bucket:'2026-11-24T08:00:00Z',requests:4,successes:2,completed:3,errors:1,p50_ms:2000,p95_ms:2900,outbox_messages:7,inbox_messages:6}],summary:{requests:4,successes:2,completed:3,errors:1,p50_ms:2000,p95_ms:2900,generationTasks:2,outboxMessages:7,inboxMessages:6}};
function api(){return{
  monitorSnapshot:async()=>({instanceMetrics:{status:'empty',sampleCount:0}}),
  monitorTrends:async()=>metricResult,
  monitorErrors:async()=>({byErrorType:[],byNode:[]}),
  monitorInstances:async()=>({status:'unavailable',instances:[]}),
  monitorJobs:async()=>({status:'unavailable',jobs:[],windowHours:24,observedAt:'2026-11-24T08:00:00Z'})
  ,monitorLifecycle:async()=>({status:'unavailable',events:[],windowHours:24,observedAt:'2026-11-24T08:00:00Z'})
};}
async function mounted(metricApi,run){
  const old=globalThis.document,doc=new EventTarget();doc.hidden=false;globalThis.document=doc;
  const state=reactive({active:true,suspended:false}),root=element('root');
  const app=renderer.createApp({render:()=>h(Panel,{api:metricApi,...state})});
  try{app.mount(root);await flush();await run(root,state,doc);}finally{app.unmount();globalThis.document=old;}
}
const refresh=root=>nodes(root,n=>n.props['aria-label']==='刷新监控')[0].props.onClick();

test('monitor exposes result rate and separate messages, then retains them on failed refresh',async()=>{
  const metricApi=api();
  await mounted(metricApi,async root=>{
    assert.match(content(root),/66\.7%/);assert.match(content(root),/2\.90 s/);
    assert.match(content(root),/产生\s+7/);assert.match(content(root),/接收\s+6/);
    assert.equal(nodes(root,n=>n.tag==='svg'&&n.props.tabindex==='0').length,3);
    nodes(root,n=>n.tag==='button'&&content(n)==='成功率')[0].props.onClick();await flush();
    assert.match(content(root),/调用成功率趋势/);
    metricApi.monitorTrends=async()=>{throw new Error('offline');};refresh(root);await flush();
    assert.match(content(root),/调用指标与趋势刷新失败/);assert.match(content(root),/部分数据未更新/);assert.match(content(root),/66\.7%/);
  });
});

test('five-minute selection requests minute grain and the same window for errors',async()=>{
  const metricApi=api(),calls=[];
  metricApi.monitorTrends=async(...args)=>{calls.push(['trend',...args]);return metricResult;};
  metricApi.monitorErrors=async(...args)=>{calls.push(['errors',...args]);return {byErrorType:[],byNode:[]};};
  await mounted(metricApi,async root=>{
    const select=nodes(root,n=>n.props.id==='monitor-window')[0];
    select.props['onUpdate:modelValue'](5);select.props.onChange();await flush();
    const trend=calls.filter(row=>row[0]==='trend').at(-1),errors=calls.filter(row=>row[0]==='errors').at(-1);
    assert.equal(trend[2],'minute');assert.equal(trend[4],5);assert.equal(errors[3],5);
  });
});

test('cancelled first load recovers on reactivation with automatic refresh off',async()=>{
  let calls=0;const metricApi=api();
  metricApi.monitorTrends=async(hours,grain,signal)=>{
    calls++;if(calls>1)return metricResult;
    return new Promise((resolve,reject)=>signal.addEventListener('abort',()=>reject(new Error('aborted')),{once:true}));
  };
  await mounted(metricApi,async(root,state)=>{
    state.active=false;await flush();state.active=true;await flush();
    assert.equal(calls,2);assert.match(content(root),/66\.7%/);
  });
});

test('chart keyboard selection exposes exact samples and gaps',async()=>{
  const root=element('root'),app=renderer.createApp(Chart,{id:'latency',title:'上游时延',unit:'ms',buckets:['2026-11-24T06:00:00Z','2026-11-24T07:00:00Z','2026-11-24T08:00:00Z'],series:[{key:'p95',label:'P95',color:'green',values:[1000,null,3000]}]});
  try{
    app.mount(root);await flush();
    const svg=nodes(root,n=>n.tag==='svg')[0],path=nodes(root,n=>n.tag==='path')[0];
    assert.equal((path.props.d.match(/M/g)||[]).length,2);assert.ok(!path.props.d.includes('L'));
    const readout=nodes(root,n=>n.props.id==='latency-selection')[0];
    for(const [key,value] of [['Home',/1\.00 s/],['ArrowRight',/无样本/],['End',/3\.00 s/]]){
      svg.props.onKeydown({key,preventDefault(){}});await flush();assert.match(content(readout),value);
    }
  }finally{app.unmount();}
});
