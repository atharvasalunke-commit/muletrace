package com.muletrace.controller;

import com.muletrace.dto.BankStory;
import com.muletrace.dto.UserBanks;
import com.muletrace.service.BankStoryService;
import com.muletrace.service.UserBankService;
import java.security.Principal;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The user is always the one logged in, never a request field. */
@RestController
public class UserBankController {

    private final UserBankService banks;

    private final BankStoryService stories;

    public UserBankController(UserBankService banks, BankStoryService stories) {
        this.stories = stories;
        this.banks = banks;
    }

    @GetMapping("/api/me/banks")
    public UserBanks mine(Principal user) {
        return banks.list(user.getName());
    }

    /** Picks new banks at random; the user cannot choose them. */
    @PostMapping("/api/me/banks/random")
    public UserBanks random(Principal user) {
        return banks.shuffle(user.getName());
    }

    /** New made-up cases over this user's banks: repeat "type" to get several at once. */
    @GetMapping("/api/me/banks/story")
    public BankStory story(@RequestParam(defaultValue = "HOP") Set<BankStoryService.Type> type,
            Principal user) {
        return stories.write(banks.list(user.getName()).chosen(), type);
    }
}
