import type { AcceptedImageSpec } from '../../../packages/api-contract/src/index';

type SpecRow = AcceptedImageSpec & {
  aspect_ratio?: unknown; resolution?: unknown; image_count?: unknown; quality?: unknown; output_format?: unknown;
};
type FileRow = {
  content_type?: string | null; pixel_width?: number | null; pixel_height?: number | null; byte_size?: number | null;
};

export function taskSpecs(row: SpecRow, showHistoricalModel = true) {
  if(row.media_type==='video') return {
    model:row.video_model_name||'视频',version:row.video_publication_version,
    mode:row.video_mode==='materials'?'参考素材生视频':row.video_mode==='first'?'首帧生视频':row.video_mode==='single'?'单图生视频':'文字生视频',
    size:'',unit:row.video_unit_points,promotion:row.video_promotion,source:'独立价表',
    ratio:row.aspect_ratio||'未记录',resolution:row.resolution||'未记录',
    count:'1 段 · '+row.duration_seconds+' 秒', quality:'未记录',format:'MP4',
  };
  const quality = new Map([['auto','自动'],['low','低'],['medium','中'],['high','高']]).get(String(row.quality));
  const format = String(row.output_format).toLowerCase();
  return {
    model: row.image_model_name || (showHistoricalModel ? '历史配置' : ''),
    version: row.image_publication_version,
    mode: row.reference_count && showHistoricalModel ? '参考图 '+row.reference_count+' 张' :
      row.image_mode === 'text' ? '文生图' : row.image_mode === 'reference' ? '参考图生成' : '',
    size: row.requested_size ? String(row.requested_size).replace(/x/i, ' × ') + ' px' : '',
    unit: row.image_unit_points,
    promotion: row.image_promotion,
    source: row.image_price_source === 'system' ? '系统资费' : row.image_price_source === 'independent' ? '独立价表' : '',
    ratio: row.aspect_ratio || '未记录',
    resolution: row.resolution || '未记录',
    count: row.image_count ? row.image_count + ' 张' : '未记录',
    quality: quality || '未记录',
    format: ['jpeg','png','webp'].includes(format) ? format.toUpperCase() : '未记录'
  };
}

export function fileSummary(file: FileRow, measured?: string) {
  const dimensions = file.pixel_width && file.pixel_height ? file.pixel_width + ' × ' + file.pixel_height + ' px' : measured;
  const format = file.content_type?.split('/')[1]?.toUpperCase();
  const bytes = file.byte_size;
  const size = bytes && (bytes >= 1048576 ? (bytes / 1048576).toFixed(2) + ' MB' : Math.ceil(bytes / 1024) + ' KB');
  return [dimensions, format, size].filter(Boolean).join(' · ') || '未记录';
}
