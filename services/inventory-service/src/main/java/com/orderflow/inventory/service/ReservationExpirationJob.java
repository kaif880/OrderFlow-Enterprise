package com.orderflow.inventory.service;

import com.orderflow.common.resilience.DistributedJobLock;
import com.orderflow.inventory.config.InventoryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Periodically sweeps expired stock reservations in short-lived per-row locked transactions
 * so multiple service instances can run safely in parallel without releasing active or confirmed stock.
 */
@Component
public class ReservationExpirationJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpirationJob.class);

    private final ReservationService reservationService;
    private final InventoryProperties inventoryProperties;
    private final ObjectProvider<DistributedJobLock> jobLockProvider;

    public ReservationExpirationJob(ReservationService reservationService, InventoryProperties inventoryProperties) {
        this(reservationService, inventoryProperties, null);
    }

    @Autowired
    public ReservationExpirationJob(
            ReservationService reservationService,
            InventoryProperties inventoryProperties,
            ObjectProvider<DistributedJobLock> jobLockProvider
    ) {
        this.reservationService = reservationService;
        this.inventoryProperties = inventoryProperties;
        this.jobLockProvider = jobLockProvider;
    }

    @Scheduled(fixedDelayString = "${orderflow.inventory.reservation.expiration-interval-ms:60000}")
    public void runExpirationSweep() {
        if (!inventoryProperties.getReservation().isExpirationJobEnabled()) {
            return;
        }
        try {
            DistributedJobLock lock = jobLockProvider != null ? jobLockProvider.getIfAvailable() : null;
            if (lock != null) {
                lock.executeWithOptionalLock("inventory-expiration", Duration.ofSeconds(45),
                        reservationService::expireDueReservations);
            } else {
                reservationService.expireDueReservations();
            }
        } catch (Exception ex) {
            log.error("Reservation expiration sweep encountered an error", ex);
        }
    }
}
