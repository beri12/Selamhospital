package health.selam.hms.patient.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The patient aggregate. A patient belongs to an organisation and is registered
 * at a primary facility, but may be seen at any facility in the group.
 */
@Entity
@Table(name = "patients")
public class Patient {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "primary_facility_id")
    private UUID primaryFacilityId;

    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "middle_name", length = 100)
    private String middleName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "date_of_birth_estimated", nullable = false)
    private boolean dateOfBirthEstimated;

    @Enumerated(EnumType.STRING)
    @Column(name = "sex", length = 30)
    private Sex sex;

    @Column(name = "phone", length = 30)
    private String phone;

    /** Last nine digits of the phone, kept for duplicate matching. */
    @Column(name = "phone_normalized", length = 30)
    private String phoneNormalized;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "national_identifier", length = 100)
    private String nationalIdentifier;

    @Column(name = "preferred_language", length = 30)
    private String preferredLanguage;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private PatientStatus status;

    @Column(name = "merged_into_id")
    private UUID mergedIntoId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @OneToMany(mappedBy = "patient", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PatientIdentifier> identifiers = new ArrayList<>();

    protected Patient() {}

    public static Patient register(UUID id, UUID organizationId, UUID facilityId, UUID actor,
                                   String firstName, String middleName, String lastName,
                                   LocalDate dateOfBirth, boolean estimated, Sex sex,
                                   String phone, String email, String nationalIdentifier, String language) {
        Patient p = new Patient();
        p.id = id;
        p.organizationId = organizationId;
        p.primaryFacilityId = facilityId;
        p.firstName = firstName;
        p.middleName = middleName;
        p.lastName = lastName;
        p.dateOfBirth = dateOfBirth;
        p.dateOfBirthEstimated = estimated;
        p.sex = sex;
        p.setPhone(phone);
        p.email = email;
        p.nationalIdentifier = nationalIdentifier;
        p.preferredLanguage = language;
        p.status = PatientStatus.ACTIVE;
        p.createdAt = Instant.now();
        p.updatedAt = p.createdAt;
        p.createdBy = actor;
        p.updatedBy = actor;
        return p;
    }

    public void addIdentifier(PatientIdentifier identifier) {
        identifier.attachTo(this);
        identifiers.add(identifier);
    }

    public void updateDemographics(String firstName, String middleName, String lastName, String phone,
                                   String email, String language, UUID actor) {
        if (status == PatientStatus.MERGED) {
            throw new IllegalStateException("A merged patient record cannot be edited.");
        }
        this.firstName = firstName;
        this.middleName = middleName;
        this.lastName = lastName;
        setPhone(phone);
        this.email = email;
        this.preferredLanguage = language;
        this.updatedAt = Instant.now();
        this.updatedBy = actor;
    }

    /** A merge never deletes. The losing record stays and points at the surviving one. */
    public void mergeInto(UUID survivingPatientId, UUID actor) {
        this.status = PatientStatus.MERGED;
        this.mergedIntoId = survivingPatientId;
        this.updatedAt = Instant.now();
        this.updatedBy = actor;
    }

    private void setPhone(String phone) {
        this.phone = phone;
        this.phoneNormalized = normalisePhone(phone);
    }

    /** Ethiopian numbers are written with and without the country code, so compare the last nine digits. */
    public static String normalisePhone(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return null;
        }
        return digits.length() <= 9 ? digits : digits.substring(digits.length() - 9);
    }

    public String fullName() {
        return middleName == null || middleName.isBlank()
                ? firstName + " " + lastName
                : firstName + " " + middleName + " " + lastName;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getPrimaryFacilityId() { return primaryFacilityId; }
    public String getFirstName() { return firstName; }
    public String getMiddleName() { return middleName; }
    public String getLastName() { return lastName; }
    public LocalDate getDateOfBirth() { return dateOfBirth; }
    public boolean isDateOfBirthEstimated() { return dateOfBirthEstimated; }
    public Sex getSex() { return sex; }
    public String getPhone() { return phone; }
    public String getPhoneNormalized() { return phoneNormalized; }
    public String getEmail() { return email; }
    public String getNationalIdentifier() { return nationalIdentifier; }
    public String getPreferredLanguage() { return preferredLanguage; }
    public PatientStatus getStatus() { return status; }
    public UUID getMergedIntoId() { return mergedIntoId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public List<PatientIdentifier> getIdentifiers() { return identifiers; }
}
