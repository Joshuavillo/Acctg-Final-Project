package com.balansync.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// A deliberately unreachable local H2 server exercises the real transaction
// manager failing to acquire a connection. No cloud credentials or data are used.
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:tcp://127.0.0.1:1/mem:unavailable",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.sql.init.mode=never",
    "spring.datasource.hikari.initialization-fail-timeout=-1",
    "spring.datasource.hikari.connection-timeout=250",
    "debug=false", "logging.level.org.springframework=WARN", "logging.level.com.balansync=WARN"
})
@AutoConfigureMockMvc
class DatabaseUnavailableTest {
    @Autowired MockMvc mvc;

    @Test void loginReportsDatabaseUnavailabilityInsteadOfInvalidCredentials() throws Exception {
        mvc.perform(get("/health")).andExpect(status().isOk());
        mvc.perform(post("/auth/login").contentType("application/json")
            .content("""
                {"identifier":"connection_test","password":"TestPassword123!"}
                """))
            .andExpect(status().isServiceUnavailable())
            .andExpect(content().json("""
                {"message":"The database is temporarily unavailable. Please try again."}
                """, true));
    }

    @Test void registrationReportsDatabaseUnavailabilityWithoutLeakingConnectionDetails() throws Exception {
        mvc.perform(post("/auth/register").contentType("application/json")
            .content("""
                {"fullName":"Connection test","username":"connection_test",
                 "email":"connection_test@example.invalid","phone":"","password":"TestPassword123!"}
                """))
            .andExpect(status().isServiceUnavailable())
            .andExpect(content().json("""
                {"message":"The database is temporarily unavailable. Please try again."}
                """, true));
    }
}
