package health.selam.hms.billing.tariffs;

import health.selam.hms.billing.BillingRules;
import health.selam.hms.billing.BillingRules.Tariff;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The approved tariffs this service has been told of, from selam.tariff. */
@Repository
public class TariffStore {

    public static final String CASH = "CASH";

    private final NamedParameterJdbcTemplate jdbc;

    public TariffStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void approved(UUID organizationId, UUID serviceId, Tariff t) {
        jdbc.update("""
                INSERT INTO tariff_reference (tariff_id, organization_id, service_id, service_code, service_name,
                    facility_id, payer_category, amount, currency, effective_from, effective_to)
                VALUES (:id, :org, :service, :code, :name, :f, :payer, :amount, :currency, :from, :to)
                ON CONFLICT (tariff_id) DO UPDATE SET service_code = EXCLUDED.service_code,
                    service_name = COALESCE(EXCLUDED.service_name, tariff_reference.service_name),
                    amount = EXCLUDED.amount, currency = EXCLUDED.currency,
                    effective_from = EXCLUDED.effective_from,
                    effective_to = CASE WHEN tariff_reference.effective_to IS NULL THEN EXCLUDED.effective_to
                                        WHEN EXCLUDED.effective_to IS NULL THEN tariff_reference.effective_to
                                        ELSE LEAST(tariff_reference.effective_to, EXCLUDED.effective_to) END,
                    received_at = NOW()""",
                new MapSqlParameterSource("id", t.id()).addValue("org", organizationId).addValue("service", serviceId)
                        .addValue("code", t.serviceCode()).addValue("name", t.serviceName())
                        .addValue("f", t.facilityId()).addValue("payer", t.payerCategory())
                        .addValue("amount", t.amount()).addValue("currency", t.currency())
                        .addValue("from", Date.valueOf(t.effectiveFrom()))
                        .addValue("to", t.effectiveTo() == null ? null : Date.valueOf(t.effectiveTo())));
    }

    /** Gives a known tariff its end date. False when this service has not heard of the tariff. */
    public boolean closed(UUID organizationId, UUID tariffId, LocalDate effectiveTo) {
        return jdbc.update("""
                UPDATE tariff_reference SET effective_to = :to, received_at = NOW()
                WHERE tariff_id = :id AND organization_id = :org""",
                new MapSqlParameterSource("id", tariffId).addValue("org", organizationId)
                        .addValue("to", Date.valueOf(effectiveTo))) > 0;
    }

    /** The cash price for a service at a facility on a day. */
    public Optional<Tariff> price(UUID organizationId, UUID facilityId, String serviceCode, LocalDate day) {
        List<Tariff> rows = jdbc.query("""
                SELECT * FROM tariff_reference
                WHERE organization_id = :org AND service_code = :code AND payer_category = :payer
                  AND (facility_id IS NULL OR facility_id = :f)""",
                new MapSqlParameterSource("org", organizationId).addValue("code", serviceCode)
                        .addValue("payer", CASH).addValue("f", facilityId), TariffStore::tariff);
        return BillingRules.choose(rows, facilityId, CASH, day);
    }

    /** Every service with a cash price in force at a facility on a day, by name. */
    public List<Tariff> priced(UUID organizationId, UUID facilityId, LocalDate day) {
        List<Tariff> rows = jdbc.query("""
                SELECT * FROM tariff_reference
                WHERE organization_id = :org AND payer_category = :payer
                  AND (facility_id IS NULL OR facility_id = :f)
                  AND effective_from <= :day AND (effective_to IS NULL OR effective_to >= :day)""",
                new MapSqlParameterSource("org", organizationId).addValue("payer", CASH).addValue("f", facilityId)
                        .addValue("day", Date.valueOf(day)), TariffStore::tariff);
        return rows.stream().map(Tariff::serviceCode).distinct()
                .map(code -> BillingRules.choose(rows.stream().filter(t -> t.serviceCode().equals(code)).toList(),
                        facilityId, CASH, day).orElseThrow())
                .sorted(java.util.Comparator.comparing((Tariff t) -> t.serviceName() == null ? t.serviceCode()
                        : t.serviceName(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static Tariff tariff(ResultSet rs, int row) throws SQLException {
        Date to = rs.getDate("effective_to");
        return new Tariff(rs.getObject("tariff_id", UUID.class), rs.getString("service_code"),
                rs.getString("service_name"), rs.getObject("facility_id", UUID.class), rs.getString("payer_category"),
                rs.getBigDecimal("amount"), rs.getString("currency"), rs.getDate("effective_from").toLocalDate(),
                to == null ? null : to.toLocalDate());
    }
}
