# Patient card

The card a patient carries between visits, and how a desk opens their record
from it. The patient service holds the data (port 8082). The Angular
workstation draws, prints and scans the card.

## What is on the card

ID-1 size, 85.6 by 54 mm, the size of a bank card.

```
SELAM BOLE HOSPITAL                         ┌──────┐
Meseret Alemu Tadesse                       │  QR  │
Female, born 14 Mar 1988                    └──────┘
BOLE-000001 (Selam Bole Hospital)
║║│║║│║│║║║│║║│║│║║║║│║│║║│║║║│║║║│║║│║║║│║║║│║
SLM-8QFH-QGBB-C                  Card 1, 19 Dec 2026
```

The text shows the facility that printed the card, the name, sex and date of
birth (marked when estimated), and the MRN with the facility that issued it.
Below the barcode come the card number, and the card's issue number and date.

**Both barcodes carry the card number (the master identifier) and nothing
else.**

- Code 128 is for the one-dimensional USB scanners most reception desks have.
  QR is for phone cameras and the Flutter apps.
- Neither barcode carries a name or date of birth. A lost card tells a finder
  nothing that is not already printed on it.

### Why the barcodes do not carry the MRN

The card number has a check character, so a misread scan is refused instead
of opening someone else. MRNs have no check character.

### MRNs

New MRNs carry the code of the facility that issued them: `BOLE-000001`,
`PIASSA-000001`. Each facility numbers from 1, and the code keeps the numbers
apart. A typed MRN opens its record from any desk in the organisation, and the
usual branch rule then decides who may see it.

- **Where the code comes from:** the patient service keeps its own copy of the
  organisation's facilities (`facility_reference`), fed by the organisation
  service's `selam.facility` events.
- **Registration is refused:**
  - at a facility not yet in that copy (`FACILITY_NOT_KNOWN`);
  - at a closed facility (`FACILITY_INACTIVE`);
  - at a facility of another organisation, even when a token names it
    (`FACILITY_NOT_KNOWN`).

  Before this change, any facility id in the token was accepted.
- **A new facility:** its event normally arrives within seconds of creating
  it. If Kafka is down at that moment, registration there waits until the
  broker returns.
- **Late events:** an event older than the state already held is ignored, so a
  replay never reopens a closed facility.
- **Unreadable events:** go to `selam.dlq` with the reason. Any other failure
  is retried until it succeeds.

MRNs issued before facility codes read `MRN-000123` and stay on the record.
Those only resolve at the facility the user is working at, as before. If an
organisation ever gave a facility the code `MRN`, typed `MRN-...` numbers
would resolve at that facility instead.

## Card numbers

`SLM-XXXX-XXXX-C`, built by `MasterIdentifier` in the patient service:

- **Eight random characters** from Crockford's base 32 (no I, L, O or U). That
  allows about a trillion values. Registration checks a new value is unused
  before keeping it, and the unique index is the final guard.
- **One Damm check character.** The check runs over the quasigroup
  `x * y = 2x + y` in GF(32). It catches every single wrong character and every
  swap of two adjacent characters. Unit tests check both properties
  exhaustively for random samples. ISO 7064 MOD 37,36 was tried first, and
  those same tests showed it misses some adjacent swaps.
- **Older card numbers still work.** Before this change, card numbers were the
  first 8 hexadecimal characters of the patient's UUID. That allowed about 4
  billion values, so collisions would have become likely at tens of thousands
  of patients. New registrations get the new format. Old numbers (`SLM-` and 8
  hexadecimal characters) carry no check character but still resolve, because
  they are printed on cards.

## Printing

`POST /api/v1/patients/{id}/cards` with `{"reason": ...}` records the card
first and returns what to print. Printing follows; every card in a patient's
hand is in the history.

- **Who can print:** `RECEPTIONIST`, `MEDICAL_RECORDS` or `HOSPITAL_ADMIN`,
  for a patient whose home facility they can reach. The facility they are
  working at is recorded.
- **Reasons:**
  - `FIRST` is only for the first card.
  - Every later card is `LOST`, `DAMAGED` or `DETAILS_CHANGED`. A printer
    failure counts as `DAMAGED`.
- **Refused:**
  - merged records (`PATIENT_MERGED`; print from the surviving record);
  - deceased patients (`PATIENT_DECEASED`);
  - no facility selected (`NO_FACILITY_SELECTED`).
- **Numbering:** the patient row is locked while a card is numbered, so two
  desks cannot give out the same card number.
- **History:** `GET /api/v1/patients/{id}/cards` lists every card, newest
  first.
- **Audit:** each attempt, including refused ones, is audited as
  `PATIENT_CARD_ISSUE`.

On the workstation (`/patients/:id`), the button says "Print first card" or
"Print replacement card", with a reason.

1. The card is recorded first.
2. The browser's print dialog then opens with only the card, on one
   card-sized page. `shared/barcode/print-card.ts` copies the card into its
   own element, hides everything else, and adds the card page size only for
   that print.

The Code 128 and QR drawings are SVG paths generated in the browser
(`shared/barcode/code128.ts`, written here, and `qr.ts`, which uses the
`qrcode` package's encoder). No markup is inserted.

## Opening a record from a card

`GET /api/v1/patients/lookup?identifier=...` accepts a card number or an MRN. It
trims spaces and accepts lower case.

| Value | Result |
|---|---|
| A valid card number from this organisation | The record. The usual branch rule applies: another branch's patient gets 403 unless the user is assigned there or uses break glass. |
| A card number of a merged record | The surviving record, with `mergedFromId` naming the old one; the screen says so |
| A card number with a wrong or swapped character | 400 `CARD_NUMBER_INVALID`, never someone else's record |
| An MRN such as `BOLE-000123` | The record, from any desk in the organisation, with the same branch rule |
| An old MRN such as `MRN-000123` | The record if it was issued at the facility the user is working at; 409 `NO_FACILITY_SELECTED` with no facility |
| A card number from another organisation, an unknown MRN, or an unknown facility code | 404 `CARD_NUMBER_NOT_FOUND` |
| Anything else, such as a name | 400 `CARD_NUMBER_INVALID`; use search |

Every lookup is audited as `PATIENT_LOOKUP`.

On the workstation, anyone holding `patient.read` has a "Scan or type card
number" field in the top bar. A desk scanner types the number and presses
Enter, so scanning and typing work the same way. A refusal is shown under the
field, which is ready for the next scan.

## Tests

- **`MasterIdentifierTest` (5):**
  - the format;
  - every single-character error and every adjacent swap is rejected;
  - old numbers still resolve;
  - generated numbers spread across the whole range.
- **`PatientCardIT` (4, over HTTP):**
  - first card, then replacements with reasons and numbering;
  - role and branch refusals, audited with their outcomes;
  - lookup by card number, case and spacing, misreads refused, branch and
    organisation isolation;
  - MRNs with facility codes: `BOLE-000001` and `PIASSA-000001`, each opening
    its own patient; a Bole MRN typed at Piassa is refused by the branch rule
    and opens for someone assigned to both; an old `MRN-` number only at its
    own facility;
  - registration refused at unknown, foreign and closed facilities;
  - old-format numbers;
  - merged records.
- **`FacilityEventsIT` (2, real Kafka):**
  - facility events through the consumer, then MRNs `BOLE-000001` and
    `BOLE-000002`;
  - a closure stops registration;
  - a late older event is ignored, and an unused event type is skipped;
  - four unreadable events go to the dead letter topic, and the event behind
    them is still applied.
- **`code128.spec.ts` (5, Vitest):** the symbol table, a hand-computed check
  symbol, layout, and refused characters, plus the QR size for a card number.
- **Browser check** (Playwright, against the identity, organisation and
  patient services on PostgreSQL), not in CI:
  - register;
  - print the first card and a lost-card replacement;
  - only the card prints, on one 85.6 × 54 mm page;
  - scan by card number and by MRN; a misread is refused;
  - another hospital's desk is refused the card and does not find the MRN.

  Both barcodes were decoded by ZXing, a reader independent of this code, from
  the screenshot and from the printed PDF rendered at 300 and 203 dpi.

## Not done

- Camera scanning in the browser. USB scanners and typing cover the desk; the
  Flutter apps will read the QR.
- A photo on the card.
- Printing on card printers through a driver other than the browser's print
  dialog. Not tested on a physical printer.
- Existing `MRN-` numbers are not renumbered. They are printed on cards and
  paper records.
