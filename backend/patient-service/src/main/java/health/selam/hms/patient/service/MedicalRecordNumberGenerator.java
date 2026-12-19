package health.selam.hms.patient.service;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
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
