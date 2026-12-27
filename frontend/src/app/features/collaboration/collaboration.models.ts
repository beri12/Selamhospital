/** Staff messages and tasks, as the notification service answers them. */
export interface Colleague { id: string; fullName: string; roles: string[]; }

export interface Message {
  id: string;
  /** Counts within the conversation, without gaps. */
  seq: number;
  senderId: string;
  senderName: string;
  body: string;
  patientId: string | null;
  sentAt: string;
}

export interface Participant extends Colleague { working: boolean; lastReadSeq: number; }

export interface Conversation {
  id: string;
  subject: string | null;
  direct: boolean;
  participants: Participant[];
  lastMessage: Message;
  unread: number;
  lastMessageAt: string;
}

export type TaskView = 'mine' | 'team' | 'sent' | 'finished';

export interface Task {
  id: string;
  title: string;
  details: string | null;
  priority: 'ROUTINE' | 'URGENT';
  dueAt: string | null;
  patientId: string | null;
  assigneeId: string | null;
  assigneeName: string | null;
  assigneeRole: string | null;
  status: 'OPEN' | 'DONE' | 'CANCELLED';
  createdBy: string;
  createdByName: string;
  createdAt: string;
  closedByName: string | null;
  closedAt: string | null;
  closeNote: string | null;
}

export interface TaskEvent {
  action: 'CREATED' | 'TAKEN' | 'REASSIGNED' | 'DONE' | 'CANCELLED';
  byName: string;
  givenTo: string | null;
  note: string | null;
  at: string;
}

export interface NewTask {
  title: string;
  details?: string;
  priority: 'ROUTINE' | 'URGENT';
  /** The branch's local time, YYYY-MM-DDTHH:mm. */
  dueAt?: string;
  assigneeId?: string;
  assigneeRole?: string;
  patientId?: string;
}

/** A group's subject, or the other person's name. */
export function titleOf(c: Conversation, me: string | undefined): string {
  return c.subject ?? c.participants.find((p) => p.id !== me)?.fullName ?? 'Conversation';
}

export function overdue(t: Task, now: number): boolean {
  return t.status === 'OPEN' && !!t.dueAt && new Date(t.dueAt).getTime() < now;
}
