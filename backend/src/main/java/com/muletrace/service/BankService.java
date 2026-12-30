package com.muletrace.service;

import com.muletrace.dto.BankChoices;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;

/** Bank names are real; every account and payment shown under them is made up. Nothing is saved. */
@Service
public class BankService {

    private static final List<String> BANKS = List.of("State Bank of India", "HDFC Bank", "ICICI Bank",
            "Axis Bank", "Punjab National Bank");

    private static final List<String> CITIES = List.of("Mumbai", "Delhi", "Bengaluru", "Pune", "Kolkata",
            "Chennai", "Hyderabad", "Lucknow");

    public BankChoices choices() {
        return new BankChoices(BANKS, CITIES);
    }

    /** 2 to 4 different banks, each in a different city, such as "HDFC Bank Pune". */
    public List<String> random() {
        List<String> names = new ArrayList<>(BANKS);
        List<String> cities = new ArrayList<>(CITIES);
        Collections.shuffle(names);
        Collections.shuffle(cities);
        return IntStream.range(0, ThreadLocalRandom.current().nextInt(2, 5))
                .mapToObj(i -> names.get(i) + " " + cities.get(i))
                .toList();
    }

    /** The browser sends the picked banks back, so only names from the lists above are accepted. */
    public void check(List<String> banks) {
        boolean known = banks.stream().allMatch(b -> BANKS.stream()
                .anyMatch(name -> CITIES.stream().anyMatch(city -> b.equals(name + " " + city))));
        if (!known || banks.size() < 2 || banks.size() > 4 || banks.stream().distinct().count() != banks.size()) {
            throw new BadRequestException("Needs 2 to 4 different banks from the list");
        }
    }
}
