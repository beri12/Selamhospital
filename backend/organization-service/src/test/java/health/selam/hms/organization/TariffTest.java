package health.selam.hms.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import health.selam.hms.organization.domain.PayerCategory;
import health.selam.hms.organization.domain.Tariff;
import health.selam.hms.organization.domain.TariffRuleException;
import health.selam.hms.organization.domain.TariffStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TariffTest {

    static final UUID ORG = UUID.randomUUID();
    static final UUID SERVICE = UUID.randomUUID();
    static final UUID MAKER = UUID.randomUUID();
    static final UUID CHECKER = UUID.randomUUID();
    static final LocalDate TODAY = LocalDate.of(2027, 1, 10);

    static Tariff draft(String amount, LocalDate from, LocalDate to) {
        return Tariff.draft(UUID.randomUUID(), ORG, SERVICE, null, PayerCategory.CASH, new BigDecimal(amount), "ETB",
                from, to, "New price list", MAKER, Instant.now());
    }

    static Tariff approved(String amount, LocalDate from, LocalDate to) {
        Tariff t = draft(amount, from, to);
        t.approve(CHECKER, from, List.of(), Instant.now());
        return t;
    }

    @Test
    void theDrafterCannotApproveOrRejectTheirOwnTariff() {
        Tariff t = draft("150.00", TODAY, null);
        assertThatThrownBy(() -> t.approve(MAKER, TODAY, List.of(), Instant.now()))
                .isInstanceOf(TariffRuleException.class).hasFieldOrPropertyWithValue("code", "SAME_PERSON");
        assertThatThrownBy(() -> t.reject(MAKER, "no", Instant.now()))
                .hasFieldOrPropertyWithValue("code", "SAME_PERSON");
        assertThat(t.getStatus()).isEqualTo(TariffStatus.DRAFT);
    }

    @Test
    void aNewPriceClosesTheOpenOneTheDayBefore() {
        Tariff old = approved("150.00", LocalDate.of(2026, 6, 1), null);
        Tariff next = draft("180.00", LocalDate.of(2027, 2, 1), null);

        List<Tariff> closed = next.approve(CHECKER, TODAY, List.of(old), Instant.now());

        assertThat(closed).containsExactly(old);
        assertThat(old.getEffectiveTo()).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(next.getStatus()).isEqualTo(TariffStatus.APPROVED);
        assertThat(old.appliesOn(LocalDate.of(2027, 1, 31))).isTrue();
        assertThat(old.appliesOn(LocalDate.of(2027, 2, 1))).isFalse();
        assertThat(next.appliesOn(LocalDate.of(2027, 2, 1))).isTrue();
    }

    @Test
    void aPriceThatEndsBeforeTheNewOneStartsIsLeftAlone() {
        Tariff old = approved("150.00", LocalDate.of(2026, 6, 1), LocalDate.of(2026, 12, 31));
        Tariff next = draft("180.00", TODAY, null);
        assertThat(next.approve(CHECKER, TODAY, List.of(old), Instant.now())).isEmpty();
        assertThat(old.getEffectiveTo()).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    void anApprovedPriceStartingOnOrAfterTheNewOneIsAConflict() {
        Tariff later = approved("200.00", LocalDate.of(2027, 3, 1), null);
        Tariff earlier = draft("180.00", LocalDate.of(2027, 2, 1), null);
        assertThatThrownBy(() -> earlier.approve(CHECKER, TODAY, List.of(later), Instant.now()))
                .hasFieldOrPropertyWithValue("code", "TARIFF_OVERLAP");
        assertThat(later.getEffectiveTo()).isNull();
        assertThat(earlier.getStatus()).isEqualTo(TariffStatus.DRAFT);
    }

    @Test
    void aTariffCannotBeApprovedToStartInThePast() {
        Tariff t = draft("150.00", TODAY.minusDays(1), null);
        assertThatThrownBy(() -> t.approve(CHECKER, TODAY, List.of(), Instant.now()))
                .hasFieldOrPropertyWithValue("code", "BACKDATED_TARIFF");
    }

    @Test
    void aDecisionIsMadeOnce() {
        Tariff t = draft("150.00", TODAY, null);
        t.reject(CHECKER, "Wrong amount", Instant.now());
        assertThatThrownBy(() -> t.approve(UUID.randomUUID(), TODAY, List.of(), Instant.now()))
                .hasFieldOrPropertyWithValue("code", "TARIFF_ALREADY_DECIDED");
    }

    @Test
    void amountsAreCheckedWhenDrafted() {
        assertThatThrownBy(() -> draft("-1", TODAY, null)).hasFieldOrPropertyWithValue("code", "NEGATIVE_AMOUNT");
        assertThatThrownBy(() -> draft("10.005", TODAY, null)).hasFieldOrPropertyWithValue("code", "AMOUNT_PRECISION");
        assertThat(draft("10.500", TODAY, null).getAmount()).isEqualByComparingTo("10.50");
        assertThatThrownBy(() -> draft("10", TODAY, TODAY.minusDays(1)))
                .hasFieldOrPropertyWithValue("code", "INVALID_DATES");
    }

    @Test
    void aRejectionNeedsAReason() {
        Tariff t = draft("150.00", TODAY, null);
        assertThatThrownBy(() -> t.reject(CHECKER, " ", Instant.now()))
                .hasFieldOrPropertyWithValue("code", "REASON_REQUIRED");
    }
}
