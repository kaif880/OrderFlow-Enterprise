package com.orderflow.notification;

import com.orderflow.common.contract.CorrelationConstants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NotificationServiceApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthEndpointReportsUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void systemInfoEndpointReturnsServiceMetadata() throws Exception {
        mockMvc.perform(get("/api/v1/system/info")
                        .header(CorrelationConstants.CORRELATION_ID_HEADER, "notif-test-001"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationConstants.CORRELATION_ID_HEADER, "notif-test-001"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.serviceName").value("notification-service"))
                .andExpect(jsonPath("$.data.port").value(8085));
    }

    @Test
    void unauthenticatedBusinessPathIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/notifications/deliveries"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }
}
