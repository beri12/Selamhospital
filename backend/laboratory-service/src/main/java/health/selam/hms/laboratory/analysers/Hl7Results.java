package health.selam.hms.laboratory.analysers;

import health.selam.hms.laboratory.analysers.AnalyserMessage.Kind;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Reading;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Specimen;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Unreadable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads results out of HL7 v2 messages (ORU^R01, OUL^R22 to R24), and writes
 * the acknowledgement. Only the fields the laboratory uses are read; anything
 * else, including the patient's name, is not kept.
 */
final class Hl7Results {

    private static final Set<String> TYPES = Set.of("ORU^R01", "OUL^R22", "OUL^R23", "OUL^R24");

    /** The header, enough to answer even a message whose body cannot be read. */
    record Header(char field, char component, char repeat, char escape, String[] msh) {

        String get(int i) {
            // MSH-1 is the field separator itself, so MSH-n stands at n - 1.
            return i - 1 < msh.length ? msh[i - 1] : "";
        }

        String first(int i) {
            return clean(part(get(i), component, 0));
        }

        private String clean(String s) {
            return AnalyserMessage.clean(s);
        }
    }

    static Header header(String text) {
        String first = text.strip().split("[\r\n]", 2)[0];
        if (!first.startsWith("MSH") || first.length() < 8) {
            throw new Unreadable("The message does not start with an MSH segment");
        }
        char field = first.charAt(3);
        String[] msh = first.split(Pattern.quote(String.valueOf(field)), -1);
        if (msh[1].length() < 3) {
            throw new Unreadable("MSH-2 does not name the encoding characters");
        }
        return new Header(field, msh[1].charAt(0), msh[1].charAt(1), msh[1].charAt(2), msh);
    }

    static AnalyserMessage parse(String text) {
        Header h = header(text);
        String type = part(h.get(9), h.component(), 0) + "^" + part(h.get(9), h.component(), 1);
        if (!TYPES.contains(type)) {
            throw new Unreadable("Message type " + type + " is not accepted; send ORU^R01 or OUL^R22");
        }
        boolean specimenFirst = type.startsWith("OUL");
        // MSH-11: P is production. Some analysers mark control runs Q there.
        String processing = h.first(11);
        Kind messageKind = processing == null || processing.equals("P") ? Kind.PATIENT
                : processing.equals("Q") ? Kind.QC : Kind.TEST;

        List<Group> groups = new ArrayList<>();
        List<String> patientIds = List.of();
        String[] openSpecimen = null;
        Group current = null;
        for (String line : text.split("[\r\n]+")) {
            String[] f = line.split(Pattern.quote(String.valueOf(h.field())), -1);
            switch (f[0].strip()) {
                case "PID" -> {
                    patientIds = repeats(h, at(f, 3));
                    current = null;
                    openSpecimen = null;
                }
                case "SPM" -> {
                    if (specimenFirst) {
                        openSpecimen = f;
                        current = null;
                    } else if (current != null) {
                        current.specimen(h, f);
                    }
                }
                case "OBR" -> {
                    current = new Group(messageKind, patientIds);
                    current.ids.addAll(entity(h, at(f, 2)));
                    current.ids.addAll(entity(h, at(f, 3)));
                    if (openSpecimen != null) {
                        current.specimen(h, openSpecimen);
                    }
                    groups.add(current);
                }
                case "OBX" -> {
                    if (current == null) {
                        throw new Unreadable("An OBX segment came before any OBR segment");
                    }
                    Reading r = reading(h, f);
                    if (r != null) {
                        current.readings.add(r);
                    }
                }
                default -> { }
            }
        }
        return new AnalyserMessage(h.first(3), h.first(10), groups.stream().filter(g -> !g.readings.isEmpty())
                .map(g -> new Specimen(g.kind, g.ids.stream().distinct().toList(), g.patientIds, g.readings)).toList());
    }

    private static final class Group {
        private Kind kind;
        private final List<String> ids = new ArrayList<>();
        private final List<String> patientIds;
        private final List<Reading> readings = new ArrayList<>();

        Group(Kind kind, List<String> patientIds) {
            this.kind = kind;
            this.patientIds = patientIds;
        }

        void specimen(Header h, String[] spm) {
            ids.addAll(entity(h, at(spm, 2)));
            if (kind == Kind.PATIENT && "Q".equals(part(at(spm, 11), h.component(), 0))) {
                kind = Kind.QC;
            }
        }
    }

    private static Reading reading(Header h, String[] f) {
        String type = at(f, 2);
        if (type.equals("ED") || type.equals("RP")) {
            return null; // histograms and pictures, not results
        }
        String id = at(f, 3);
        String code = AnalyserMessage.clean(unescape(h, part(id, h.component(), 0)));
        if (code == null) {
            throw new Unreadable("An OBX segment has no code in OBX-3");
        }
        List<String> values = new ArrayList<>();
        for (String v : at(f, 5).split(Pattern.quote(String.valueOf(h.repeat())), -1)) {
            String[] parts = v.split(Pattern.quote(String.valueOf(h.component())), -1);
            String said = switch (type) {
                case "SN" -> String.join("", parts); // >^500, or ^7.2
                case "CE", "CWE", "CNE" -> parts.length > 1 && !parts[1].isBlank() ? parts[1] : parts[0];
                default -> v;
            };
            values.add(unescape(h, said));
        }
        String status = AnalyserMessage.clean(at(f, 11));
        String at = AnalyserMessage.clean(at(f, 19)) == null ? at(f, 14) : at(f, 19);
        return new Reading(code, AnalyserMessage.clean(unescape(h, part(id, h.component(), 1))),
                AnalyserMessage.clean(String.join(", ", values)),
                AnalyserMessage.unit(unescape(h, at(f, 6)), h.component()),
                AnalyserMessage.clean(unescape(h, at(f, 8))), status, "F".equals(status) || "C".equals(status),
                part(at, h.component(), 0));
    }

    /** The acknowledgement: AA kept, AE could not be kept now, AR never will be. */
    static String acknowledge(Header h, String code, String text, String id, String stamp) {
        String f = String.valueOf(h.field());
        String enc = "" + h.component() + h.repeat() + h.escape() + "&";
        String version = h.get(12).isBlank() ? "2.5.1" : h.get(12);
        String mode = h.get(11).isBlank() ? "P" : h.get(11);
        String event = part(h.get(9), h.component(), 1);
        String safe = text == null ? "" : text.replaceAll("[\\p{Cntrl}|^~\\\\&]", " ");
        return "MSH" + f + enc + f + "SELAM" + f + "LAB" + f + h.get(3) + f + h.get(4) + f + stamp + f + f
                + "ACK" + h.component() + event + f + id + f + mode + f + version + "\r"
                + "MSA" + f + code + f + h.get(10) + f + safe + "\r";
    }

    private static List<String> repeats(Header h, String field) {
        return Arrays.stream(field.split(Pattern.quote(String.valueOf(h.repeat())), -1))
                .map(r -> AnalyserMessage.clean(unescape(h, part(r, h.component(), 0))))
                .filter(java.util.Objects::nonNull).distinct().toList();
    }

    /** An identifier, or in SPM-2 a pair of them, each with subcomponents. */
    private static List<String> entity(Header h, String field) {
        List<String> out = new ArrayList<>();
        for (String c : field.split(Pattern.quote(String.valueOf(h.component())), -1)) {
            String id = AnalyserMessage.clean(unescape(h, part(c, '&', 0)));
            if (id != null) {
                out.add(id);
            }
        }
        return out;
    }

    private static String at(String[] fields, int i) {
        return i < fields.length ? fields[i] : "";
    }

    private static String part(String s, char separator, int i) {
        String[] parts = s.split(Pattern.quote(String.valueOf(separator)), -1);
        return i < parts.length ? parts[i] : "";
    }

    private static String unescape(Header h, String s) {
        if (s.indexOf(h.escape()) < 0) {
            return s;
        }
        String e = String.valueOf(h.escape());
        return s.replace(e + "F" + e, String.valueOf(h.field())).replace(e + "S" + e, String.valueOf(h.component()))
                .replace(e + "T" + e, "&").replace(e + "R" + e, String.valueOf(h.repeat())).replace(e + "E" + e, e);
    }

    private Hl7Results() {}
}
