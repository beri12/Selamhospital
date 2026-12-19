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
MRN-000001 (Selam Bole Hospital)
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

### Why not the MRN, as the roadmap first said

Every facility numbers its MRNs from `MRN-000001`. An MRN barcode scanned at
another branch would open a different person there; the browser check shows
this. Card numbers are unique across the organisation, so the barcodes carry
the card number. A typed MRN still works, but only at the facility that issued
it.

Facility-prefixed MRNs would need the patient service to know facility codes,
which belong to the organisation service. Until then the MRN stays local
by design.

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

`GET /api/v1/patients/lookup?identifier=...` accepts a card number, or an MRN of
the facility the user is working at. It trims spaces and accepts lower case.

| Value | Result |
|---|---|
| A valid card number from this organisation | The record. The usual branch rule applies: another branch's patient gets 403 unless the user is assigned there or uses break glass. |
| A card number of a merged record | The surviving record, with `mergedFromId` naming the old one; the screen says so |
| A card number with a wrong or swapped character | 400 `CARD_NUMBER_INVALID`, never someone else's record |
| A card number from another organisation, or an unknown MRN | 404 `CARD_NUMBER_NOT_FOUND` |
| An MRN with no facility selected | 409 `NO_FACILITY_SELECTED` |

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
- **`PatientCardIT` (3, over HTTP):**
  - first card, then replacements with reasons and numbering;
  - role and branch refusals, audited with their outcomes;
  - lookup by card number, case and spacing, misreads refused, branch and
    organisation isolation;
  - the same MRN naming two people at two branches;
  - old-format numbers;
  - merged records.
- **`code128.spec.ts` (5, Karma):** the symbol table, a hand-computed check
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
- Facility-prefixed MRNs, as above.
