// The server owns all available combinations and final pricing. Never copy an
// image parameter or a client-calculated total into a video request.
export const isVideo = draft => draft?.mediaType === 'video';

export function videoDraft(task) {
  const terms=task?.videoParameters;
  return {
    mediaType:'video', prompt:task?.prompt || '', privateContent:Boolean(task?.privateContent),
    modelId:task?.modelId, modelName:task?.modelName, sourceTaskId:task?.id,
    mode:terms?.mode==='materials'?'text':terms?.mode, resolution:task?.resolution, duration:terms?.durationSeconds,
    ratio:task?.aspectRatio, reference:task?.referenceObjectKey || null,
    materials:[], previousMaterials:Boolean(terms?.materials || terms?.mode==='materials'),
  };
}

export function videoOptions(options) {
  for (const mode of options.modes) {
    const ref=mode.reference;
    if (ref) mode.reference={...ref,max:1,maxTotalBytes:ref.maxBytes,
      formats:ref.formats.map(format=>'image/'+format.toLowerCase())};
  }
  return options;
}

export function videoRatio(meta,limit) {
  if(!meta || !limit || !limit.formats.includes(meta.contentType) || meta.byteSize>limit.maxBytes ||
    meta.width*meta.height>limit.maxPixels || !meta.width || !meta.height)return null;
  const {width:w,height:h}=meta;
  const ratio=w>h?'16:9':'9:16';
  const expected=h*(w>h?16:9);
  return limit.ratios.includes(ratio) && Math.abs(w*(w>h?9:16)-expected)*100<=expected ? ratio : null;
}

export function selectVideo(draft, options, meta) {
  const modes=options?.modes || [];
  const mode=modes.find(item=>item.id===draft.mode)
    ?? (draft.reference ? modes.find(item=>item.reference) : null) ?? modes[0];
  const choices={mode:modes.map(item=>item.id),ratio:mode?.aspectRatios||[],
    resolution:mode?.resolutions||[],duration:mode?.durations||[],count:[],quality:[],outputFormat:[]};
  if(mode) {
    draft.mode=mode.id;
    if(!choices.resolution.includes(draft.resolution))draft.resolution=choices.resolution[0];
    if(!choices.duration.includes(draft.duration))draft.duration=choices.duration[0];
    if(!choices.ratio.includes(draft.ratio))draft.ratio=choices.ratio[0];
    if(mode.reference) {
      const ratio=videoRatio(meta,mode.reference);
      if(ratio)draft.ratio=ratio;
      choices.ratio=[draft.ratio];
    }
  }
  return {mode,choices};
}

export function videoInput(draft,options,mode) {
  if(!mode || !options || mode.id!==draft.mode || draft.reference && !mode.reference || materialIssue(draft,mode) ||
      !mode.durations.includes(draft.duration) || !mode.resolutions.includes(draft.resolution)
      || !mode.aspectRatios.includes(draft.ratio))return null;
  return {mediaType:'video',modelId:options.model.id,modelVersion:options.model.version,
    mode:mode.id,prompt:draft.prompt.trim(),aspectRatio:draft.ratio,resolution:draft.resolution,
    durationSeconds:draft.duration,referenceObjectKey:draft.reference||null,
    ...(draft.materials?.length ? {materials:draft.materials.map(({kind,url,uploadId})=>
      uploadId ? {kind,uploadId} : {kind,url})} : {})};
}

// Only an opaque, quote-bound identifier belongs in a retryable submission.
export function videoOrder(input,quote) {
  const {materials, ...order} = input;
  if (materials?.length) {
    if (!quote.materialKey) return null;
    order.materialKey=quote.materialKey;
  }
  return order;
}

export function materialIssue(draft,mode,now=Date.now()) {
  if (!isVideo(draft)) return '';
  const items=draft.materials || [];
  if (draft.materialPending) return 'refs.uploading';
  if (draft.materialFailed) return 'refs.failed';
  if (draft.previousMaterials) return 'refs.previous';
  if (!mode?.materials) return items.length?'refs.incompatible':'';
  const images=items.filter(item=>item.kind==='image').length;
  const videos=items.length-images;
  if (images>mode.materials.maxImages || videos>mode.materials.maxVideos) return 'refs.over';
  if (items.some(item=>item.uploadId && !(Date.parse(item.expiresAt)>now))) return 'errors.videoMaterialExpired';
  if (items.some(item=>item.uploadId && !mode.uploadEnabled)) return 'refs.incompatible';
  for (const [,kind,index] of draft.prompt.matchAll(/@(图片|视频)([0-9]+)/g)) {
    if (index.startsWith('0') || Number(index)>(kind==='图片'?images:videos)) return 'refs.invalidNumber';
  }
  return '';
}

export function materialTag(kind,index) {
  return (kind==='image'?'@图片':'@视频') + index;
}

// Remove just this reference, not part of a larger number. Keep the other kind's numbering intact.
export function withoutMaterial(prompt,kind,index) {
  return prompt.replace(/@(图片|视频)([0-9]+)/g,(token,label,n)=>{
    if ((kind==='image') !== (label==='图片') || n.startsWith('0') || Number(n)<index) return token;
    return Number(n)===index?'':materialTag(kind,Number(n)-1);
  });
}

export function publicMaterial(value) {
  try {
    if (!/^https:\/\/[!-~]+$/i.test(value) || value.length>4096 || /[#\\]|%(?:0[\da-f]|1[\da-f]|7f|5c)/i.test(value)) return false;
    const url=new URL(value);
    return !url.username && !url.password && !url.port && url.pathname.length>1 &&
      !value.slice(8).split('/')[0].includes('@') &&
      /^[\da-z-]+(?:\.[\da-z-]+)*\.[a-z][\da-z-]*$/i.test(url.hostname) &&
      !/\.(?:localhost|internal|lan|home|local|invalid|test|onion|arpa|localdomain)$/i.test(url.hostname);
  } catch { return false; }
}
