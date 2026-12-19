package health.selam.hms.patient.service;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * A facility scoped medical record number, written {@code <facility code>-<number>},
 * for example BOLE-000123. The code makes the number readable anywhere in the
 * organisation: BOLE-000123 and PIASSA-000123 are different people, and say
 * so. Records registered before the prefix carry MRN-000123, which only means
 * something at the facility that issued it.
 *
 * A facility scoped medical record number. The sequence lives in the database
 * so that two workstations registering at the same moment cannot collide, and
 * so that an offline node can be given its own reserved block.
 */
@Component
public class MedicalRecordNumberGenerator {

    private final JdbcTemplate jdbc;

    public MedicalRecordNumberGenerator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String next(UUID facilityId, String facilityPrefix) {
        Long value = jdbc.queryForObject("""
                INSERT INTO mrn_sequence (facility_id, last_value)
                VALUES (?, 1)
                ON CONFLICT (facility_id)
                DO UPDATE SET last_value = mrn_sequence.last_value + 1
                RETURNING last_value
                """, Long.class, facilityId);
        return "%s-%06d".formatted(facilityPrefix, value == null ? 1L : value);
    }
}
