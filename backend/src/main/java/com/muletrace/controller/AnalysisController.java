package com.muletrace.controller;

import com.muletrace.dto.AnalysisResponse;
import com.muletrace.dto.AnalyzeRequest;
import com.muletrace.dto.BankReport;
import com.muletrace.service.AnalysisService;
import com.muletrace.service.SpaceService;
import com.muletrace.service.UploadService;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AnalysisController {

    private final AnalysisService analysis;

    private final UploadService uploads;
    private final SpaceService spaces;

    public AnalysisController(AnalysisService analysis, UploadService uploads,
            SpaceService spaces) {
        this.spaces = spaces;
        this.uploads = uploads;
        this.analysis = analysis;
    }

    @GetMapping(value = "/upload", produces = MediaType.TEXT_HTML_VALUE)
    public Resource page() {
        return new ClassPathResource("pages/upload.html");
    }

    @GetMapping(value = "/results", produces = MediaType.TEXT_HTML_VALUE)
    public Resource results() {
        return new ClassPathResource("pages/results.html");
    }

    @PostMapping("/api/analyze")
    public AnalysisResponse analyze(@Valid @RequestBody AnalyzeRequest request) {
        return analysis.analyze(request.csv());
    }

    /** One file with a section for each bank, under a heading such as "for HDFC Bank Pune:". */
    @PostMapping("/api/analyze/banks")
    public BankReport banks(@Valid @RequestBody AnalyzeRequest request) {
        return analysis.acrossBanks(request.csv());
    }

    /** Replaces the data on this user's dashboard with the file. */
    @PostMapping("/api/analyze/load")
    public Map<String, Integer> load(@Valid @RequestBody AnalyzeRequest request, Principal user) {
        return Map.of("payments", uploads.load(request.csv(), spaces.of(user)));
    }
}
