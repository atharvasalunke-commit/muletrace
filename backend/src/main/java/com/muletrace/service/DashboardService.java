package com.muletrace.service;

import com.muletrace.dto.DashboardRequest;
import com.muletrace.dto.DashboardResponse;
import com.muletrace.entity.UserRole;
import com.muletrace.entity.Widget;
import com.muletrace.repository.DashboardRepository;
import com.muletrace.repository.UserRepository;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DashboardService {

    private final DashboardRepository dashboards;
    private final UserRepository users;

    public DashboardService(DashboardRepository dashboards, UserRepository users) {
        this.dashboards = dashboards;
        this.users = users;
    }

    public void createFor(String username, UserRole role) {
        dashboards.createFor(username, username + "'s dashboard", available(role));
    }

    public DashboardResponse get(String username) {
        UserRole role = role(username);
        return new DashboardResponse(username, role, dashboards.title(username), dashboards.widgets(username),
                available(role));
    }

    @Transactional
    public DashboardResponse update(String username, DashboardRequest request) {
        UserRole role = role(username);
        List<Widget> widgets = request.widgets().stream().distinct().toList();
        if (!widgets.stream().allMatch(w -> w.allowedFor(role))) {
            throw new BadRequestException("This panel is not available to your role");
        }
        dashboards.rename(username, request.title().strip());
        dashboards.setWidgets(username, widgets);
        return get(username);
    }

    private UserRole role(String username) {
        return users.findById(username).orElseThrow(() -> new NotFoundException("Unknown user")).getRole();
    }

    private static List<Widget> available(UserRole role) {
        return Arrays.stream(Widget.values()).filter(w -> w.allowedFor(role)).toList();
    }
}
