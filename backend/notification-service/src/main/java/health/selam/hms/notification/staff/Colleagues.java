package health.selam.hms.notification.staff;

import health.selam.hms.common.error.AccessDeniedDomainException;
import health.selam.hms.common.error.ConflictException;
import health.selam.hms.common.facility.FacilityReferences;
import health.selam.hms.common.tenant.TenantContext;
import health.selam.hms.common.tenant.Workplace;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Who may use messages and tasks, and whom they can reach: the staff of the branch they are working at. */
@Service
public class Colleagues {

    private final StaffStore store;
    private final FacilityReferences facilities;

    public Colleagues(StaffStore store, FacilityReferences facilities) {
        this.store = store;
        this.facilities = facilities;
    }

    /**
     * The signed-in member of staff. Someone whose event has not reached this
     * service is added from their own verified token, dated before any event,
     * so the event replaces it when it comes.
     */
    public TenantContext.Principal me() {
        TenantContext.Principal p = Workplace.require();
        if (p.roles().stream().allMatch(r -> r.equals("PATIENT") || r.equals("GUARDIAN"))) {
            throw new AccessDeniedDomainException("Messages and tasks are for staff.");
        }
        if (!store.known(p.userId())) {
            store.apply(p.organizationId(), new Colleague(p.userId(), name(), List.copyOf(p.roles()),
                    List.copyOf(p.allowedFacilities()), "ACTIVE"), Instant.EPOCH);
        }
        return p;
    }

    /** As me(), for starting something: the branch must also be open. */
    public TenantContext.Principal meAtOpenBranch(String refused) {
        TenantContext.Principal p = me();
        facilities.requireOpen(p.organizationId(), p.facilityId(), refused);
        return p;
    }

    public static String name() {
        String name = Workplace.signedInName();
        return name == null || name.isBlank() ? "Unnamed" : name;
    }

    public List<Colleague> here(TenantContext.Principal p) {
        return store.at(p.organizationId(), p.facilityId());
    }

    /** These people, each of whom must work at this branch now. */
    public List<Colleague> requireHere(TenantContext.Principal p, Collection<UUID> ids) {
        List<Colleague> found = here(p).stream().filter(c -> ids.contains(c.userId())).toList();
        if (found.size() != ids.size()) {
            throw new ConflictException("NOT_A_COLLEAGUE", ids.size() == 1 ? "That person does not work at this branch now."
                    : "Someone you chose does not work at this branch now.");
        }
        return found;
    }

    public Map<UUID, Colleague> named(UUID organizationId, Collection<UUID> ids) {
        return store.named(organizationId, ids).stream().collect(Collectors.toMap(Colleague::userId, Function.identity()));
    }
}
