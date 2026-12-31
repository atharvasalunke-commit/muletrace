package com.muletrace.service;

import com.muletrace.repository.DashboardRepository;
import java.security.Principal;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Finds a user's own data. The user is always the one logged in, never a request field. */
@Service
public class SpaceService {

    static final Set<String> SHARED_USERS = Set.of("staff", "security");

    private final DashboardRepository dashboards;

    public SpaceService(DashboardRepository dashboards) {
        this.dashboards = dashboards;
    }

    public Space of(Principal user) {
        return of(user.getName());
    }

    public Space of(String username) {
        return SHARED_USERS.contains(username) ? Space.SHARED
                : new Space(dashboards.id(username) * Space.SIZE);
    }

    /** Another user's case looks exactly like one that does not exist. */
    public void checkCase(Principal user, long caseId) {
        if (!of(user).contains(caseId)) {
            throw new NotFoundException("Unknown case: " + caseId);
        }
    }

    public List<Space> all() {
        return dashboards.usernames().stream().map(this::of).distinct().toList();
    }
}
