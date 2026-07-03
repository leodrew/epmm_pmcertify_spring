package com.tsmc.pmc;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Boots the entire application context against in-memory H2 (test profile).
 * Catches broken bean wiring, invalid configuration properties, AOP/cache/
 * resilience misconfiguration — without needing Oracle.
 */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationContextTest {

    @Test
    void contextLoads() {
        // passes if the ApplicationContext starts
    }
}
