package com.orderflow.payment.domain;

public enum SimulationScenario {
    SUCCESS,
    INSUFFICIENT_FUNDS,
    DECLINED,
    TIMEOUT,
    TEMPORARY_FAILURE,
    LOST_RESPONSE,
    DUPLICATE_REQUEST
}
