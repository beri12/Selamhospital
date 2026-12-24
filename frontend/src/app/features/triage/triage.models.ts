import { TriageLevel } from '../appointments/appointment.models';

export type VitalKind = 'TEMPERATURE' | 'PULSE' | 'RESPIRATION' | 'SYSTOLIC_BP' | 'DIASTOLIC_BP'
  | 'OXYGEN_SATURATION' | 'WEIGHT' | 'HEIGHT';

/** The form's fields, with the one unit the clinical service records each in. */
export const VITAL_FIELDS: Array<{ key: keyof Vitals; kind: VitalKind; label: string; unit: string; step: string }> = [
  { key: 'temperature', kind: 'TEMPERATURE', label: 'Temperature', unit: '°C', step: '0.1' },
  { key: 'pulse', kind: 'PULSE', label: 'Pulse', unit: '/min', step: '1' },
  { key: 'respiration', kind: 'RESPIRATION', label: 'Respiratory rate', unit: '/min', step: '1' },
  { key: 'systolic', kind: 'SYSTOLIC_BP', label: 'Systolic BP', unit: 'mmHg', step: '1' },
  { key: 'diastolic', kind: 'DIASTOLIC_BP', label: 'Diastolic BP', unit: 'mmHg', step: '1' },
  { key: 'oxygenSaturation', kind: 'OXYGEN_SATURATION', label: 'SpO₂', unit: '%', step: '1' },
  { key: 'weight', kind: 'WEIGHT', label: 'Weight', unit: 'kg', step: '0.1' },
  { key: 'height', kind: 'HEIGHT', label: 'Height', unit: 'cm', step: '0.1' }
];

export interface Vitals {
  temperature?: number;
  pulse?: number;
  respiration?: number;
  systolic?: number;
  diastolic?: number;
  oxygenSaturation?: number;
  weight?: number;
  height?: number;
}

export interface RecordTriage {
  patientId: string;
  ticketId?: string;
  appointmentId?: string;
  chiefComplaint: string;
  level: TriageLevel;
  painScore?: number;
  notes?: string;
  vitals?: Vitals;
}

export interface Vital {
  kind: VitalKind;
  value: number;
  unit: string;
  /** L, H, LL or HH against adult reference bands; null when normal or not applied. */
  flag?: 'L' | 'H' | 'LL' | 'HH' | null;
}

export interface TriageAssessment {
  id: string;
  patientId: string;
  ticketId?: string;
  appointmentId?: string;
  chiefComplaint: string;
  level: TriageLevel;
  painScore?: number;
  notes?: string;
  adultBands: boolean;
  assessedBy: string;
  assessedByName?: string;
  assessedAt: string;
  vitals: Vital[];
}

export const FLAG_TEXT: Record<string, string> = { L: 'low', H: 'high', LL: 'very low', HH: 'very high' };
