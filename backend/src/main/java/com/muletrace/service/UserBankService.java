package com.muletrace.service;

import com.muletrace.dto.UserBanks;
import com.muletrace.repository.UserBankRepository;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Bank names are real; every account and payment shown under them is made up. */
@Service
public class UserBankService {

    private static final List<String> BANKS = List.of("State Bank of India", "HDFC Bank", "ICICI Bank",
            "Axis Bank", "Punjab National Bank");

    private static final List<String> CITIES = List.of("Mumbai", "Delhi", "Bengaluru", "Pune", "Kolkata",
            "Chennai", "Hyderabad", "Lucknow");

    private final UserBankRepository banks;

    public UserBankService(UserBankRepository banks) {
        this.banks = banks;
    }

    public UserBanks list(String username) {
        return new UserBanks(BANKS, CITIES, banks.of(username));
    }

    /** Replaces the user's banks with 2 to 4 different ones, each in a different city. */
    @Transactional
    public UserBanks shuffle(String username) {
        List<String> names = new ArrayList<>(BANKS);
        List<String> cities = new ArrayList<>(CITIES);
        Collections.shuffle(names);
        Collections.shuffle(cities);
        banks.clear(username);
        int count = ThreadLocalRandom.current().nextInt(2, 5);
        for (int i = 0; i < count; i++) {
            banks.add(username, names.get(i), cities.get(i));
        }
        return list(username);
    }
}
