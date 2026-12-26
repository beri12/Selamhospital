# Simulated imaging modality

A stand-in for a CT scanner, for testing the radiology workflow without one.
It reads the modality worklist, makes synthetic images, and sends them to the
PACS over DICOM, as a scanner does.

Every image is labelled "SIMULATED - NOT FOR DIAGNOSIS", and its pixels are a
plain phantom. Passing tests with this does not mean any real scanner has been
integrated.

The PACS must know this station's AE title, `SIMCT`. The Orthanc in
`infra/docker-compose.yml` and `scripts/local/selam-local.ps1 up -Pacs`
already lists it.

```bash
python -m venv .venv
.venv/bin/pip install -r requirements.txt
.venv/bin/python simulate.py --list                       # what the worklist holds
.venv/bin/python simulate.py --accession BOLE27000001     # perform one exam
.venv/bin/python simulate.py --accession BOLE27000001 --patient-id OTHER   # a wrong patient, to test the check
```

Options: `--host`, `--port` (4242), `--pacs-aet` (SELAMPACS), `--aet` (SIMCT),
`--images` (20). See `docs/radiology.md`.
