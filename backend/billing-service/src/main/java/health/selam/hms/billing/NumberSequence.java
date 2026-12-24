package health.selam.hms.billing;

import health.selam.hms.common.facility.FacilityReference;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Invoice and receipt numbers, one series per facility, kind and year. A
 * number is drawn in the transaction that uses it, so a rolled-back issue or
 * payment gives its number back and issued numbers run without gaps.
 */
@Component
public class NumberSequence {

    public static final String INVOICE = "INV";
    public static final String RECEIPT = "RCT";

    private final NamedParameterJdbcTemplate jdbc;

    public NumberSequence(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String next(FacilityReference facility, String kind, int year) {
        Long value = jdbc.queryForObject("""
                INSERT INTO number_sequences (facility_id, kind, year, last_value) VALUES (:f, :kind, :year, 1)
                ON CONFLICT (facility_id, kind, year) DO UPDATE SET last_value = number_sequences.last_value + 1
                RETURNING last_value""",
                new MapSqlParameterSource("f", facility.facilityId()).addValue("kind", kind).addValue("year", year),
                Long.class);
        return BillingRules.number(facility.code(), kind, year, value);
    }
}
