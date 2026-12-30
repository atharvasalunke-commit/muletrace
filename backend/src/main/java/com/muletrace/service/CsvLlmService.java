package com.muletrace.service;

import com.muletrace.dto.CsvParseResponse;
import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.TransactionType;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Converts plain-English scam/transfer descriptions or messy CSV text into clean
 * `id,from_id,to_id,amount,type` rows.
 *
 * Uses Gemini API when `GEMINI_API_KEY` is configured (key passed via header, never committed),
 * and falls back cleanly to a deterministic CSV + English sentence parser otherwise.
 */
@Service
public class CsvLlmService {

    private static final Logger log = LoggerFactory.getLogger(CsvLlmService.class);
    private static final String HEADER = "id,from_id,to_id,amount,type";
    private static final Pattern AMOUNT_PATTERN = Pattern.compile("(?:₹|rs\\.?|inr|\\$)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)(\\s*k)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern ACCOUNT_TOKEN = Pattern.compile(
            "\\b(victim|employer|client|staff10|staff[1-9]|m[1-5]|asha|ravi|meena|imran|priya|john|kavita|arjun|sara|vikram|neha|dev|c)\\b|\\baccount\\s*#?(\\d{1,2})\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Map<String, Long> NAME_TO_ID = buildAccountMap();

    private final String apiKey;
    private final String model;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json = JsonMapper.shared();

    public CsvLlmService(
            @Value("${muletrace.gemini.api-key:}") String apiKey,
            @Value("${muletrace.gemini.model:gemini-2.5-flash}") String model) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = (model == null || model.isBlank()) ? "gemini-2.5-flash" : model.trim();
    }

    public CsvParseResponse parse(String input) {
        List<String> warnings = new ArrayList<>();
        if (!apiKey.isBlank()) {
            try {
                String rawCsv = callGemini(input);
                CsvParseResponse validated = validateCsv(rawCsv, "gemini:" + model, warnings);
                if (!validated.transfers().isEmpty()) {
                    return validated;
                }
                warnings.add("Gemini returned no valid transfer rows; used fallback parser.");
            } catch (Exception e) {
                log.warn("Gemini CSV conversion failed, using fallback parser: {}", e.getMessage());
                warnings.add("Gemini API unavailable (" + e.getMessage() + "); used built-in parser.");
            }
        } else {
            warnings.add("GEMINI_API_KEY not set on server; used built-in CSV/English parser.");
        }

        // Fallback handles raw CSV directly first, then plain English sentences
        CsvParseResponse asCsv = validateCsv(input, "fallback-parser", new ArrayList<>());
        if (!asCsv.transfers().isEmpty()) {
            warnings.addAll(asCsv.warnings());
            return new CsvParseResponse(asCsv.csv(), asCsv.source(), asCsv.transfers(), warnings);
        }
        return parseEnglish(input, warnings);
    }

    private String callGemini(String input) throws Exception {
        String systemPrompt = """
                Convert the user's transfer description or messy data into strict CSV ONLY.
                Output MUST start with this exact header:
                id,from_id,to_id,amount,type
                Rules:
                - No markdown fences, no explanations, CSV lines only.
                - id: tx1, tx2, tx3, ...
                - type: TRANSFER or WITHDRAWAL
                - For WITHDRAWAL, leave to_id empty (e.g. tx3,3,,8000,WITHDRAWAL)
                - amount: plain positive number without commas or currency symbols
                - Use ONLY these seeded account IDs:
                  1=Victim, 2=C, 3=M1, 4=M2, 5=M3, 6=M4, 7=M5,
                  8=Asha, 9=Ravi, 10=Meena, 11=Imran, 12=Priya, 13=John,
                  14=Kavita, 15=Arjun, 16=Sara, 17=Vikram, 18=Neha, 19=Dev,
                  20=Employer, 21=Client, 22..31=Staff1..Staff10
                Input:
                """ + input;

        String payload = json.writeValueAsString(Map.of(
                "contents", List.of(Map.of(
                        "parts", List.of(Map.of("text", systemPrompt)))),
                "generationConfig", Map.of("temperature", 0.0)));

        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();

        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + resp.statusCode());
        }
        JsonNode root = json.readTree(resp.body());
        JsonNode textNode = root.path("candidates").path(0).path("content").path("parts").path(0).path("text");
        if (textNode.isMissingNode() || textNode.asString().isBlank()) {
            throw new IllegalStateException("Empty Gemini response");
        }
        return stripFences(textNode.asString());
    }

    private static String stripFences(String raw) {
        String cleaned = raw.trim();
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replaceFirst("^```[a-zA-Z]*\\s*", "");
            cleaned = cleaned.replaceFirst("\\s*```$", "");
        }
        return cleaned.trim();
    }

    CsvParseResponse validateCsv(String text, String source, List<String> warnings) {
        List<TransferRequest> transfers = new ArrayList<>();
        List<String> linesOut = new ArrayList<>();
        linesOut.add(HEADER);

        String[] lines = text.split("\\r?\\n");
        int seq = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.startsWith("id,") || lower.startsWith("from_id,")) {
                continue;
            }
            String[] cols = line.split("\\s*[,\\t]\\s*", -1);
            if (cols.length < 4) {
                continue;
            }
            try {
                String id;
                int offset;
                if (cols.length >= 5) {
                    id = cols[0].isBlank() ? "tx" + (seq + 1) : cols[0].trim();
                    offset = 1;
                } else {
                    id = "tx" + (seq + 1);
                    offset = 0;
                }
                Long from = parseAccount(cols[offset]);
                String rawTo = cols[offset + 1].trim();
                BigDecimal amount = new BigDecimal(cols[offset + 2].replaceAll("[,₹$\\s]", ""));
                String rawType = cols[offset + 3].trim().toUpperCase(Locale.ROOT);
                TransactionType type = "WITHDRAWAL".equals(rawType) || rawTo.isEmpty()
                        ? TransactionType.WITHDRAWAL
                        : TransactionType.TRANSFER;
                Long to = type == TransactionType.WITHDRAWAL ? null : parseAccount(rawTo);
                if (from == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
                    warnings.add("Skipped line " + (i + 1) + ": invalid account or amount");
                    continue;
                }
                if (type == TransactionType.TRANSFER && (to == null || from.equals(to))) {
                    warnings.add("Skipped line " + (i + 1) + ": invalid receiver");
                    continue;
                }
                seq++;
                transfers.add(new TransferRequest(from, to, amount, type));
                linesOut.add(id + "," + from + "," + (to == null ? "" : to) + ","
                        + amount.stripTrailingZeros().toPlainString() + "," + type.name());
            } catch (Exception e) {
                warnings.add("Skipped line " + (i + 1) + ": " + e.getMessage());
            }
        }
        return new CsvParseResponse(String.join("\n", linesOut), source, transfers, warnings);
    }

    private CsvParseResponse parseEnglish(String input, List<String> warnings) {
        List<TransferRequest> transfers = new ArrayList<>();
        List<String> linesOut = new ArrayList<>();
        linesOut.add(HEADER);

        String[] sentences = input.split("[.\\n;]+");
        int seq = 0;
        for (String raw : sentences) {
            String sentence = raw.trim();
            if (sentence.isEmpty()) {
                continue;
            }
            List<Long> accounts = extractAccounts(sentence);
            BigDecimal amount = extractAmount(sentence);
            if (accounts.isEmpty() || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
                warnings.add("Could not parse sentence: \"" + sentence + "\"");
                continue;
            }
            String lower = sentence.toLowerCase(Locale.ROOT);
            boolean isWithdrawal = lower.contains("withdraw") || lower.contains("cash out") || lower.contains("cashout");
            if (isWithdrawal || accounts.size() == 1) {
                if (!isWithdrawal) {
                    warnings.add("Skipped sentence (needs sender & receiver): \"" + sentence + "\"");
                    continue;
                }
                seq++;
                Long from = accounts.getFirst();
                transfers.add(new TransferRequest(from, null, amount, TransactionType.WITHDRAWAL));
                linesOut.add("tx" + seq + "," + from + ",," + amount.stripTrailingZeros().toPlainString() + ",WITHDRAWAL");
            } else {
                Long from = accounts.getFirst();
                for (int j = 1; j < accounts.size(); j++) {
                    Long to = accounts.get(j);
                    if (from.equals(to)) {
                        continue;
                    }
                    seq++;
                    transfers.add(new TransferRequest(from, to, amount, TransactionType.TRANSFER));
                    linesOut.add("tx" + seq + "," + from + "," + to + ","
                            + amount.stripTrailingZeros().toPlainString() + ",TRANSFER");
                }
            }
        }
        return new CsvParseResponse(String.join("\n", linesOut), "fallback-parser", transfers, warnings);
    }

    private static Long parseAccount(String raw) {
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        if (s.matches("\\d+")) {
            long id = Long.parseLong(s);
            return (id >= 1 && id <= 31) ? id : null;
        }
        return NAME_TO_ID.get(s.toLowerCase(Locale.ROOT));
    }

    private static List<Long> extractAccounts(String sentence) {
        List<Long> found = new ArrayList<>();
        Matcher m = ACCOUNT_TOKEN.matcher(sentence);
        while (m.find()) {
            String name = m.group(1);
            String num = m.group(2);
            Long id = name != null ? NAME_TO_ID.get(name.toLowerCase(Locale.ROOT)) : parseAccount(num);
            if (id != null) {
                found.add(id);
            }
        }
        return found;
    }

    private static BigDecimal extractAmount(String sentence) {
        // Ignore account names/numbers like M1..M5 or Staff1..Staff10 when picking the amount
        String stripped = sentence.replaceAll("(?i)\\b(staff\\d+|m[1-5]|account\\s*#?\\d+)\\b", " ");
        Matcher m = AMOUNT_PATTERN.matcher(stripped);
        while (m.find()) {
            String digits = m.group(1).replace(",", "");
            BigDecimal val = new BigDecimal(digits);
            if (m.group(2) != null) {
                val = val.multiply(BigDecimal.valueOf(1000));
            }
            if (val.compareTo(BigDecimal.ZERO) > 0) {
                return val;
            }
        }
        return null;
    }

    private static Map<String, Long> buildAccountMap() {
        Map<String, Long> map = new LinkedHashMap<>();
        map.put("victim", 1L);
        map.put("c", 2L);
        map.put("m1", 3L);
        map.put("m2", 4L);
        map.put("m3", 5L);
        map.put("m4", 6L);
        map.put("m5", 7L);
        map.put("asha", 8L);
        map.put("ravi", 9L);
        map.put("meena", 10L);
        map.put("imran", 11L);
        map.put("priya", 12L);
        map.put("john", 13L);
        map.put("kavita", 14L);
        map.put("arjun", 15L);
        map.put("sara", 16L);
        map.put("vikram", 17L);
        map.put("neha", 18L);
        map.put("dev", 19L);
        map.put("employer", 20L);
        map.put("client", 21L);
        for (int i = 1; i <= 10; i++) {
            map.put("staff" + i, 21L + i);
        }
        return map;
    }
}
