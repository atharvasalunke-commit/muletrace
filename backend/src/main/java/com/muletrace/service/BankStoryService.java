package com.muletrace.service;

import com.muletrace.dto.BankStory;
import com.muletrace.dto.UserBank;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Service;

/**
 * Writes made-up cases over the chosen banks, any mix of them at once. HOP: a mule moves the money
 * between their own accounts and then takes it out. SPLIT: a mule pays four others from accounts in
 * different banks. SPREAD and CHAIN happen inside one of the banks. SALARY: an ordinary salary day that should raise nothing.
 */
@Service
public class BankStoryService {

    public enum Type { SPREAD, CHAIN, HOP, SPLIT, SALARY }

    private record Line(int bank, String time, String text) {
    }

    private static final List<String> PEOPLE = List.of("Aarav", "Diya", "Kabir", "Isha", "Rohan", "Meera",
            "Vivaan", "Anaya", "Arjun", "Sara", "Dev", "Tara", "Nikhil", "Zoya", "Om", "Riya", "Farhan", "Neha",
            "Aditi", "Varun", "Kavya", "Pranav", "Ira", "Nakul", "Mihir", "Tanvi", "Karan", "Simran", "Yash",
            "Avni");

    private final RandomGenerator random = RandomGenerator.getDefault();

    public BankStory write(List<UserBank> chosen, Set<Type> types) {
        if (chosen.size() < 2) {
            throw new BadRequestException("Add at least two banks first");
        }
        // a comma would break the CSV, so the name has none
        List<String> banks = chosen.stream().map(b -> b.bank() + " " + b.city()).toList();
        List<String> people = new ArrayList<>(PEOPLE);
        Collections.shuffle(people);
        Iterator<String> next = people.iterator();

        List<Line> lines = new ArrayList<>();
        List<String> cast = new ArrayList<>();
        List<String> stories = new ArrayList<>();
        // each story has its own people, so that one cannot change the result of another
        for (Type type : EnumSet.copyOf(types)) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < size(type); i++) {
                names.add(next.next() + " " + "BCDGHJKLMNPRSTV".charAt(random.nextInt(15)));
            }
            cast.addAll(names);
            switch (type) {
                case SPREAD -> {
                    lines.addAll(spread(names));
                    stories.add("Mule case inside " + banks.get(0) + ": " + names.get(1)
                            + " receives one victim's money and quickly splits it across mules.");
                }
                case CHAIN -> {
                    lines.addAll(chain(names));
                    stories.add("Mule case inside " + banks.get(1) + ": " + names.get(1)
                            + " splits one victim's money, and one mule passes it on through a chain.");
                }
                case HOP -> {
                    lines.addAll(hop(banks, names));
                    stories.add("Rare mule case: " + names.get(1) + " has accounts at " + String.join(" and at ", banks)
                            + ", and moves one victim's money between them before taking it out as cash.");
                }
                case SPLIT -> {
                    lines.addAll(split(banks.size(), names));
                    stories.add("Rare mule case: " + names.get(1) + " has accounts at " + String.join(" and at ", banks)
                            + ", and splits one victim's money across mules from those accounts.");
                }
                case SALARY -> {
                    lines.addAll(salary(banks, names));
                    stories.add("No scam: " + names.get(0) + " is an employer paying salaries to people at "
                            + "different banks.");
                }
            }
        }

        StringBuilder needed = new StringBuilder();
        StringBuilder sample = new StringBuilder();
        for (int i = 0; i < banks.size(); i++) {
            int bank = i;
            List<Line> mine = lines.stream().filter(l -> l.bank() == bank).toList();
            needed.append(section(banks.get(i), mine)).append('\n');
            List<Line> more = new ArrayList<>(mine);
            more.add(new Line(i, "09:30", "Lata " + i + ",Sunil " + i + ",1200,09:30"));
            more.add(new Line(i, "14:30", "Pooja " + i + ",Imran " + i + ",800,14:30"));
            sample.append(section(banks.get(i), more)).append('\n');
        }
        return new BankStory(banks, prompt(banks, needed.toString().strip(), cast, stories), sample.toString().strip());
    }

    private static int size(Type type) {
        return switch (type) {
            case SPREAD -> 6;
            case CHAIN -> 8;
            case HOP -> 2;
            case SPLIT -> 6;
            case SALARY -> 5;
        };
    }

    private List<Line> salary(List<String> banks, List<String> names) {
        List<Line> lines = new ArrayList<>();
        for (int i = 1; i < names.size(); i++) {
            int bank = i % banks.size();
            String to = bank == 0 ? names.get(i) : names.get(i) + "@" + banks.get(bank);
            lines.add(line(0, "16:0" + i, names.get(0), to, (20 + random.nextInt(30)) * 1000));
        }
        return lines;
    }

    private List<Line> hop(List<String> banks, List<String> names) {
        String victim = names.get(0);
        String mule = names.get(1);
        int stolen = (30 + random.nextInt(60)) * 1000;
        int cash = stolen * (5 + random.nextInt(6)) / 10000 * 100;
        int moved = stolen - cash;

        List<Line> lines = new ArrayList<>();
        lines.add(line(0, "09:00", victim, mule, stolen));
        lines.add(line(0, "09:10", mule, "CASH", cash));
        // on to their own account in each next bank, then out as cash at the last one
        for (int i = 1; i < banks.size(); i++) {
            lines.add(line(i - 1, "09:" + (15 + i * 5), mule, mule + "@" + banks.get(i), moved));
        }
        lines.add(line(banks.size() - 1, "10:30", mule, "CASH", moved));
        return lines;
    }

    private int share(int stolen) {
        return (int) (stolen * (0.17 + random.nextDouble() * 0.07)) / 100 * 100;
    }

    /** All in the first bank, which can catch it alone. */
    private List<Line> spread(List<String> names) {
        String suspect = names.get(1);
        int stolen = (30 + random.nextInt(60)) * 1000;
        List<Line> lines = new ArrayList<>();
        lines.add(line(0, "11:00", names.get(0), suspect, stolen));
        int first = share(stolen);
        lines.add(line(0, "11:10", suspect, names.get(2), first));
        lines.add(line(0, "11:15", names.get(2), "CASH", first * 6 / 1000 * 100));
        for (int i = 1; i < 4; i++) {
            lines.add(line(0, "11:" + (10 + i * 10), suspect, names.get(2 + i), share(stolen)));
        }
        return lines;
    }

    /** All in the second bank: the first mule's share goes on twice more, then partly out as cash. */
    private List<Line> chain(List<String> names) {
        String suspect = names.get(1);
        int stolen = (30 + random.nextInt(60)) * 1000;
        List<Line> lines = new ArrayList<>();
        lines.add(line(1, "13:00", names.get(0), suspect, stolen));
        int first = share(stolen);
        lines.add(line(1, "13:10", suspect, names.get(2), first));
        lines.add(line(1, "13:12", names.get(2), names.get(6), first));
        lines.add(line(1, "13:14", names.get(6), names.get(7), first));
        lines.add(line(1, "13:16", names.get(7), "CASH", first * 6 / 1000 * 100));
        for (int i = 1; i < 4; i++) {
            lines.add(line(1, "13:" + (10 + i * 10), suspect, names.get(2 + i), share(stolen)));
        }
        return lines;
    }

    private List<Line> split(int banks, List<String> names) {
        String suspect = names.get(1);
        int stolen = (30 + random.nextInt(60)) * 1000;
        List<Line> lines = new ArrayList<>();
        lines.add(line(0, "09:00", names.get(0), suspect, stolen));
        int first = 0;
        for (int i = 0; i < 4; i++) {
            int share = share(stolen);
            first = i == 0 ? share : first;
            lines.add(line(i % banks, (10 + i) + ":00", suspect, names.get(2 + i), share));
        }
        // the first mule takes out cash at another bank than the one that paid them
        lines.add(line(1, "12:30", names.get(2), "CASH", first * 6 / 1000 * 100));
        return lines;
    }

    private static Line line(int bank, String time, String from, String to, int amount) {
        return new Line(bank, time, from + "," + to + "," + amount + "," + time);
    }

    private static String section(String bank, List<Line> lines) {
        return "for " + bank + ":\nfrom,to,amount,time\n" + String.join("\n",
                lines.stream().sorted(Comparator.comparing(Line::time)).map(Line::text).toList()) + "\n";
    }

    private static String prompt(List<String> banks, String needed, List<String> cast, List<String> stories) {
        return """
                Create made-up practice data for a student simulation of %d banks in India: %s.
                Nothing in it is real: invent every person, and use no real account numbers.

                These things happen on this day:
                - %s
                Nearly all other payments are ordinary.
                "name@bank" means that person's own account at that other bank.

                Reply with one CSV only, no explanation. Give each bank its own section, starting with its
                heading. Keep the headings and these lines exactly as written:

                %s

                Then add 5 to 8 ordinary payments to every section, between other invented people:
                - first names common in India, without commas and without the @ sign
                - never use these names: %s
                - nobody pays more than 2 different people
                - random, realistic amounts in rupees, as plain numbers
                - time as HH:MM between 09:00 and 18:00, and each section in time order
                """.formatted(banks.size(), String.join(", ", banks), String.join("\n- ", stories), needed,
                String.join(", ", cast));
    }
}
