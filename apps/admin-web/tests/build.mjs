import { createRequire } from 'node:module';
import { readFile } from 'node:fs/promises';
const require=createRequire(import.meta.url);
const { build }=createRequire(require.resolve('vite'))('esbuild');
const { parse,compileScript }=require('vue/compiler-sfc');

await build({
  entryPoints:['src/model-drafts.ts','src/draft-pricing.ts','src/image-spec.ts','src/admin-api.ts','src/model-configuration.ts','src/monitor-chart.ts','src/review-workspace.ts','src/components/OperationsMonitorPanel.vue','src/components/MonitorLineChart.vue','src/components/SystemPricingSettings.vue','src/components/RewardSettingsCard.vue','src/components/WechatLoginSettings.vue','src/components/SystemPaymentSettings.vue','src/components/AiTagModelSettings.vue','src/components/TagAnalysisSettings.vue'],
  bundle:true,splitting:true,format:'esm',platform:'node',outdir:'.test-dist',outbase:'src',
  external:['vue','lucide-vue-next'],
  plugins:[{name:'vue-test-components',setup(builder){
    builder.onLoad({filter:/\.vue$/},async({path})=>{
      const {descriptor}=parse(await readFile(path,'utf8'),{filename:path});
      return {contents:compileScript(descriptor,{id:path,inlineTemplate:true}).content,loader:'ts'};
    });
  }}]
});
