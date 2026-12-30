package com.muletrace.controller;

import com.muletrace.dto.BankChoices;
import com.muletrace.dto.BankStory;
import com.muletrace.service.BankService;
import com.muletrace.service.BankStoryService;
import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BankController {

    private final BankService banks;

    private final BankStoryService stories;

    public BankController(BankService banks, BankStoryService stories) {
        this.banks = banks;
        this.stories = stories;
    }

    @GetMapping("/api/banks")
    public BankChoices choices() {
        return banks.choices();
    }

    @GetMapping("/api/banks/random")
    public List<String> random() {
        return banks.random();
    }

    /** New made-up cases over these banks: repeat "bank" and "type" for several. */
    @GetMapping("/api/banks/story")
    public BankStory story(@RequestParam List<String> bank,
            @RequestParam(defaultValue = "HOP") Set<BankStoryService.Type> type) {
        banks.check(bank);
        return stories.write(bank, type);
    }
}
