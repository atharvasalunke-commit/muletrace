package com.muletrace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.muletrace.service.Space;
import com.muletrace.service.SpaceService;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** Two registered users and the built-in one never see or change each other's data. Needs Redis. */
@WithAnonymousUser
class PrivateDataTest extends BackendTest {

    private static final String FILE = "Asha K,Ravi K,50000\nRavi K,N1,8000\nRavi K,N2,8000\nRavi K,N3,8000\n"
            + "N1,CASH,8000\nRavi K,N4,8000\nRavi K,N5,8000";

    @Autowired
    private SpaceService spaces;

    private final String asha = "a" + UUID.randomUUID().toString().substring(0, 8);
    private final String ravi = "r" + UUID.randomUUID().toString().substring(0, 8);
    private String ashaToken;
    private String raviToken;
    private String builtInToken;

    @BeforeEach
    void register() throws Exception {
        ashaToken = registered(asha);
        raviToken = registered(ravi);
        builtInToken = token("security", "test-security");
    }

    @AfterEach
    void clean() {
        simulator.reset(spaces.of(asha));
        simulator.reset(spaces.of(ravi));
    }

    private String registered(String name) throws Exception {
        json(post("/api/auth/register"), Map.of("username", name, "password", "password123", "role", "SECURITY"))
                .andExpect(status().isCreated());
        return token(name, "password123");
    }

    private String token(String name, String password) throws Exception {
        String body = json(post("/api/auth/login"), Map.of("username", name, "password", password))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonMapper.shared().readTree(body).get("token").asString();
    }

    private ResultActions json(MockHttpServletRequestBuilder request, Map<String, ?> body) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(body)));
    }

    private static MockHttpServletRequestBuilder as(String token, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + token);
    }

    private void upload(String token) throws Exception {
        json(as(token, post("/api/analyze/load")), Map.of("csv", FILE)).andExpect(status().isOk());
    }

    private void seesNothing(String token) throws Exception {
        for (String url : new String[] {"/api/cases", "/api/transactions", "/api/allowlist"}) {
            mvc.perform(as(token, get(url))).andExpect(jsonPath("$.length()").value(0));
        }
        mvc.perform(as(token, get("/api/counters"))).andExpect(jsonPath("$.redis").value("UP"))
                .andExpect(jsonPath("$.accounts").isEmpty());
        mvc.perform(as(token, get("/api/status")))
                .andExpect(jsonPath("$.database.accounts").value(44))
                .andExpect(jsonPath("$.database.transactions").value(0))
                .andExpect(jsonPath("$.database.cases").value(0));
    }

    private long ashasCase() throws Exception {
        String body = mvc.perform(as(ashaToken, get("/api/cases"))).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].suspectName").value("Ravi K"))
                .andExpect(jsonPath("$[0].heldAmount").value(42000.0))
                .andExpect(jsonPath("$[0].withdrawnAmount").value(8000.0))
                .andReturn().getResponse().getContentAsString();
        return JsonMapper.shared().readTree(body).get(0).get("id").asLong();
    }

    @Test
    void anUploadIsSeenOnlyByItsOwner() throws Exception {
        upload(ashaToken);

        assertThat(Space.number(ashasCase())).isEqualTo(1);
        seesNothing(raviToken);
        seesNothing(builtInToken);
        // a user who registers after the upload, as in the bug report
        String late = "l" + UUID.randomUUID().toString().substring(0, 8);
        seesNothing(registered(late));
        mvc.perform(as(raviToken, get("/api/audit"))).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].actor").value(ravi));
    }

    @Test
    void anotherUsersCaseLooksLikeOneThatDoesNotExist() throws Exception {
        upload(ashaToken);
        long id = ashasCase();
        for (String token : new String[] {raviToken, builtInToken}) {
            mvc.perform(as(token, get("/api/cases/{id}", id))).andExpect(status().isNotFound());
            mvc.perform(as(token, post("/api/cases/{id}/report", id))).andExpect(status().isNotFound());
            mvc.perform(as(token, post("/api/cases/{id}/dismiss", id))).andExpect(status().isNotFound());
            json(as(token, post("/api/cases/{id}/release", id)), Map.of("accountId", spaces.of(asha).id(1001)))
                    .andExpect(status().isNotFound());
        }
        ashasCase(); // still open, still 42000 held
        mvc.perform(as(ashaToken, get("/api/cases/{id}", id))).andExpect(status().isOk());
    }

    @Test
    void nobodyCanMoveOrVerifyAnotherUsersAccounts() throws Exception {
        long mine = spaces.of(ravi).id(1);
        long hers = spaces.of(asha).id(1);
        for (long[] pair : new long[][] {{hers, mine}, {mine, hers}, {1, mine}, {mine, 1}}) {
            json(as(raviToken, post("/api/transfers")),
                    Map.of("from", pair[0], "to", pair[1], "amount", 100, "type", "TRANSFER"))
                    .andExpect(status().isBadRequest());
        }
        json(as(raviToken, post("/api/allowlist")), Map.of("accountId", hers, "reason", "x"))
                .andExpect(status().isBadRequest());
        json(as(ashaToken, post("/api/allowlist")), Map.of("accountId", hers, "reason", "x"))
                .andExpect(status().isOk());
        mvc.perform(as(raviToken, delete("/api/allowlist/{id}", hers))).andExpect(status().isNotFound());
    }

    @Test
    void theModeAResetAndAKeyStayWithTheirUser() throws Exception {
        upload(ashaToken);
        json(as(raviToken, put("/api/mode")), Map.of("mode", "SHADOW")).andExpect(status().isOk());
        mvc.perform(as(ashaToken, get("/api/mode"))).andExpect(jsonPath("$.mode").value("AUTO_HOLD"));
        mvc.perform(as(builtInToken, get("/api/mode"))).andExpect(jsonPath("$.mode").value("AUTO_HOLD"));

        mvc.perform(as(raviToken, post("/api/simulator/reset"))).andExpect(status().isOk());
        mvc.perform(as(builtInToken, post("/api/simulator/reset"))).andExpect(status().isOk());
        ashasCase();

        for (String name : new String[] {asha, ravi}) {
            json(as(name.equals(asha) ? ashaToken : raviToken, post("/api/transfers"))
                    .header("Idempotency-Key", "same"), Map.of("from", spaces.of(name).id(8),
                    "to", spaces.of(name).id(9), "amount", 100, "type", "TRANSFER"))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void anUploadLetsOtherUsersPayInBetween() throws Exception {
        String big = IntStream.range(0, 300).mapToObj(i -> "P" + i % 40 + ",Q" + i % 40 + ",100")
                .collect(Collectors.joining("\n"));
        AtomicBoolean loaded = new AtomicBoolean();
        AtomicReference<Exception> problem = new AtomicReference<>();
        Thread upload = Thread.ofPlatform().start(() -> {
            try {
                json(as(ashaToken, post("/api/analyze/load")), Map.of("csv", big)).andExpect(status().isOk());
            } catch (Exception | AssertionError e) {
                problem.set(new Exception(e));
            }
            loaded.set(true);
        });
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (payments(asha) == 0) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(5);
        }
        json(as(raviToken, post("/api/transfers")), Map.of("from", spaces.of(ravi).id(8),
                "to", spaces.of(ravi).id(9), "amount", 100, "type", "TRANSFER")).andExpect(status().isOk());
        assertThat(loaded).isFalse();
        assertThat(payments(asha)).isLessThan(300);

        upload.join();
        assertThat(problem.get()).isNull();
        assertThat(payments(asha)).isEqualTo(300);
    }

    @Test
    void aResetStopsAnUploadThatIsStillLoading() throws Exception {
        String big = IntStream.range(0, 400).mapToObj(i -> "P" + i % 40 + ",Q" + i % 40 + ",100")
                .collect(Collectors.joining("\n"));
        AtomicReference<Integer> answer = new AtomicReference<>();
        Thread upload = Thread.ofPlatform().start(() -> {
            try {
                answer.set(json(as(ashaToken, post("/api/analyze/load")), Map.of("csv", big))
                        .andReturn().getResponse().getStatus());
            } catch (Exception e) {
                answer.set(500);
            }
        });
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (payments(asha) == 0) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(5);
        }
        mvc.perform(as(ashaToken, post("/api/simulator/reset"))).andExpect(status().isOk());
        upload.join();
        assertThat(answer.get()).isEqualTo(409);
        assertThat(payments(asha)).isZero();
    }

    private int payments(String name) {
        Space space = spaces.of(name);
        return jdbc.sql("SELECT COUNT(*) FROM transactions WHERE from_account_id BETWEEN ? AND ?")
                .params(space.start(), space.end()).query(Integer.class).single();
    }

    @Test
    void aSampleScamStaysPrivateToo() throws Exception {
        mvc.perform(as(ashaToken, post("/api/simulator/scam"))).andExpect(status().isOk());
        long deadline = System.nanoTime() + 20_000_000_000L;
        String cases;
        do {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(50);
            cases = mvc.perform(as(ashaToken, get("/api/cases"))).andReturn().getResponse().getContentAsString();
        } while (JsonMapper.shared().readTree(cases).isEmpty());

        assertThat(JsonMapper.shared().readTree(cases).get(0).get("heldAmount").asDouble()).isEqualTo(42000);
        seesNothing(raviToken);
        seesNothing(builtInToken);
    }
}
