package com.muletrace.dto;

import com.muletrace.entity.UserRole;
import com.muletrace.entity.Widget;
import java.util.List;

public record DashboardResponse(String username, UserRole role, String title, List<Widget> widgets,
        List<Widget> available) {
}
