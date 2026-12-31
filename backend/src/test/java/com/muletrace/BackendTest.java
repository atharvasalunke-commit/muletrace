package com.muletrace;

import com.muletrace.service.SimulatorService;
import com.muletrace.service.Space;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
// tests are logged in as a security officer unless they say otherwise (see RoleTest)
@WithMockUser(username = "security", roles = "SECURITY")
public abstract class BackendTest {

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected SimulatorService simulator;

    @Autowired
    protected StringRedisTemplate redis;

    @BeforeEach
    void freshData() {
        simulator.reset(Space.SHARED);
        // wrong passwords in one test must not lock a user in the next
        redis.delete(redis.keys("login:*"));
    }
}
