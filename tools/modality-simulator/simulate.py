#!/usr/bin/env python3
"""A simulated imaging modality, for testing the radiology workflow without a scanner.

It does what a real scanner does with a PACS, over standard DICOM:
1. asks the modality worklist (C-FIND) for a booked exam, by accession number;
2. makes a series of synthetic images for it: a plain phantom, no patient anatomy;
3. sends them to the PACS (C-STORE), under the worklist's Study Instance UID.

Every image says it is simulated: the manufacturer, the series description,
the image comments and the pixels themselves. It is not a scanner, and passing
tests with it does not mean any real scanner has been integrated.

Usage:
    python simulate.py --list
    python simulate.py --accession BOLE27000001
    python simulate.py --accession BOLE27000001 --patient-id WRONG   # a mismatch, to test the check
"""

import argparse
import datetime
import sys

import numpy as np
from pydicom.dataset import Dataset, FileMetaDataset
from pydicom.uid import ExplicitVRLittleEndian, generate_uid
from pynetdicom import AE
from pynetdicom.sop_class import (
    CTImageStorage,
    ModalityWorklistInformationFind,
    SecondaryCaptureImageStorage,
)

MANUFACTURER = "Selam modality simulator"
LABEL = "SIMULATED - NOT FOR DIAGNOSIS"


def worklist(host, port, pacs_aet, our_aet, accession=None):
    """The worklist entries for this station, or for one accession number."""
    query = Dataset()
    query.PatientName = ""
    query.PatientID = ""
    query.PatientBirthDate = ""
    query.PatientSex = ""
    query.AccessionNumber = accession or ""
    query.StudyInstanceUID = ""
    query.RequestedProcedureDescription = ""
    step = Dataset()
    step.Modality = ""
    step.ScheduledStationAETitle = ""
    step.ScheduledProcedureStepStartDate = ""
    step.ScheduledProcedureStepStartTime = ""
    step.ScheduledProcedureStepDescription = ""
    query.ScheduledProcedureStepSequence = [step]

    ae = AE(ae_title=our_aet)
    ae.add_requested_context(ModalityWorklistInformationFind)
    assoc = ae.associate(host, port, ae_title=pacs_aet)
    if not assoc.is_established:
        sys.exit(f"Could not reach the worklist at {pacs_aet}@{host}:{port}")
    found = []
    try:
        for status, identifier in assoc.send_c_find(query, ModalityWorklistInformationFind):
            if not status or "Status" not in status:
                sys.exit("The worklist gave no answer: the PACS may not know this station's AE title.")
            if status.Status in (0xFF00, 0xFF01) and identifier is not None:
                found.append(identifier)
            elif status.Status != 0x0000:
                sys.exit(f"The worklist refused the query: status 0x{status.Status:04X}. "
                         "The PACS may not know this station's AE title.")
    finally:
        assoc.release()
    return found


def phantom(index, total, size=256):
    """A disc whose size changes from slice to slice, and the word SIMULATED in pixels: nothing anatomical."""
    y, x = np.mgrid[0:size, 0:size]
    centre = size / 2
    radius = size * (0.25 + 0.15 * np.sin(np.pi * (index + 1) / (total + 1)))
    image = np.full((size, size), -1000, dtype=np.int16)  # air, in Hounsfield units
    image[(x - centre) ** 2 + (y - centre) ** 2 <= radius ** 2] = 40  # soft tissue
    image[(x - centre) ** 2 + (y - centre) ** 2 <= (radius * 0.4) ** 2] = 300
    image[8:24, 8:size - 8] = 1000  # a bright band across the top: plainly not a body
    return image


def images(entry, count, patient_id_override=None):
    now = datetime.datetime.now()
    step = entry.ScheduledProcedureStepSequence[0]
    modality = str(step.get("Modality", "CT")) or "CT"
    ct = modality == "CT"
    series_uid = generate_uid()
    frame_uid = generate_uid()
    out = []
    for i in range(count):
        ds = Dataset()
        sop_uid = generate_uid()
        meta = FileMetaDataset()
        meta.MediaStorageSOPClassUID = CTImageStorage if ct else SecondaryCaptureImageStorage
        meta.MediaStorageSOPInstanceUID = sop_uid
        meta.TransferSyntaxUID = ExplicitVRLittleEndian
        ds.file_meta = meta
        ds.SOPClassUID = meta.MediaStorageSOPClassUID
        ds.SOPInstanceUID = sop_uid
        ds.SpecificCharacterSet = "ISO_IR 192"

        # Who and which exam: from the worklist, as a scanner would take them.
        ds.PatientName = entry.get("PatientName", "")
        ds.PatientID = patient_id_override or entry.get("PatientID", "")
        ds.PatientBirthDate = entry.get("PatientBirthDate", "")
        ds.PatientSex = entry.get("PatientSex", "")
        ds.AccessionNumber = entry.get("AccessionNumber", "")
        ds.StudyInstanceUID = entry.get("StudyInstanceUID") or generate_uid()
        ds.StudyDescription = entry.get("RequestedProcedureDescription", "")
        ds.StudyDate = ds.SeriesDate = ds.ContentDate = now.strftime("%Y%m%d")
        ds.StudyTime = ds.SeriesTime = ds.ContentTime = now.strftime("%H%M%S")
        ds.StudyID = "1"

        # What made it, said plainly.
        ds.Modality = modality
        ds.Manufacturer = MANUFACTURER
        ds.ManufacturerModelName = "SIMULATOR"
        ds.StationName = "SIMULATOR"
        ds.SeriesDescription = LABEL
        ds.ImageComments = LABEL + ": synthetic phantom made by tools/modality-simulator"
        ds.BurnedInAnnotation = "NO"
        ds.SeriesInstanceUID = series_uid
        ds.SeriesNumber = 1
        ds.InstanceNumber = i + 1
        ds.FrameOfReferenceUID = frame_uid
        ds.ImageType = ["DERIVED", "SECONDARY"]
        if not ct:
            ds.ConversionType = "SYN"

        pixels = phantom(i, count)
        ds.Rows, ds.Columns = pixels.shape
        ds.SamplesPerPixel = 1
        ds.PhotometricInterpretation = "MONOCHROME2"
        ds.BitsAllocated = 16
        ds.BitsStored = 16
        ds.HighBit = 15
        ds.PixelRepresentation = 1
        ds.PixelSpacing = [1, 1]
        ds.SliceThickness = 5
        ds.ImagePositionPatient = [-128, -128, i * 5]
        ds.ImageOrientationPatient = [1, 0, 0, 0, 1, 0]
        ds.SliceLocation = i * 5
        ds.RescaleIntercept = 0
        ds.RescaleSlope = 1
        ds.WindowCenter = 40
        ds.WindowWidth = 400
        ds.PixelData = pixels.tobytes()
        out.append(ds)
    return out


def send(host, port, pacs_aet, our_aet, datasets):
    ae = AE(ae_title=our_aet)
    for c in {d.SOPClassUID for d in datasets}:
        ae.add_requested_context(c, ExplicitVRLittleEndian)
    assoc = ae.associate(host, port, ae_title=pacs_aet)
    if not assoc.is_established:
        sys.exit(f"Could not reach the PACS at {pacs_aet}@{host}:{port}")
    try:
        for d in datasets:
            status = assoc.send_c_store(d)
            if not status or status.Status != 0x0000:
                sys.exit(f"The PACS refused image {d.InstanceNumber}: {status}")
    finally:
        assoc.release()


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--host", default="localhost")
    p.add_argument("--port", type=int, default=4242)
    p.add_argument("--pacs-aet", default="SELAMPACS", help="the PACS's AE title")
    p.add_argument("--aet", default="SIMCT", help="this simulator's AE title")
    p.add_argument("--list", action="store_true", help="show the worklist and stop")
    p.add_argument("--accession", help="the exam to perform")
    p.add_argument("--images", type=int, default=20)
    p.add_argument("--patient-id", help="send under another patient ID, to test that the mismatch is caught")
    a = p.parse_args()

    if a.list or not a.accession:
        for e in worklist(a.host, a.port, a.pacs_aet, a.aet):
            step = e.ScheduledProcedureStepSequence[0]
            print(f"{e.get('AccessionNumber', '')}\t{step.get('Modality', '')}\t{e.get('PatientID', '')}\t"
                  f"{e.get('PatientName', '')}\t{e.get('RequestedProcedureDescription', '')}")
        return
    found = worklist(a.host, a.port, a.pacs_aet, a.aet, a.accession)
    if len(found) != 1:
        sys.exit(f"The worklist has {len(found)} entries for accession {a.accession}; expected one.")
    entry = found[0]
    datasets = images(entry, a.images, a.patient_id)
    send(a.host, a.port, a.pacs_aet, a.aet, datasets)
    print(f"Sent {len(datasets)} simulated images for {a.accession}, study {datasets[0].StudyInstanceUID}")


if __name__ == "__main__":
    main()
