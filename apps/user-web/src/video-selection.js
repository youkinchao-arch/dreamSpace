// The server owns all available combinations and final pricing. Never copy an
// image parameter or a client-calculated total into a video request.
export const isVideo = draft => draft?.mediaType === 'video';

export function videoDraft(task) {
  const terms=task?.videoParameters;
  return {
    mediaType:'video', prompt:task?.prompt || '', privateContent:Boolean(task?.privateContent),
    modelId:task?.modelId, modelName:task?.modelName, sourceTaskId:task?.id,
    mode:terms?.mode, resolution:task?.resolution, duration:terms?.durationSeconds,
    ratio:task?.aspectRatio, reference:task?.referenceObjectKey || null,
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
  if(!mode || !options || mode.id!==draft.mode || draft.reference && !mode.reference ||
      !mode.durations.includes(draft.duration) || !mode.resolutions.includes(draft.resolution)
      || !mode.aspectRatios.includes(draft.ratio))return null;
  return {mediaType:'video',modelId:options.model.id,modelVersion:options.model.version,
    mode:mode.id,prompt:draft.prompt.trim(),aspectRatio:draft.ratio,resolution:draft.resolution,
    durationSeconds:draft.duration,referenceObjectKey:draft.reference||null};
}
