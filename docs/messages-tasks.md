# Messages and tasks

Staff write to each other and give each other work. Both live in the notification service
(`backend/notification-service`, port 8091, database `notification_db`). In Angular they are the
**Messages** and **Tasks** screens (`frontend/src/app/features/collaboration`). Every member of
staff has them, here and in the Selam Staff mobile app (`docs/mobile.md`); accounts that are only a patient's or a guardian's are refused.

## Messages

- A conversation is between two people, or a group with a subject. Two people always share the
  same one. A group's people are fixed when it starts.
- Only the people in a conversation can read it. Anyone else, administrators included, gets
  `CONVERSATION_NOT_FOUND`. The people keep it when they work at another branch.
- New conversations are with colleagues of the branch the sender is working at.
- A message is never edited or deleted; the database refuses it. There is no retention limit yet.
- The sender sees who has read the last message.
- The bell says who wrote, not what.
- An open conversation looks for new messages every five seconds, and other screens every twenty.

## Tasks

- A task belongs to one branch, and is for one person or for a role there.
- A task for a role waits until one person takes it. If two try at once, one gets it and the other
  is told who has it.
- Only the person who has the task finishes it. They can hand it over and must say why. Its author
  can hand it over, or cancel it with a reason.
- Its author, the person who has it, and the role it was given to can see it. Everything done to it
  is kept in its history. A closed task cannot change.
- A due time is the branch's local time. An overdue task is marked and shown on the dashboard.
- A task is not an order. Tests, imaging, medicines and doses stay on their own screens.

## Patients

A message or task may name one patient. The patient service checks that the sender may open the
record. Only the identifier is stored; each reader's screen asks for the name under that reader's
own rules. Someone who may not open the record sees no name, but does see the text that was written.

## Data from other services

| Topic | Used for |
| --- | --- |
| `selam.staff` | Names, roles, branches and whether an account is active |
| `selam.facility` | Whether the branch is open, and its time zone |

Someone whose staff event has not arrived is added from their own token when they first sign in.
On an older installation whose Kafka no longer holds the staff events, colleagues therefore appear
as they sign in, or when an administrator saves their account again.

Starting, sending and every change to a task are in the audit trail, without the text. Reading is not.

## API

- `GET /api/v1/colleagues`
- `GET /api/v1/messages/conversations`, `POST` to start one; `GET /{id}`
- `GET /api/v1/messages/conversations/{id}/messages?before=|after=`, `POST` to send
- `POST /api/v1/messages/conversations/{id}/read`
- `GET /api/v1/tasks?view=mine|team|sent|finished`, `POST` to create; `GET /{id}` with its history
- `POST /api/v1/tasks/{id}/take`, `/assign`, `/complete`, `/cancel`

## Not built

- Phone push notifications: the staff app shows messages only while it is open.
- Attachments, and adding people to a group.
- Paging or calling someone: a message waits until the person looks at a workstation or the app. Do not use it
  for an emergency.
- SMS and email. Their tables exist and nothing uses them.
