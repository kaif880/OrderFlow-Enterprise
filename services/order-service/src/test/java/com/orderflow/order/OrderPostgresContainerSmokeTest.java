package com.orderflow.order;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the mandatory PostgreSQL upgrade path against a pre-payment order.
 */
@Testcontainers
class OrderPostgresContainerSmokeTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orderflow_orders")
            .withUsername("orderflow_order_user")
            .withPassword("testcontainers_local");

    @Test
    void existingOrderSurvivesUpgradeWithSafePaymentDefaults() throws Exception {
        var configuration = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration");
        assertThat(configuration.target("2").load().migrate().migrationsExecuted).isEqualTo(2);
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO customers (id, customer_code, full_name, email)
                    VALUES ('ae4beb6f-fd66-4517-b941-649a3349b93b', 'MIGRATION', 'Migration Fixture', 'fixture@example.test')
                    """);
            statement.executeUpdate("""
                    INSERT INTO orders (id, order_number, customer_id, warehouse_id, warehouse_code, status, subtotal_amount, total_amount)
                    VALUES (gen_random_uuid(), 'ORD-MIGRATION', 'ae4beb6f-fd66-4517-b941-649a3349b93b',
                            gen_random_uuid(), 'WAREHOUSE', 'AWAITING_PAYMENT', 35.00, 35.00)
                    """);
        }

        Flyway flyway = configuration.target("latest").load();
        MigrateResult result = flyway.migrate();
        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isEqualTo(3);
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement();
             ResultSet order = statement.executeQuery("""
                     SELECT status, total_amount, paid_amount, refunded_amount, payment_id
                     FROM orders WHERE order_number = 'ORD-MIGRATION'
                     """)) {
            assertThat(order.next()).isTrue();
            assertThat(order.getString("status")).isEqualTo("AWAITING_PAYMENT");
            assertThat(order.getBigDecimal("total_amount")).isEqualByComparingTo("35.00");
            assertThat(order.getBigDecimal("paid_amount")).isZero();
            assertThat(order.getBigDecimal("refunded_amount")).isZero();
            assertThat(order.getObject("payment_id")).isNull();
            assertThat(order.next()).isFalse();
        }
    }
}
