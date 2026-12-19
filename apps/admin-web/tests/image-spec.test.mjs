import { test } from 'node:test';
import assert from 'node:assert/strict';
import { taskSpecs, fileSummary } from '../.test-dist/image-spec.js';

test('review specs are the original request and file facts are independent', () => {
  const row={aspect_ratio:'智能',resolution:'2K',image_count:3,actual_image_count:1,quality:'high',output_format:'jpeg'};
  assert.deepEqual(taskSpecs(row),{ratio:'智能',resolution:'2K',count:'3 张',quality:'高',format:'JPEG'});
  assert.equal(fileSummary({pixel_width:1672,pixel_height:941,content_type:'image/jpeg',byte_size:1536}), '1672 × 941 px · JPEG · 2 KB');
  assert.equal(taskSpecs({}).quality,'未记录');
  assert.equal(taskSpecs({}).format,'未记录');
  assert.equal(fileSummary({},'2305 × 4096 px'),'2305 × 4096 px');
  assert.equal(fileSummary({}),'未记录');
});
