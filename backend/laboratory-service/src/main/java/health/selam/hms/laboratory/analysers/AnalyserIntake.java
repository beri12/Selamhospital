package health.selam.hms.laboratory.analysers;

import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.laboratory.LabRules;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Kind;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Reading;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Specimen;
import health.selam.hms.laboratory.analysers.AnalyserMessage.Unreadable;
import health.selam.hms.laboratory.analysers.AnalyserStore.Equipment;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps what a registered analyser sends. No one is signed in, so nothing here
 * touches an order: a specimen that cannot be found is kept too, for the
 * laboratory to see, and only a sender that is not registered is refused.
 */
@Service
public class AnalyserIntake {

    private static final Logger log = LoggerFactory.getLogger(AnalyserIntake.class);

    private final AnalyserStore store;
    private final FacilityReferences facilities;
    private final Clock clock;

    public AnalyserIntake(AnalyserStore store, FacilityReferences facilities, Clock clock) {
        this.store = store;
        this.facilities = facilities;
        this.clock = clock;
    }

    /** Returns once the whole message is committed; the caller acknowledges only after that. */
    @Transactional
    public void keep(String protocol, String remoteAddress, byte[] raw, AnalyserMessage m) {
        Equipment e = analyser(protocol, m.sender(), remoteAddress).orElseThrow(() -> {
            log.warn("Refused a message from {}: no {} analyser in use is registered as \"{}\" there",
                    remoteAddress, protocol, m.sender());
            return new Unreadable("This sender is not registered with the laboratory");
        });
        Instant at = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        ZoneId zone = facilities.find(e.organizationId(), e.facilityId())
                .map(f -> f.timeZone() == null ? null : ZoneId.of(f.timeZone())).orElse(ZoneOffset.UTC);
        String hash = sha256(raw);
        int position = 0;
        for (Specimen s : m.specimens()) {
            List<String> barcodes = s.ids().stream().map(String::toUpperCase).filter(LabRules::barcodeValid).toList();
            List<UUID> samples = s.kind() == Kind.PATIENT
                    ? store.samples(e.organizationId(), e.facilityId(), barcodes) : List.of();
            UUID run = UUID.randomUUID();
            if (!store.insertRun(run, e, hash, position++, cut(m.controlId(), 200), s.kind().name(),
                    cut(String.join(", ", s.ids()), 500), joined(s.patientIds()),
                    samples.size() == 1 ? samples.get(0) : null, samples.size() > 1, at)) {
                log.info("Analyser {} sent message {} again; the repeat is ignored", e.name(), m.controlId());
                continue;
            }
            int n = 0;
            for (Reading r : s.readings()) {
                // A value too long to keep is kept as no value, never as part of one.
                String value = r.value() == null || r.value().length() > 500 ? null : r.value();
                store.insertReading(run, n++, cut(r.code(), 200), cut(r.name(), 200), value, cut(r.unit(), 80),
                        cut(r.flags(), 80), cut(r.status(), 20), r.isFinal(),
                        AnalyserMessage.instant(r.analysedAt(), zone));
            }
        }
        store.heardFrom(e.id(), at);
    }

    /** One registered for this very address before one registered for any. */
    private Optional<Equipment> analyser(String protocol, String sender, String remoteAddress) {
        if (sender == null) {
            return Optional.empty();
        }
        List<Equipment> found = store.bySender(protocol, sender);
        return found.stream().filter(e -> remoteAddress.equals(e.address())).findFirst()
                .or(() -> found.stream().filter(e -> e.address() == null).findFirst());
    }

    /** Patient identifiers are compared later, so they are kept whole or marked as unusable, never cut. */
    private static String joined(List<String> ids) {
        String all = String.join("\n", ids);
        return all.isEmpty() ? null : all.length() > 500 ? "?" : all;
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static String sha256(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
