package health.selam.hms.laboratory.analysers;

import health.selam.hms.laboratory.analysers.AnalyserMessage.Kind;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Reading;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Specimen;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Unreadable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Reads results out of ASTM E1394 (CLSI LIS2) records, once the frames around them are off. */
final class AstmResults {

    /** F final, C a correction, R sent before. An analyser that leaves the field empty is sending its finished result. */
    private static final Set<String> FINAL = Set.of("F", "C", "R");

    static AnalyserMessage parse(String text) {
        String[] records = text.strip().split("[\r\n]+");
        if (!records[0].startsWith("H") || records[0].length() < 5) {
            throw new Unreadable("The message does not start with a header record");
        }
        char field = records[0].charAt(1);
        char component = records[0].charAt(3);
        String sender = null;
        String controlId = null;
        List<String> patientIds = List.of();
        List<Specimen> specimens = new ArrayList<>();
        for (String record : records) {
            String[] f = record.split(Pattern.quote(String.valueOf(field)), -1);
            switch (f[0].strip()) {
                case "H" -> {
                    // The delimiters are field 2 here, so H-5 stands at index 4.
                    controlId = AnalyserMessage.clean(at(f, 2));
                    sender = part(at(f, 4), component, 0);
                }
                case "P" -> patientIds = Stream.of(part(at(f, 2), component, 0), part(at(f, 3), component, 0))
                        .filter(Objects::nonNull).distinct().toList();
                case "O" -> {
                    String id = part(at(f, 2), component, 0);
                    specimens.add(new Specimen("Q".equals(at(f, 11).strip()) ? Kind.QC : Kind.PATIENT,
                            id == null ? List.of() : List.of(id), patientIds, new ArrayList<>()));
                }
                case "R" -> {
                    if (specimens.isEmpty()) {
                        throw new Unreadable("A result record came before any order record");
                    }
                    specimens.get(specimens.size() - 1).readings().add(reading(f, component));
                }
                default -> { }
            }
        }
        return new AnalyserMessage(sender, controlId, specimens.stream().filter(s -> !s.readings().isEmpty()).toList());
    }

    private static Reading reading(String[] f, char component) {
        // The universal test id is ^^^CODE: the instrument's own code is the fourth part.
        String code = part(at(f, 2), component, 3);
        for (int i = 0; code == null && i < 3; i++) {
            code = part(at(f, 2), component, i);
        }
        if (code == null) {
            throw new Unreadable("A result record has no test code");
        }
        String status = AnalyserMessage.clean(at(f, 8));
        return new Reading(code, null, AnalyserMessage.clean(at(f, 3).replace(component, ' ')),
                AnalyserMessage.unit(at(f, 4), component), AnalyserMessage.clean(at(f, 6)), status,
                status == null || FINAL.contains(status), at(f, 12));
    }

    /** Whether the records so far end with the terminator, so the message is whole. */
    static boolean complete(String text) {
        String t = text.stripTrailing();
        String last = t.substring(Math.max(t.lastIndexOf('\r'), t.lastIndexOf('\n')) + 1);
        return last.startsWith("L") && (last.length() == 1 || !Character.isLetterOrDigit(last.charAt(1)));
    }

    private static String at(String[] fields, int i) {
        return i < fields.length ? fields[i] : "";
    }

    private static String part(String s, char separator, int i) {
        String[] parts = s.split(Pattern.quote(String.valueOf(separator)), -1);
        return i < parts.length ? AnalyserMessage.clean(parts[i]) : null;
    }

    private AstmResults() {}
}
