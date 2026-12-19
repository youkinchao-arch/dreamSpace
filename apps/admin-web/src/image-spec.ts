type SpecRow = {
  aspect_ratio?: unknown; resolution?: unknown; image_count?: unknown; quality?: unknown; output_format?: unknown;
};
type FileRow = {
  content_type?: string | null; pixel_width?: number | null; pixel_height?: number | null; byte_size?: number | null;
};

export function taskSpecs(row: SpecRow) {
  const quality = new Map([['auto','自动'],['low','低'],['medium','中'],['high','高']]).get(String(row.quality));
  const format = String(row.output_format).toLowerCase();
  return {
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
