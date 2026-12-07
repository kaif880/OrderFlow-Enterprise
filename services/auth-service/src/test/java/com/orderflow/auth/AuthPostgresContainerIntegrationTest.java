package com.orderflow.auth;

import com.orderflow.auth.domain.RefreshToken;
import org.springframework.test.annotation.DirtiesContext;
import com.orderflow.auth.domain.User;
import com.orderflow.auth.dto.AuthDtos.AuthIssuedResult;
import com.orderflow.auth.dto.AuthDtos.LoginRequest;
import com.orderflow.auth.repository.RefreshTokenRepository;
import com.orderflow.auth.repository.RoleRepository;
import com.orderflow.auth.repository.UserRepository;
import com.orderflow.auth.service.AdminBootstrapRunner;
import com.orderflow.auth.service.AuthService;
import com.orderflow.common.contract.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class AuthPostgresContainerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_auth")
            .withUsername("orderflow_auth_user")
            .withPassword("testcontainers_local");

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("orderflow.auth.bootstrap-admin.email", () -> "pg.admin@orderflow.local");
        registry.add("orderflow.auth.bootstrap-admin.password", () -> "PgAdmin#Strong2026!");
        registry.add("orderflow.auth.bootstrap-admin.full-name", () -> "PG Bootstrap Admin");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private AdminBootstrapRunner bootstrapRunner;

    @Autowired
    private AuthService authService;

    @Test
    void flywayAppliedV1ToV3BootstrappedAdminIdempotentlyAndEnforcedConcurrentRefreshLocking() throws Exception {
        Integer migrationCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertThat(migrationCount).isEqualTo(3);
        assertThat(roleRepository.count()).isEqualTo(5);

        User bootstrapAdmin = userRepository.findByEmailIgnoreCase("pg.admin@orderflow.local").orElseThrow();
        assertThat(bootstrapAdmin.getRoles()).extracting(r -> r.getName()).containsExactly("ADMIN");

        // Re-running bootstrap runner is strictly idempotent
        bootstrapRunner.run(new DefaultApplicationArguments());
        assertThat(userRepository.countAdminUsers()).isEqualTo(1);

        // Case-insensitive unique index blocks variant duplicate email at PostgreSQL level
        User duplicateCase = new User("PG.ADMIN@orderflow.local", "hash", "Duplicate", true);
        assertThatThrownBy(() -> userRepository.saveAndFlush(duplicateCase))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Concurrent refresh token rotation: pessimistic DB lock ensures 1 succeeds, 1 fails & compromises family
        AuthIssuedResult issued = authService.login(
                new LoginRequest("pg.admin@orderflow.local", "PgAdmin#Strong2026!"),
                "127.0.0.1",
                "JUnit-Concurrency"
        );
        String rawRefreshToken = issued.rawRefreshToken();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<Boolean> attemptRefresh = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    authService.refresh(rawRefreshToken, "127.0.0.1", "ConcurrentClient");
                    return true;
                } catch (BusinessException ex) {
                    return false;
                }
            };

            Future<Boolean> first = pool.submit(attemptRefresh);
            Future<Boolean> second = pool.submit(attemptRefresh);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Boolean> outcomes = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }

        List<RefreshToken> tokens = refreshTokenRepository.findAll();
        assertThat(tokens).isNotEmpty();
        assertThat(tokens).allSatisfy(token -> assertThat(token.getRevokedAt()).isNotNull());
    }
}
