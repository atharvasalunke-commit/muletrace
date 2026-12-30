package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.muletrace.dto.Features;
import com.muletrace.repository.FeatureRepository;
import java.io.File;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The shared feature test: the Python service must pass the same file. */
class FeatureCasesTest extends BackendTest {

    @Autowired
    private FeatureRepository features;

    @TestFactory
    List<DynamicTest> sharedCases() {
        JsonNode cases = JsonMapper.shared().readTree(new File("../contracts/feature-cases.json")).get("cases");
        assertThat(cases.size()).isPositive();
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode c : cases) {
            tests.add(DynamicTest.dynamicTest(c.get("name").asString(), () -> check(c)));
        }
        return tests;
    }

    private void check(JsonNode c) {
        jdbc.sql("DELETE FROM transactions").update();
        for (JsonNode t : c.get("transactions")) {
            jdbc.sql("INSERT INTO transactions (id, from_account_id, to_account_id, amount, type, status, created_at)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?)")
                    .params(t.get("id").asLong(), t.get("from").asLong(),
                            t.get("to").isNull() ? null : t.get("to").asLong(),
                            t.get("amount").decimalValue(), t.get("type").asString(), t.get("status").asString(),
                            LocalDateTime.ofInstant(Instant.parse(t.get("createdAt").asString()), ZoneOffset.UTC))
                    .update();
        }

        Features actual = features.compute(c.get("scoreTransactionId").asLong());

        JsonNode expected = c.get("expected");
        assertThat(actual.outInRatio()).isCloseTo(expected.get("out_in_ratio_24h").asDouble(), within(0.0001));
        assertThat(actual.amountInRatio()).isCloseTo(expected.get("amount_in_ratio_24h").asDouble(), within(0.0001));
        assertThat(actual.fanOut()).isEqualTo(expected.get("fan_out_24h").asInt());
        assertThat(actual.fanIn()).isEqualTo(expected.get("fan_in_24h").asInt());
        assertThat(actual.outCount()).isEqualTo(expected.get("out_count_24h").asInt());
        assertThat(actual.receiverFanIn()).isEqualTo(expected.get("receiver_fan_in_24h").asInt());
    }
}
