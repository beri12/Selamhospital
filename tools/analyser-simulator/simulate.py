#!/usr/bin/env python3
"""A simulated laboratory analyser, for testing without one. Needs only Python 3.

It sends one specimen's results the way an analyser does, HL7 v2 over MLLP or
ASTM E1394 in E1381 frames over TCP, and prints what it was answered. The
values are the ones given on the command line; it measures nothing. Passing
tests with it does not mean any real analyser has been integrated.

Usage:
    python simulate.py --barcode BOLE27010400015 --result HGB=11.2:g/dL
    python simulate.py --protocol astm --port 6000 --barcode ... --result GLU=5.1:mmol/L
"""

import argparse
import datetime
import socket
import sys


def hl7(sock, sender, barcode, results, patient, control):
    now = datetime.datetime.now().strftime("%Y%m%d%H%M%S")
    mode = "Q" if control else "P"
    lines = [
        f"MSH|^~\\&|{sender}|SIMULATED|||{now}||ORU^R01^ORU_R01|{now}|{mode}|2.5.1",
        f"PID|1||{patient}",
        f"OBR|1|{barcode}||SIM^Simulated run",
    ]
    for i, (code, value, unit) in enumerate(results, 1):
        lines.append(f"OBX|{i}|NM|{code}||{value}|{unit}|||||F|||{now}")
    sock.sendall(b"\x0b" + ("\r".join(lines) + "\r").encode() + b"\x1c\x0d")
    answer = b""
    while not answer.endswith(b"\x1c\x0d"):
        part = sock.recv(4096)
        if not part:
            sys.exit("The connection was closed without an answer.")
        answer += part
    msa = next(s for s in answer.decode().strip("\x0b\x1c\r").split("\r") if s.startswith("MSA"))
    print(msa)
    return msa.split("|")[1] == "AA"


def astm(sock, sender, barcode, results, patient, control):
    action = "Q" if control else "N"
    records = [
        f"H|\\^&|||{sender}^SIMULATED|||||||P|1",
        f"P|1|{patient}",
        f"O|1|{barcode}||^^^SIM|R||||||{action}",
    ]
    records += [f"R|{i}|^^^{code}|{value}|{unit}||||F" for i, (code, value, unit) in enumerate(results, 1)]
    records.append("L|1|N")

    def say(data):
        sock.sendall(data)
        return sock.recv(1) == b"\x06"

    if not say(b"\x05"):
        sys.exit("The laboratory did not answer.")
    kept = True
    for i, record in enumerate(records, 1):
        body = f"{i % 8}{record}\r".encode() + b"\x03"
        frame = b"\x02" + body + f"{sum(body) & 0xFF:02X}\r\n".encode()
        if not say(frame):
            kept = False
            break
    sock.sendall(b"\x04")
    print("ACK" if kept else "NAK")
    return kept


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--protocol", choices=["hl7", "astm"], default="hl7")
    p.add_argument("--host", default="localhost")
    p.add_argument("--port", type=int, help="2575 for HL7 and 6000 for ASTM unless given")
    p.add_argument("--sender", default="SIMULATOR", help="the name registered on the Analysers screen")
    p.add_argument("--barcode", required=True)
    p.add_argument("--patient-id", default="", help="a record number, to test the patient check")
    p.add_argument("--control", action="store_true", help="send it as a control run")
    p.add_argument("--result", action="append", required=True, metavar="CODE=VALUE:UNIT")
    a = p.parse_args()
    results = []
    for r in a.result:
        code, _, rest = r.partition("=")
        value, _, unit = rest.partition(":")
        results.append((code, value, unit))
    port = a.port or (2575 if a.protocol == "hl7" else 6000)
    send = hl7 if a.protocol == "hl7" else astm
    with socket.create_connection((a.host, port), timeout=15) as sock:
        ok = send(sock, a.sender, a.barcode, results, a.patient_id, a.control)
    sys.exit(0 if ok else 3)


if __name__ == "__main__":
    main()
