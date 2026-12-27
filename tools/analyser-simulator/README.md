# Simulated laboratory analyser

Sends one specimen's results as an analyser does, over HL7 v2 (MLLP) or ASTM,
and prints the answer. It needs Python 3 and nothing else.

The values are the ones you type: it measures nothing. Passing tests with this
does not mean any real analyser has been integrated.

Register it first on the **Analysers** screen, with the name `SIMULATOR`.

```bash
python simulate.py --barcode BOLE27010400015 --result HGB=11.2:g/dL
```

```bash
python simulate.py --protocol astm --barcode BOLE27010400015 --result HGB=11.2:g/dL
```

Other options: `--host`, `--port` (2575 for HL7, 6000 for ASTM), `--sender`,
`--patient-id` (a record number, to test the patient check) and `--control`.
It exits with 3 when the laboratory refused the message. See `docs/laboratory.md`.
