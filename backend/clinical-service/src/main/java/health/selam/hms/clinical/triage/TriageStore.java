package health.selam.hms.clinical.triage;

import health.selam.hms.clinical.triage.TriageDtos.TriageView;
import health.selam.hms.clinical.triage.TriageDtos.VitalView;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Triage assessments and their vital signs. Rows are only ever inserted. */
@Repository
public class TriageStore {

    private final NamedParameterJdbcTemplate jdbc;

    public TriageStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record NewAssessment(UUID id, UUID organizationId, UUID facilityId, UUID patientId, UUID ticketId,
                                UUID appointmentId, String chiefComplaint, String level, Integer painScore,
                                String notes, boolean adultBands, UUID assessedBy, String assessedByName,
                                Instant assessedAt) {}

    public void insert(NewAssessment a, List<VitalView> vitals) {
        jdbc.update("""
                INSERT INTO triage_assessments (id, organization_id, facility_id, patient_id, queue_ticket_id,
                    appointment_id, chief_complaint, triage_level, pain_score, notes, adult_bands, assessed_by,
                    assessed_by_name, assessed_at)
                VALUES (:id, :org, :facility, :patient, :ticket, :appointment, :complaint, :level, :pain, :notes,
                    :adult, :by, :byName, :at)""",
                new MapSqlParameterSource("id", a.id()).addValue("org", a.organizationId())
                        .addValue("facility", a.facilityId()).addValue("patient", a.patientId())
                        .addValue("ticket", a.ticketId()).addValue("appointment", a.appointmentId())
                        .addValue("complaint", a.chiefComplaint()).addValue("level", a.level())
                        .addValue("pain", a.painScore()).addValue("notes", a.notes())
                        .addValue("adult", a.adultBands()).addValue("by", a.assessedBy())
                        .addValue("byName", a.assessedByName()).addValue("at", Timestamp.from(a.assessedAt())));
        for (VitalView v : vitals) {
            jdbc.update("""
                    INSERT INTO vital_signs (id, triage_id, patient_id, organization_id, measurement_type,
                        measurement_value, unit, abnormal_flag, measured_at, recorded_by)
                    VALUES (:id, :triage, :patient, :org, :type, :value, :unit, :flag, :at, :by)""",
                    new MapSqlParameterSource("id", UUID.randomUUID()).addValue("triage", a.id())
                            .addValue("patient", a.patientId()).addValue("org", a.organizationId())
                            .addValue("type", v.kind().name()).addValue("value", v.value())
                            .addValue("unit", v.unit()).addValue("flag", v.flag())
                            .addValue("at", Timestamp.from(a.assessedAt())).addValue("by", a.assessedBy()));
        }
    }

    public Optional<TriageView> find(UUID organizationId, UUID facilityId, UUID id) {
        return load("t.organization_id = :org AND t.facility_id = :facility AND t.id = :id",
                new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId).addValue("id", id),
                1).stream().findFirst();
    }

    /** Newest first. */
    public List<TriageView> ofPatient(UUID organizationId, UUID facilityId, UUID patientId, int limit) {
        return load("t.organization_id = :org AND t.facility_id = :facility AND t.patient_id = :patient",
                new MapSqlParameterSource("org", organizationId).addValue("facility", facilityId)
                        .addValue("patient", patientId), limit);
    }

    private List<TriageView> load(String where, MapSqlParameterSource params, int limit) {
        Map<UUID, TriageView> found = new LinkedHashMap<>();
        jdbc.query("SELECT t.* FROM triage_assessments t WHERE " + where
                + " ORDER BY t.assessed_at DESC, t.id LIMIT " + limit, params, rs -> {
            UUID id = rs.getObject("id", UUID.class);
            Object pain = rs.getObject("pain_score");
            found.put(id, new TriageView(id, rs.getObject("patient_id", UUID.class),
                    rs.getObject("queue_ticket_id", UUID.class), rs.getObject("appointment_id", UUID.class),
                    rs.getString("chief_complaint"), rs.getString("triage_level"),
                    pain == null ? null : ((Number) pain).intValue(), rs.getString("notes"),
                    rs.getBoolean("adult_bands"), rs.getObject("assessed_by", UUID.class),
                    rs.getString("assessed_by_name"), rs.getTimestamp("assessed_at").toInstant(), new ArrayList<>()));
        });
        if (!found.isEmpty()) {
            Collection<UUID> ids = found.keySet();
            jdbc.query("""
                    SELECT triage_id, measurement_type, measurement_value, unit, abnormal_flag FROM vital_signs
                    WHERE triage_id IN (:ids)""", new MapSqlParameterSource("ids", ids), rs -> {
                VitalKind kind = VitalKind.valueOf(rs.getString("measurement_type"));
                BigDecimal value = rs.getBigDecimal("measurement_value").stripTrailingZeros();
                found.get(rs.getObject("triage_id", UUID.class)).vitals()
                        .add(new VitalView(kind, value.scale() < 0 ? value.setScale(0) : value, rs.getString("unit"),
                                rs.getString("abnormal_flag")));
            });
            found.values().forEach(t -> t.vitals().sort((a, b) -> a.kind().compareTo(b.kind())));
        }
        return List.copyOf(found.values());
    }
}
