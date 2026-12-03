package com.orderflow.inventory.service;

import com.orderflow.inventory.config.InventoryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically sweeps expired stock reservations in short-lived per-row locked transactions
 * so multiple service instances can run safely in parallel without releasing active or confirmed stock.
 */
@Component
public class ReservationExpirationJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpirationJob.class);

    private final ReservationService reservationService;
    private final InventoryProperties inventoryProperties;

    public ReservationExpirationJob(ReservationService reservationService, InventoryProperties inventoryProperties) {
        this.reservationService = reservationService;
        this.inventoryProperties = inventoryProperties;
    }

    @Scheduled(fixedDelayString = "${orderflow.inventory.reservation.expiration-interval-ms:60000}")
    public void runExpirationSweep() {
        if (!inventoryProperties.getReservation().isExpirationJobEnabled()) {
            return;
        }
        try {
            reservationService.expireDueReservations();
        } catch (Exception ex) {
            log.error("Reservation expiration sweep encountered an error", ex);
        }
    }
}
