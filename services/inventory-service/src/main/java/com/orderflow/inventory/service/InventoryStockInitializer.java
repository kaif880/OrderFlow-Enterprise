package com.orderflow.inventory.service;

import com.orderflow.inventory.domain.InventoryStock;
import com.orderflow.inventory.repository.InventoryStockRepository;
import com.orderflow.inventory.repository.ProductRepository;
import com.orderflow.inventory.repository.WarehouseRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Ensures an {@link InventoryStock} row exists inside an isolated transaction so concurrent
 * initial receives or transfers into an empty (product, warehouse) slot never poison the caller session.
 */
@Service
public class InventoryStockInitializer {

    private final InventoryStockRepository stockRepository;
    private final ProductRepository productRepository;
    private final WarehouseRepository warehouseRepository;

    public InventoryStockInitializer(
            InventoryStockRepository stockRepository,
            ProductRepository productRepository,
            WarehouseRepository warehouseRepository
    ) {
        this.stockRepository = stockRepository;
        this.productRepository = productRepository;
        this.warehouseRepository = warehouseRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensureRowExists(UUID productId, UUID warehouseId) {
        if (stockRepository.findByProductIdAndWarehouseId(productId, warehouseId).isPresent()) {
            return;
        }
        try {
            stockRepository.saveAndFlush(new InventoryStock(
                    productRepository.getReferenceById(productId),
                    warehouseRepository.getReferenceById(warehouseId)
            ));
        } catch (DataIntegrityViolationException ignored) {
            // Concurrent initializer won the insert; caller proceeds to acquire row lock via FOR UPDATE
        }
    }
}
