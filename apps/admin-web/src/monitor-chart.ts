export interface MonitorSeries { key:string; label:string; color:string; values:Array<number|null> }

export function sampleNumber(value:unknown):number|null {
  if (value == null || value === '') return null;
  const number = Number(value);
  return Number.isFinite(number) && number >= 0 ? number : null;
}

export function sampleRate(successes:unknown, completed:unknown):number|null {
  const numerator = sampleNumber(successes), denominator = sampleNumber(completed);
  return numerator != null && denominator != null && denominator > 0 && numerator <= denominator
    ? numerator / denominator * 100 : null;
}

export function axisMaximum(values:Array<number|null>):number {
  const highest = Math.max(1, ...values.filter((value):value is number => value != null));
  const magnitude = 10 ** Math.floor(Math.log10(highest));
  return [1, 2, 5, 10].map(step => step * magnitude).find(value => value >= highest) || highest;
}

export function linePath(values:Array<number|null>, x:(index:number)=>number, y:(value:number)=>number):string {
  return values.map((value,index) => value == null ? '' : `${index > 0 && values[index-1] != null ? 'L' : 'M'}${x(index)},${y(value)}`).join(' ');
}

export function displaySample(value:number|null, unit:'count'|'ms'|'percent'):string {
  if (value == null) return '无样本';
  if (unit === 'percent') return `${value.toFixed(1)}%`;
  if (unit === 'ms') return value >= 1000 ? `${(value / 1000).toFixed(2)} s` : `${Math.round(value)} ms`;
  return value.toLocaleString('zh-CN', { maximumFractionDigits:0 });
}
