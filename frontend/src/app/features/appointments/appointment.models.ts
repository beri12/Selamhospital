/** Shapes the appointment service returns. Times are instants; dates are the facility's local dates. */

export interface Doctor { id: string; fullName: string; }
export interface Clinic { id: string; code: string; name: string; }

export type Weekday = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';
export const WEEKDAYS: Weekday[] = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'];

export interface Schedule {
  id: string;
  doctorId: string;
  doctorName: string;
  departmentId: string;
  departmentName: string;
  day: Weekday;
  startTime: string;
  endTime: string;
  slotMinutes: number;
  room?: string;
  validFrom: string;
  validTo?: string;
}

export interface CreateSchedule {
  doctorId: string;
  departmentId: string;
  day: Weekday;
  startTime: string;
  endTime: string;
  slotMinutes: number;
  room?: string;
  validFrom: string;
  validTo?: string;
}

export type SlotState = 'FREE' | 'BOOKED' | 'PAST';
export interface Slot {
  start: string;
  end: string;
  state: SlotState;
  departmentId: string;
  room?: string;
  appointmentId?: string;
}

export interface DayView {
  date: string;
  timeZone: string;
  doctorId: string;
  doctorName: string;
  slots: Slot[];
}

export type AppointmentType = 'CONSULTATION' | 'FOLLOW_UP' | 'REVIEW' | 'PROCEDURE';
export const APPOINTMENT_TYPES: AppointmentType[] = ['CONSULTATION', 'FOLLOW_UP', 'REVIEW', 'PROCEDURE'];

export interface Appointment {
  id: string;
  patientId: string;
  facilityId: string;
  facilityName?: string;
  /** The facility's zone: times are shown in clinic time, wherever the screen is. */
  timeZone?: string;
  doctorId: string;
  doctorName: string;
  departmentId: string;
  departmentName: string;
  room?: string;
  type: AppointmentType;
  start: string;
  end: string;
  status: 'BOOKED' | 'CHECKED_IN' | 'IN_CONSULTATION' | 'COMPLETED' | 'CANCELLED' | 'DID_NOT_ATTEND';
  reason?: string;
  cancelReason?: string;
  checkedInAt?: string;
  ticketId?: string;
  ticketNumber?: string;
}

export type TriageLevel = 'RED' | 'ORANGE' | 'YELLOW' | 'GREEN' | 'BLUE';
export const TRIAGE_LEVELS: TriageLevel[] = ['RED', 'ORANGE', 'YELLOW', 'GREEN', 'BLUE'];

export interface Ticket {
  id: string;
  number: string;
  patientId: string;
  appointmentId?: string;
  triageLevel?: TriageLevel;
  status: 'WAITING' | 'CALLED' | 'IN_ROOM' | 'SERVED' | 'ABANDONED';
  issuedAt: string;
  calledAt?: string;
  room?: string;
  scheduledStart?: string;
  doctorName?: string;
}

export interface Board {
  departmentId: string;
  departmentName: string;
  date: string;
  timeZone: string;
  tickets: Ticket[];
  servedToday: number;
}

/** What the patient service tells a list about a patient; restricted rows carry the id only. */
export interface PatientSummary {
  id: string;
  restricted: boolean;
  fullName?: string;
  sex?: string;
  dateOfBirth?: string;
  ageYears?: number;
  medicalRecordNumber?: string;
  status?: string;
}

export function words(value: string | undefined | null): string {
  if (!value) return '';
  const s = value.replace(/_/g, ' ').toLowerCase();
  return s.charAt(0).toUpperCase() + s.slice(1);
}

/** A clock time in the facility's zone, so a screen in another zone still shows clinic time. */
export function clockTime(instant: string | undefined, timeZone: string | undefined): string {
  if (!instant) return '';
  return new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', timeZone: timeZone || undefined })
    .format(new Date(instant));
}

/** Day, date and clock time in the facility's zone, for lists that span days. */
export function dayAndTime(instant: string, timeZone: string | undefined): string {
  return new Intl.DateTimeFormat('en-GB', { weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit',
    minute: '2-digit', timeZone: timeZone || undefined }).format(new Date(instant));
}
