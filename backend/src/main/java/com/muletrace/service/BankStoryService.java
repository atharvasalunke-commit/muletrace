package com.muletrace.service;

import com.muletrace.dto.BankStory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;

/**
 * Writes a prompt and a ready-made sample over the chosen banks, for any mix of cases at once. The
 * prompt only tells the story and its rules, so the AI tool invents the people, amounts and times
 * itself. Its rules are a little stricter than the detector's, to leave room for mistakes. HOP: a mule moves the money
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

    /** Needs at least two banks, without commas in their names because of the CSV. */
    public BankStory write(List<String> banks, Set<Type> types) {
        List<String> people = new ArrayList<>(PEOPLE);
        Collections.shuffle(people);
        Iterator<String> next = people.iterator();

        List<Line> lines = new ArrayList<>();
        // each story has its own people, so that one cannot change the result of another
        for (Type type : EnumSet.copyOf(types)) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < size(type); i++) {
                names.add(next.next() + " " + "BCDGHJKLMNPRSTV".charAt(random.nextInt(15)));
            }
            lines.addAll(switch (type) {
                case SPREAD -> spread(names);
                case CHAIN -> chain(names);
                case HOP -> hop(banks, names);
                case SPLIT -> split(banks.size(), names);
                case SALARY -> salary(banks, names);
            });
        }

        StringBuilder sample = new StringBuilder();
        for (int i = 0; i < banks.size(); i++) {
            int bank = i;
            List<Line> more = new ArrayList<>(lines.stream().filter(l -> l.bank() == bank).toList());
            more.add(new Line(i, "09:30", "Lata " + i + ",Sunil " + i + ",1200,09:30"));
            more.add(new Line(i, "14:30", "Pooja " + i + ",Imran " + i + ",800,14:30"));
            sample.append(section(banks.get(i), more)).append('\n');
        }
        return new BankStory(banks, prompt(banks, types), sample.toString().strip());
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

    /** What happens, without any name, amount or time the AI tool could just copy. */
    private static String story(Type type, List<String> banks) {
        String first = banks.get(0);
        return switch (type) {
            case SPREAD -> """
                    Fast split, all inside %s. A victim is tricked into one large payment to a mule. Within
                       an hour the mule pays 4 or 5 different people, together at least 70%% of that money. One of
                       them withdraws part of their share as cash.""".formatted(first);
            case CHAIN -> """
                    Chain, all inside %s. A victim is tricked into one large payment to a mule. Within an hour
                       the mule pays 4 or 5 different people, together at least 70%% of that money. One of them passes
                       their whole share to a new person, who passes it to another new person, who withdraws part
                       of it as cash.""".formatted(banks.get(1));
            case HOP -> """
                    Own accounts. One mule has an account at every bank, under exactly the same name. A victim
                       pays them 30000 or more at %s, in one payment. The mule withdraws at most 10%% as cash, and
                       then moves all the rest between their own accounts: %s. The first move is within 30
                       minutes of the victim's payment. At the last bank they withdraw it all as cash."""
                    .formatted(first, String.join(", then ", banks));
            case SPLIT -> """
                    Split from several banks. One mule has an account at every bank, under exactly the same
                       name. A victim pays them one large amount at %s. After that the mule pays 4 different people,
                       about a fifth of that money to each. The 4 payments are spread over all the banks: each is
                       in the section of the bank it is paid from.""".formatted(first);
            case SALARY -> """
                    Salary day, no scam. An employer at %s pays salaries to 4 employees, some of them at the
                       other banks. Nobody pays the employer.""".formatted(first);
        };
    }

    private static String prompt(List<String> banks, Set<Type> types) {
        List<String> stories = EnumSet.copyOf(types).stream().map(type -> story(type, banks)).toList();
        String numbered = IntStream.range(0, stories.size())
                .mapToObj(i -> (i + 1) + ". " + stories.get(i))
                .collect(Collectors.joining("\n"));
        String headings = banks.stream().map(b -> "for " + b + ":\nfrom,to,amount,time")
                .collect(Collectors.joining("\n...\n"));
        return """
                Create made-up practice data for a student simulation of %d banks in India: %s.
                Nothing in it is real. Invent every person, amount and time yourself, and use no real
                account numbers.

                What happens on this day. Use different people for each item:
                %s

                Also add 5 to 8 ordinary payments to every bank, between other people who are in none of the
                items above. None of them pays more than 2 different people.

                Reply with one CSV only, no explanation. Give each bank its own section, with exactly these
                headings:

                %s
                ...

                Rules:
                - One payment per line, in the section of the bank it is paid from, in time order. Write each
                  payment once: not again under the bank that receives it.
                - Names are a first name and a surname common in India, without commas, 30 characters
                  at most. Every person has a different name, and is written the same way everywhere.
                - For a payment to an account at another bank, write NAME@BANK in the to column, with the
                  full bank name from its heading, not a short form such as SBI. For example, a move to an own account: NAME,NAME@%s,AMOUNT,TIME
                - For a cash withdrawal, write CASH in the to column.
                - amount is a plain number in rupees, without commas or symbols. Choose random, realistic ones.
                - time is HH:MM between 09:00 and 18:00. Money must arrive before it is sent on, also when it
                  comes from another bank.
                - Nobody pays their own name without @BANK after it.

                Before you reply, check every line against these rules and correct it.
                """.formatted(banks.size(), String.join(", ", banks), numbered, headings, banks.getLast());
    }
}
