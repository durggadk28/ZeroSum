package com.zerosum.controller;

import com.zerosum.model.DashboardResponse;
import com.zerosum.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/groups")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/{id}/dashboard")
    public DashboardResponse getGroupDashboard(@PathVariable("id") long groupId) {
        return dashboardService.getDashboard(groupId);
    }
}
