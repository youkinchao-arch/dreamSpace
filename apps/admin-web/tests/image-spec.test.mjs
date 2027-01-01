import { test } from 'node:test';
import assert from 'node:assert/strict';
import { taskSpecs, fileSummary } from '../.test-dist/image-spec.js';

test('review specs are the original request and file facts are independent', () => {
  const row={aspect_ratio:'智能',resolution:'2K',image_count:3,actual_image_count:1,quality:'high',output_format:'jpeg'};
  const {model,ratio,resolution,count,quality,format}=taskSpecs(row);
  assert.deepEqual({ratio,resolution,count,quality,format},{ratio:'智能',resolution:'2K',count:'3 张',quality:'高',format:'JPEG'});
  assert.equal(model,'历史配置');
  assert.equal(taskSpecs(row,false).model,'');
  assert.equal(fileSummary({pixel_width:1672,pixel_height:941,content_type:'image/jpeg',byte_size:1536}), '1672 × 941 px · JPEG · 2 KB');
  assert.equal(taskSpecs({}).quality,'未记录');
  assert.equal(taskSpecs({}).format,'未记录');
  assert.equal(fileSummary({},'2305 × 4096 px'),'2305 × 4096 px');
  assert.equal(fileSummary({}),'未记录');
});

test('review spec displays the locked model, actual size and price from the task', () => {
  const spec=taskSpecs({image_model_name:'Qwen Image 3.0 Pro',image_publication_version:1,image_mode:'reference',
    image_unit_points:12,image_promotion:true,image_price_source:'independent',requested_size:'2368x1776'});
  assert.deepEqual([spec.model,spec.version,spec.mode,spec.size,spec.unit,spec.promotion,spec.source],
    ['Qwen Image 3.0 Pro',1,'参考图生成','2368 × 1776 px',12,true,'独立价表']);
});
