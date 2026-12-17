package com.smartbusiness.platform;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "spring.datasource.hikari.initialization-fail-timeout=-1"
})
class PlatformApplicationTest {

    @Test
    void contextLoads() {
    }
}
