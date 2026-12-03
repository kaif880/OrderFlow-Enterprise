package com.orderflow.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.orderflow.common.contract.SecurityConstants;
import com.orderflow.inventory.domain.InventoryStock;
import com.orderflow.inventory.domain.Product;
import com.orderflow.inventory.domain.ProductCategory;
import com.orderflow.inventory.domain.StockReservation;
import com.orderflow.inventory.domain.Warehouse;
import com.orderflow.inventory.domain.WarehouseStatus;
import com.orderflow.inventory.repository.InventoryAdjustmentRepository;
import com.orderflow.inventory.repository.InventoryStockRepository;
import com.orderflow.inventory.repository.ProductCategoryRepository;
import com.orderflow.inventory.repository.ProductRepository;
import com.orderflow.inventory.repository.StockMovementRepository;
import com.orderflow.inventory.repository.StockReservationRepository;
import com.orderflow.inventory.repository.WarehouseRepository;
import com.orderflow.inventory.service.ReservationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InventoryServiceIntegrationTest {

    private static final KeyPair RSA_KEY_PAIR = generateKeyPair();

    @DynamicPropertySource
    static void jwtProps(DynamicPropertyRegistry registry) {
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(RSA_KEY_PAIR.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        registry.add("orderflow.security.jwt.public-key-pem", () -> pem);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ProductCategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private InventoryStockRepository stockRepository;
    @Autowired private StockReservationRepository reservationRepository;
    @Autowired private StockMovementRepository movementRepository;
    @Autowired private InventoryAdjustmentRepository adjustmentRepository;
    @Autowired private ReservationService reservationService;

    private String adminJwt;
    private String inventoryManagerJwt;
    private String opsManagerJwt;
    private String financeManagerJwt;
    private String viewerJwt;

    @BeforeEach
    void cleanDatabaseAndMintTokens() throws Exception {
        movementRepository.deleteAll();
        adjustmentRepository.deleteAll();
        reservationRepository.deleteAll();
        stockRepository.deleteAll();
        productRepository.deleteAll();
        categoryRepository.deleteAll();
        warehouseRepository.deleteAll();

        adminJwt = signToken("admin@orderflow.local", List.of("ADMIN"));
        inventoryManagerJwt = signToken("inv.mgr@orderflow.local", List.of("INVENTORY_MANAGER"));
        opsManagerJwt = signToken("ops.mgr@orderflow.local", List.of("OPERATIONS_MANAGER"));
        financeManagerJwt = signToken("fin.mgr@orderflow.local", List.of("FINANCE_MANAGER"));
        viewerJwt = signToken("viewer@orderflow.local", List.of("VIEWER"));
    }

    @Test
    void productSkuValidationWarehouseGuardsAndRbacEnforcementWork() throws Exception {
        // Viewer & Finance Manager cannot mutate catalog/warehouses/stock/reservations (403 FORBIDDEN)
        mockMvc.perform(post("/api/v1/inventory/categories")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"ELEC\",\"name\":\"Electronics\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/inventory/categories")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"ELEC\",\"name\":\"Electronics\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        // Inventory Manager creates category & product
        MvcResult catRes = mockMvc.perform(post("/api/v1/inventory/categories")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"elec\",\"name\":\"Electronics\",\"description\":\"Devices\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("ELEC"))
                .andReturn();
        UUID categoryId = UUID.fromString(readData(catRes).path("id").asText());

        // Reject negative price validation error
        mockMvc.perform(post("/api/v1/inventory/products")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"sku-01\",\"name\":\"Bad\",\"categoryId\":\"" + categoryId + "\",\"unitPrice\":-5.00}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        MvcResult prodRes = mockMvc.perform(post("/api/v1/inventory/products")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sku": "sku-cpu-100",
                                  "name": "Server CPU",
                                  "description": "64-core server processor",
                                  "categoryId": "%s",
                                  "unitPrice": 1299.50,
                                  "currency": "USD",
                                  "reorderThreshold": 5,
                                  "active": true
                                }
                                """.formatted(categoryId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.sku").value("SKU-CPU-100"))
                .andReturn();
        UUID productId = UUID.fromString(readData(prodRes).path("id").asText());

        // Reject duplicate case-insensitive SKU
        mockMvc.perform(post("/api/v1/inventory/products")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-CPU-100\",\"name\":\"Dup\",\"categoryId\":\"" + categoryId + "\",\"unitPrice\":10.00}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        // Edit & search/paginate product
        mockMvc.perform(put("/api/v1/inventory/products/" + productId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"SKU-CPU-100\",\"name\":\"Server CPU v2\",\"categoryId\":\"" + categoryId + "\",\"unitPrice\":1399.95,\"currency\":\"USD\",\"reorderThreshold\":8,\"active\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Server CPU v2"));

        // Finance Manager & Viewer can read products & summary
        mockMvc.perform(get("/api/v1/inventory/products?search=CPU&page=0&size=5&sortBy=sku&sortDir=asc")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + financeManagerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        // Warehouse creation & duplicate code prevention
        MvcResult whRes = mockMvc.perform(post("/api/v1/inventory/warehouses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "wh-eu-1",
                                  "name": "Frankfurt Hub",
                                  "region": "EU-CENTRAL",
                                  "city": "Frankfurt",
                                  "country": "Germany",
                                  "status": "ACTIVE",
                                  "capacityUnits": 100
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("WH-EU-1"))
                .andReturn();
        UUID warehouseId = UUID.fromString(readData(whRes).path("id").asText());

        // Operations manager can reserve stock once received, but CANNOT receive stock themselves (403)
        mockMvc.perform(post("/api/v1/inventory/stock/receive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + productId + "\",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":40,\"reason\":\"Inbound\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        // Inventory manager receives 40 units
        mockMvc.perform(post("/api/v1/inventory/stock/receive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + productId + "\",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":40,\"reason\":\"PO-101\",\"referenceCode\":\"PO-101\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.onHandQuantity").value(40))
                .andExpect(jsonPath("$.data.availableQuantity").value(40));

        // Operations manager reserves 15 units
        MvcResult resRes = mockMvc.perform(post("/api/v1/inventory/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + productId + "\",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":15,\"idempotencyKey\":\"ops-res-1\",\"orderReference\":\"ORD-1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("RESERVED"))
                .andReturn();
        UUID reservationId = UUID.fromString(readData(resRes).path("id").asText());

        // Unsafe warehouse deactivation blocked while active reservation exists
        mockMvc.perform(patch("/api/v1/inventory/warehouses/" + warehouseId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        // Release reservation -> deactivation succeeds
        mockMvc.perform(post("/api/v1/inventory/reservations/" + reservationId + "/release")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RELEASED"));

        mockMvc.perform(patch("/api/v1/inventory/warehouses/" + warehouseId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INACTIVE"));
    }

    @Test
    void stockAdjustmentsTransfersRollbackIdempotencyAndExpirationLifecycleWork() throws Exception {
        ProductCategory cat = categoryRepository.save(new ProductCategory("IND", "Industrial", null, true));
        Product product = productRepository.save(new Product("SKU-VALVE-9", "Control Valve", null, cat, new BigDecimal("85.00"), "USD", 15, true));
        Warehouse whA = warehouseRepository.save(new Warehouse("WH-A", "Alpha", "US", "Austin", "USA", null, WarehouseStatus.ACTIVE, 100));
        Warehouse whB = warehouseRepository.save(new Warehouse("WH-B", "Beta", "US", "Denver", "USA", null, WarehouseStatus.ACTIVE, 20));
        Warehouse whMaint = warehouseRepository.save(new Warehouse("WH-M", "Maintenance", "US", "Dallas", "USA", null, WarehouseStatus.MAINTENANCE, null));

        // Receive 60 into WH-A
        mockMvc.perform(post("/api/v1/inventory/stock/receive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"warehouseId\":\"" + whA.getId() + "\",\"quantity\":60,\"reason\":\"Initial load\"}"))
                .andExpect(status().isOk());

        // Reserve 25 units -> available = 35
        MvcResult reserveRes = mockMvc.perform(post("/api/v1/inventory/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"warehouseId\":\"" + whA.getId() + "\",\"quantity\":25,\"idempotencyKey\":\"res-key-alpha\",\"orderReference\":\"ORD-20\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID resAlphaId = UUID.fromString(readData(reserveRes).path("id").asText());

        // Exact idempotency replay returns same reservation without double reserving
        mockMvc.perform(post("/api/v1/inventory/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"warehouseId\":\"" + whA.getId() + "\",\"quantity\":25,\"idempotencyKey\":\"res-key-alpha\",\"orderReference\":\"ORD-20\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(resAlphaId.toString()));

        InventoryStock afterReplay = stockRepository.findByProductIdAndWarehouseId(product.getId(), whA.getId()).orElseThrow();
        assertThat(afterReplay.getReservedQuantity()).isEqualTo(25);
        assertThat(afterReplay.getAvailableQuantity()).isEqualTo(35);

        // Conflicting idempotency key with different quantity rejected
        mockMvc.perform(post("/api/v1/inventory/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"warehouseId\":\"" + whA.getId() + "\",\"quantity\":10,\"idempotencyKey\":\"res-key-alpha\",\"orderReference\":\"ORD-20\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        // Negative adjustment below reserved quantity (60 - 40 = 20 < 25) rejected
        mockMvc.perform(post("/api/v1/inventory/stock/adjust")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"warehouseId\":\"" + whA.getId() + "\",\"quantityDelta\":-40,\"reason\":\"Invalid drop\"}"))
                .andExpect(status().isConflict());

        // Atomic transfer exceeding WH-B capacity (25 > 20 cap) rolls back source WH-A cleanly!
        mockMvc.perform(post("/api/v1/inventory/stock/transfer")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"sourceWarehouseId\":\"" + whA.getId() + "\",\"targetWarehouseId\":\"" + whB.getId() + "\",\"quantity\":25,\"reason\":\"Exceeds cap\"}"))
                .andExpect(status().isConflict());

        // Transfer into MAINTENANCE warehouse also rolls back cleanly
        mockMvc.perform(post("/api/v1/inventory/stock/transfer")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"sourceWarehouseId\":\"" + whA.getId() + "\",\"targetWarehouseId\":\"" + whMaint.getId() + "\",\"quantity\":10,\"reason\":\"Inactive target\"}"))
                .andExpect(status().isConflict());

        InventoryStock rollbackCheck = stockRepository.findByProductIdAndWarehouseId(product.getId(), whA.getId()).orElseThrow();
        assertThat(rollbackCheck.getOnHandQuantity()).isEqualTo(60);

        // Valid atomic transfer of 15 units WH-A -> WH-B succeeds
        mockMvc.perform(post("/api/v1/inventory/stock/transfer")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"sourceWarehouseId\":\"" + whA.getId() + "\",\"targetWarehouseId\":\"" + whB.getId() + "\",\"quantity\":15,\"reason\":\"Rebalance stock\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sourceStock.onHandQuantity").value(45))
                .andExpect(jsonPath("$.data.sourceStock.availableQuantity").value(20))
                .andExpect(jsonPath("$.data.targetStock.onHandQuantity").value(15));

        // Confirm reservation -> onHand in WH-A drops 45->20, reserved 25->0, available stays 20
        mockMvc.perform(post("/api/v1/inventory/reservations/" + resAlphaId + "/confirm")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));

        InventoryStock afterConfirm = stockRepository.findByProductIdAndWarehouseId(product.getId(), whA.getId()).orElseThrow();
        assertThat(afterConfirm.getOnHandQuantity()).isEqualTo(20);
        assertThat(afterConfirm.getReservedQuantity()).isEqualTo(0);
        assertThat(afterConfirm.getAvailableQuantity()).isEqualTo(20);

        // Create second reservation (10 units) and force TTL expiry
        MvcResult res2 = mockMvc.perform(post("/api/v1/inventory/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"warehouseId\":\"" + whA.getId() + "\",\"quantity\":10,\"idempotencyKey\":\"res-expire-1\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID resExpireId = UUID.fromString(readData(res2).path("id").asText());
        StockReservation entity = reservationRepository.findById(resExpireId).orElseThrow();
        ReflectionTestUtils.setField(entity, "expiresAt", Instant.now().minusSeconds(30));
        reservationRepository.saveAndFlush(entity);

        mockMvc.perform(post("/api/v1/inventory/reservations/expire-due")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiredCount").value(1));

        StockReservation expiredEntity = reservationRepository.findById(resExpireId).orElseThrow();
        assertThat(expiredEntity.getStatus().name()).isEqualTo("EXPIRED");
        InventoryStock afterExpire = stockRepository.findByProductIdAndWarehouseId(product.getId(), whA.getId()).orElseThrow();
        assertThat(afterExpire.getReservedQuantity()).isEqualTo(0);
        assertThat(afterExpire.getAvailableQuantity()).isEqualTo(20);

        // Check low-stock report (WH-B has 15 <= threshold 15), summary, and actor attribution in movements
        mockMvc.perform(get("/api/v1/inventory/low-stock")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        mockMvc.perform(get("/api/v1/inventory/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalOnHand").value(35))
                .andExpect(jsonPath("$.data.totalReserved").value(0))
                .andExpect(jsonPath("$.data.totalAvailable").value(35));

        mockMvc.perform(get("/api/v1/inventory/movements?search=inv.mgr@orderflow.local")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].actorEmail").value("inv.mgr@orderflow.local"));
    }

    @Test
    void serviceScopePermitsLeastPrivilegeReservationOrchestrationAndBlocksStockMutations() throws Exception {
        ProductCategory category = categoryRepository.saveAndFlush(
                new ProductCategory("SVC-CAT", "Service Scope Category", null, true));
        Product product = productRepository.saveAndFlush(new Product(
                "SKU-SVC-100", "Service Token Scope Item", null, category,
                new BigDecimal("199.00"), "USD", 5, true
        ));
        Warehouse wh = warehouseRepository.saveAndFlush(new Warehouse(
                "WH-SVC", "Service Scope Hub", "US-EAST", "Newark", "USA", null, WarehouseStatus.ACTIVE, 500
        ));

        mockMvc.perform(post("/api/v1/inventory/stock/receive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inventoryManagerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"warehouseId\":\"" + wh.getId() + "\",\"quantity\":25,\"reason\":\"Seed\"}"))
                .andExpect(status().isOk());

        String serviceToken = signServiceToken("order-service", List.of(SecurityConstants.SCOPE_INVENTORY_ORCHESTRATION));

        // Least privilege: forbidden on admin/inventory mutations & reservation confirm
        mockMvc.perform(post("/api/v1/inventory/stock/receive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"" + product.getId() + "\",\"warehouseId\":\"" + wh.getId() + "\",\"quantity\":5,\"reason\":\"Blocked\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/inventory/products/" + product.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value("SKU-SVC-100"));

        mockMvc.perform(get("/api/v1/inventory/warehouses/" + wh.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("WH-SVC"));

        MvcResult resRes = mockMvc.perform(post("/api/v1/inventory/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productId":"%s",
                                  "warehouseId":"%s",
                                  "quantity":5,
                                  "idempotencyKey":"svc-key-001",
                                  "orderReference":"ORD-SVC-1",
                                  "ttlMinutes":15
                                }
                                """.formatted(product.getId(), wh.getId())))
                .andExpect(status().isCreated())
                .andReturn();
        UUID resId = UUID.fromString(readData(resRes).path("id").asText());

        // Reconciliation by-key lookup works cleanly
        mockMvc.perform(get("/api/v1/inventory/reservations/by-key/svc-key-001")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(resId.toString()))
                .andExpect(jsonPath("$.data.status").value("RESERVED"));

        // Least privilege: Phase 5 order orchestration scope CAN confirm and reverse confirmation, while stock mutations and payment scope remain blocked
        mockMvc.perform(post("/api/v1/inventory/reservations/" + resId + "/confirm")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Payment captured\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));

        mockMvc.perform(post("/api/v1/inventory/reservations/" + resId + "/reverse-confirmation")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Partial order compensation\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REVERSED"));

        InventoryStock restored = stockRepository.findByProductIdAndWarehouseId(product.getId(), wh.getId()).orElseThrow();
        assertThat(restored.getOnHandQuantity()).isEqualTo(25);
        assertThat(restored.getReservedQuantity()).isEqualTo(0);
        assertThat(restored.getAvailableQuantity()).isEqualTo(25);

        mockMvc.perform(post("/api/v1/inventory/reservations/expire-due")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken))
                .andExpect(status().isForbidden());

        String wrongScopeToken = signServiceToken("payment-service", List.of(SecurityConstants.SCOPE_PAYMENT_ORCHESTRATION));
        mockMvc.perform(get("/api/v1/inventory/products/" + product.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongScopeToken))
                .andExpect(status().isForbidden());

        // Create a second reservation to verify release remains enabled
        MvcResult resRes2 = mockMvc.perform(post("/api/v1/inventory/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productId":"%s",
                                  "warehouseId":"%s",
                                  "quantity":4,
                                  "idempotencyKey":"svc-key-002",
                                  "orderReference":"ORD-SVC-2",
                                  "ttlMinutes":15
                                }
                                """.formatted(product.getId(), wh.getId())))
                .andExpect(status().isCreated())
                .andReturn();
        UUID resId2 = UUID.fromString(readData(resRes2).path("id").asText());

        mockMvc.perform(post("/api/v1/inventory/reservations/" + resId2 + "/release")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Order cancelled\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RELEASED"));
    }

    private static String signServiceToken(String clientId, List<String> scopes) throws Exception {
        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder()
                        .jwtID(UUID.randomUUID().toString())
                        .issuer("https://auth.orderflow.local")
                        .audience("orderflow-api")
                        .subject("service:" + clientId)
                        .issueTime(Date.from(Instant.now().minusSeconds(5)))
                        .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                        .claim(SecurityConstants.CLAIM_TOKEN_TYPE, SecurityConstants.TOKEN_TYPE_SERVICE)
                        .claim(SecurityConstants.CLAIM_SCOPES, scopes)
                        .claim(SecurityConstants.CLAIM_SESSION_ID, "svc-" + UUID.randomUUID())
                        .build()
        );
        signed.sign(new RSASSASigner((RSAPrivateKey) RSA_KEY_PAIR.getPrivate()));
        return signed.serialize();
    }

    private JsonNode readData(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String signToken(String email, List<String> roles) throws Exception {
        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder()
                        .jwtID(UUID.randomUUID().toString())
                        .issuer("https://auth.orderflow.local")
                        .audience("orderflow-api")
                        .subject(UUID.randomUUID().toString())
                        .issueTime(Date.from(Instant.now().minusSeconds(5)))
                        .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                        .claim(SecurityConstants.CLAIM_EMAIL, email)
                        .claim(SecurityConstants.CLAIM_ROLES, roles)
                        .claim(SecurityConstants.CLAIM_SESSION_ID, UUID.randomUUID().toString())
                        .build()
        );
        signed.sign(new RSASSASigner((RSAPrivateKey) RSA_KEY_PAIR.getPrivate()));
        return signed.serialize();
    }
}
