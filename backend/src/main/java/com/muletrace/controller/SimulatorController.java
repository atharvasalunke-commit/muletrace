package com.muletrace.controller;

import com.muletrace.service.SimulatorService;
import com.muletrace.service.SpaceService;
import java.security.Principal;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/simulator")
public class SimulatorController {

    private final SimulatorService simulator;
    private final SpaceService spaces;

    public SimulatorController(SimulatorService simulator,
            SpaceService spaces) {
        this.spaces = spaces;
        this.simulator = simulator;
    }

    @PostMapping("/start")
    public Map<String, String> start(Principal user) {
        simulator.start(spaces.of(user));
        return Map.of("status", "STARTED");
    }

    @PostMapping("/scam")
    public Map<String, String> scam(Principal user) {
        simulator.scam(spaces.of(user));
        return Map.of("status", "SCAM_STARTED");
    }

    @PostMapping("/reset")
    public Map<String, String> reset(Principal user) {
        simulator.reset(spaces.of(user));
        return Map.of("status", "RESET");
    }
}
