import { Tone } from '../../core/work/work.service';

/** A tinted square behind an icon. The words beside it say what it means; the colour only groups. */
export const TONES: Record<Tone, string> = {
  brand: 'bg-brand-soft text-brand-deep',
  teal: 'bg-teal-soft text-teal-deep',
  warning: 'bg-warning-soft text-caution',
  danger: 'bg-danger-soft text-critical'
};
