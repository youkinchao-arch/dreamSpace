export type DateRangePickerMode = 'date-range' | 'datetime-range' | 'single-date';

export interface DateRangeSelection {
  from: string;
  to: string;
  mode: DateRangePickerMode;
  preset: string;
}

export interface DateRangePickerOptions {
  mode?: DateRangePickerMode;
  locale?: string;
  from?: string;
  to?: string;
  presets?: string[];
  disabled?: boolean;
  defaultToday?: boolean;
  requireCompleteRange?: boolean;
  onApply?: (range: DateRangeSelection) => void;
}

export function dateRangeForPreset(key: string, mode?: DateRangePickerMode, referenceDate?: Date): { from: string; to: string };
export function mountDateRangePicker(host: HTMLElement, options?: DateRangePickerOptions): {
  setRange(range: Partial<DateRangeSelection>): void;
  setLocale(locale: string): void;
  setDisabled(disabled: boolean): void;
  destroy(): void;
};
