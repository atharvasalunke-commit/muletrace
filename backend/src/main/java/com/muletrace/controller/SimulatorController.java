package com.muletrace.controller;

import com.muletrace.service.SimulatorService;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/simulator")
public class SimulatorController {

    private final SimulatorService simulator;

    public SimulatorController(SimulatorService simulator) {
        this.simulator = simulator;
    }

    @PostMapping("/start")
    public Map<String, String> start() {
        simulator.start();
        return Map.of("status", "STARTED");
    }

    @PostMapping("/scam")
    public Map<String, String> scam() {
        simulator.scam();
        return Map.of("status", "SCAM_STARTED");
    }

    @PostMapping("/reset")
    public Map<String, String> reset() {
        simulator.reset();
        return Map.of("status", "RESET");
    }
}
