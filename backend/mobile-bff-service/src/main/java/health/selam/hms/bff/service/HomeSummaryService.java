package health.selam.hms.bff.service;

import health.selam.hms.bff.dto.MobileDtos;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuple3;

/**
 * The patient home screen in one call.
 *
 * Three services are asked in parallel. If one of them is slow or down, the
 * screen still renders and the response names what is missing, because a
 * patient standing at a counter needs the balance even when the laboratory
 * service is restarting.
 */
@Service
public class HomeSummaryService {

    private static final Logger log = LoggerFactory.getLogger(HomeSummaryService.class);

    private final WebClient appointments;
    private final WebClient laboratory;
    private final WebClient billing;

    public HomeSummaryService(WebClient appointmentClient, WebClient laboratoryClient, WebClient billingClient) {
        this.appointments = appointmentClient;
        this.laboratory = laboratoryClient;
        this.billing = billingClient;
    }

    public Mono<MobileDtos.HomeSummary> forPatient(UUID patientId) {
        List<String> degraded = new ArrayList<>();

        Mono<MobileDtos.NextAppointment> next = appointments.get()
                .uri("/api/v1/appointments/next?patientId={id}", patientId)
                .retrieve()
                .bodyToMono(MobileDtos.NextAppointment.class)
                .onErrorResume(e -> {
                    log.warn("Appointment service unavailable for the home screen", e);
                    degraded.add("appointments");
                    return Mono.empty();
                })
                .defaultIfEmpty(null);

        Mono<List<MobileDtos.ResultCard>> results = laboratory.get()
                .uri("/api/v1/lab/patients/{id}/released?limit=3", patientId)
                .retrieve()
                .bodyToFlux(MobileDtos.ResultCard.class)
                .collectList()
                .onErrorResume(e -> {
                    log.warn("Laboratory service unavailable for the home screen", e);
                    degraded.add("results");
                    return Mono.just(List.of());
                });

        Mono<BigDecimal> balance = billing.get()
                .uri("/api/v1/billing/patients/{id}/outstanding", patientId)
                .retrieve()
                .bodyToMono(BigDecimal.class)
                .onErrorResume(e -> {
                    log.warn("Billing service unavailable for the home screen", e);
                    degraded.add("balance");
                    return Mono.just(BigDecimal.ZERO);
                });

        return Mono.zip(next, results, balance).map((Tuple3<MobileDtos.NextAppointment, List<MobileDtos.ResultCard>, BigDecimal> t) -> {
            List<MobileDtos.ResultCard> cards = t.getT2();
            long needingContact = cards.stream()
                    .filter(c -> "CONTACT_YOUR_DOCTOR".equals(c.state()))
                    .count();
            long ready = cards.stream().filter(c -> "READY".equals(c.state())).count();
            return new MobileDtos.HomeSummary(
                    t.getT1(),
                    (int) ready,
                    (int) needingContact,
                    t.getT3(),
                    "ETB",
                    cards.stream().map(HomeSummaryService::redact).toList(),
                    Instant.now(),
                    List.copyOf(degraded));
        });
    }

    /**
     * The value never leaves this service for a result the patient should not
     * read alone. Removing it here rather than hiding it on the phone means a
     * client bug cannot expose it.
     */
    private static MobileDtos.ResultCard redact(MobileDtos.ResultCard card) {
        if (!"READY".equals(card.state())) {
            return new MobileDtos.ResultCard(card.id(), card.name(), card.reportedAt(), card.state(),
                    null, null, null);
        }
        return card;
    }
}
