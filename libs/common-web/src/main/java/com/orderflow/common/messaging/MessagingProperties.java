package com.orderflow.common.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "orderflow.messaging")
public class MessagingProperties {

    private boolean enabled = false;
    private boolean publisherEnabled = true;
    private String serviceName = "orderflow-service";
    private long outboxPollIntervalMs = 1500;
    private int outboxBatchSize = 25;
    private int outboxMaxAttempts = 5;
    private long outboxRetryBackoffSeconds = 5;
    private long outboxLeaseSeconds = 30;
    private long publishConfirmTimeoutMs = 5000;
    private int consumerMaxRetries = 3;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isPublisherEnabled() { return publisherEnabled; }
    public void setPublisherEnabled(boolean publisherEnabled) { this.publisherEnabled = publisherEnabled; }

    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }

    public long getOutboxPollIntervalMs() { return outboxPollIntervalMs; }
    public void setOutboxPollIntervalMs(long outboxPollIntervalMs) { this.outboxPollIntervalMs = outboxPollIntervalMs; }

    public int getOutboxBatchSize() { return outboxBatchSize; }
    public void setOutboxBatchSize(int outboxBatchSize) { this.outboxBatchSize = outboxBatchSize; }

    public int getOutboxMaxAttempts() { return outboxMaxAttempts; }
    public void setOutboxMaxAttempts(int outboxMaxAttempts) { this.outboxMaxAttempts = outboxMaxAttempts; }

    public long getOutboxRetryBackoffSeconds() { return outboxRetryBackoffSeconds; }
    public void setOutboxRetryBackoffSeconds(long outboxRetryBackoffSeconds) { this.outboxRetryBackoffSeconds = outboxRetryBackoffSeconds; }

    public long getOutboxLeaseSeconds() { return outboxLeaseSeconds; }
    public void setOutboxLeaseSeconds(long outboxLeaseSeconds) { this.outboxLeaseSeconds = outboxLeaseSeconds; }

    public long getPublishConfirmTimeoutMs() { return publishConfirmTimeoutMs; }
    public void setPublishConfirmTimeoutMs(long publishConfirmTimeoutMs) { this.publishConfirmTimeoutMs = publishConfirmTimeoutMs; }

    public int getConsumerMaxRetries() { return consumerMaxRetries; }
    public void setConsumerMaxRetries(int consumerMaxRetries) { this.consumerMaxRetries = consumerMaxRetries; }
}
