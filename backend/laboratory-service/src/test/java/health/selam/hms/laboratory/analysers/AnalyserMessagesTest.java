package health.selam.hms.laboratory.analysers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import health.selam.hms.laboratory.analysers.AnalyserMessage.Kind;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Reading;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Specimen;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Unreadable;
import health.selam.hms.laboratory.catalogue.CatalogueDtos.AnalyteView;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AnalyserMessagesTest {

    private static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");
    private static final AnalyteView HGB = new AnalyteView("HGB", "Haemoglobin", "NUMERIC", "g/dL", 1, List.of(), null);

    @Test
    @DisplayName("ORU^R01: barcode from OBR or SPM, values as sent, pictures left out")
    void oru() {
        AnalyserMessage m = Hl7Results.parse(String.join("\r",
                "MSH|^~\\&|HEMA-1|LAB|||20270104081500||ORU^R01^ORU_R01|77|P|2.5.1",
                "PID|1||BOLE-000001^^^SELAM^MR~X9||Kebede^Almaz",
                "OBR|1|BOLE27010400015||CBC^Blood count",
                "OBX|1|NM|718-7^Haemoglobin^LN||11.24|g/dL|12-16|L|||F|||20270104081400",
                "OBX|2|NM|WBC||6.1|10^9/L||N|||F",
                "OBX|3|SN|PLT||>^500|10*9/L||H|||P",
                "OBX|4|ED|HIST||^image^png^Base64^AAAA||||||F",
                "OBX|5|ST|NOTE||a\\T\\b \\S\\ c||||||F",
                "SPM|1|P1&X^BOLE27010400015||EDTA|||||||P"));
        assertThat(m.sender()).isEqualTo("HEMA-1");
        assertThat(m.controlId()).isEqualTo("77");
        Specimen s = m.specimens().get(0);
        assertThat(s.kind()).isEqualTo(Kind.PATIENT);
        assertThat(s.ids()).containsExactly("BOLE27010400015", "P1");
        assertThat(s.patientIds()).containsExactly("BOLE-000001", "X9");
        assertThat(s.readings()).extracting(Reading::code).containsExactly("718-7", "WBC", "PLT", "NOTE");
        assertThat(s.readings()).extracting(Reading::value).containsExactly("11.24", "6.1", ">500", "a&b ^ c");
        assertThat(s.readings()).extracting(Reading::unit).containsExactly("g/dL", "10^9/L", "10*9/L", null);
        assertThat(s.readings()).extracting(Reading::isFinal).containsExactly(true, true, false, true);
        assertThat(AnalyserMessage.instant(s.readings().get(0).analysedAt(), ADDIS))
                .isEqualTo(Instant.parse("2027-01-04T05:14:00Z"));
    }

    @Test
    @DisplayName("OUL^R22: each specimen comes before its own orders; control specimens are told apart")
    void oul() {
        AnalyserMessage m = Hl7Results.parse(String.join("\r",
                "MSH|^~\\&|CHEM|LAB|||20270104||OUL^R22|1|P|2.5.1",
                "SPM|1|A1||SER|||||||P", "OBR|1|||GLU", "OBX|1|NM|GLU||5.1|mmol/L|||||F",
                "SPM|2|QC1||SER|||||||Q", "OBR|2|||GLU", "OBX|1|NM|GLU||9.9|mmol/L|||||F"));
        assertThat(m.specimens()).extracting(Specimen::kind).containsExactly(Kind.PATIENT, Kind.QC);
        assertThat(m.specimens()).extracting(Specimen::ids).containsExactly(List.of("A1"), List.of("QC1"));
    }

    @Test
    @DisplayName("Training and control messages are never a patient's; other messages are refused")
    void kinds() {
        String oru = "MSH|^~\\&|A||||1||ORU^R01|1|%s|2.3.1\rOBR|1|B\rOBX|1|NM|X||1||||||F";
        assertThat(Hl7Results.parse(oru.formatted("Q")).specimens().get(0).kind()).isEqualTo(Kind.QC);
        assertThat(Hl7Results.parse(oru.formatted("T")).specimens().get(0).kind()).isEqualTo(Kind.TEST);
        assertThatThrownBy(() -> Hl7Results.parse(oru.formatted("P").replace("ORU^R01", "ADT^A01")))
                .isInstanceOf(Unreadable.class);
        assertThatThrownBy(() -> Hl7Results.parse("hello")).isInstanceOf(Unreadable.class);
        Hl7Results.Header h = Hl7Results.header(oru.formatted("P"));
        assertThat(Hl7Results.acknowledge(h, "AR", "no|way", "id1", "20270104"))
                .isEqualTo("MSH|^~\\&|SELAM|LAB|A||20270104||ACK^R01|id1|P|2.3.1\rMSA|AR|1|no way\r");
    }

    @Test
    @DisplayName("ASTM: orders, results and controls")
    void astm() {
        String text = String.join("\r", "H|\\^&|||CHEM-2^1.0|||||||P|1|20270104", "P|1|BOLE-000001",
                "O|1|BOLE27010400015||^^^GLU|R||||||N", "R|1|^^^GLU|5.14|mmol/L||N||F||||20270104081400",
                "R|2|^^^HIV|NON REACTIVE||||", "O|2|CTRL||^^^GLU|R||||||Q", "R|1|^^^GLU|10|mmol/L||||P", "L|1|N", "");
        AnalyserMessage m = AstmResults.parse(text);
        assertThat(m.sender()).isEqualTo("CHEM-2");
        assertThat(m.specimens()).extracting(Specimen::kind).containsExactly(Kind.PATIENT, Kind.QC);
        assertThat(m.specimens().get(0).patientIds()).containsExactly("BOLE-000001");
        assertThat(m.specimens().get(0).readings()).extracting(Reading::code).containsExactly("GLU", "HIV");
        assertThat(m.specimens().get(0).readings()).extracting(Reading::isFinal).containsExactly(true, true);
        assertThat(m.specimens().get(1).readings().get(0).isFinal()).isFalse();
        assertThat(AstmResults.complete(text)).isTrue();
        assertThat(AstmResults.complete("H|\\^&\rP|1\r")).isFalse();
    }

    @Test
    @DisplayName("Nothing is guessed: units must match, and only a plain final number is a number")
    void usable() {
        assertThat(AnalyserRules.check("11.25", "g/dL", true, HGB, null).number()).isEqualByComparingTo("11.3");
        assertThat(AnalyserRules.check("112", "g/L", true, HGB, null).problem()).contains("g/L", "g/dL");
        assertThat(AnalyserRules.check("11.2", "G/DL", true, HGB, null).problem()).isNotNull();
        assertThat(AnalyserRules.check("11.2", "G/DL", true, HGB, "G/DL").number()).isEqualByComparingTo("11.2");
        assertThat(AnalyserRules.check("11.2", null, true, HGB, null).problem()).contains("no unit");
        assertThat(AnalyserRules.check(">25", "g/dL", true, HGB, null).problem()).contains(">25");
        assertThat(AnalyserRules.check("11,2", "g/dL", true, HGB, null).problem()).isNotNull();
        assertThat(AnalyserRules.check("11.2", "g/dL", false, HGB, null).problem()).contains("not final");
        assertThat(AnalyserRules.check(null, "g/dL", true, HGB, null).problem()).contains("no value");
        AnalyteView film = new AnalyteView("FILM", "Film", "TEXT", null, null, List.of(), null);
        assertThat(AnalyserRules.check("Normal", null, true, film, null).text()).isEqualTo("Normal");
    }
}
