package com.orderflow.auth.service;

import com.orderflow.auth.config.AuthSecurityProperties;
import com.orderflow.common.contract.BusinessException;
import com.orderflow.common.contract.ErrorCode;
import com.orderflow.common.contract.RevocationKeys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LoginRateLimiterTest {

    @Test
    void enforcesRedisRateLimitAndClearsOnSuccess() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);

        AuthSecurityProperties props = new AuthSecurityProperties();
        props.getRateLimit().setMaxAttempts(3);
        props.getRateLimit().setWindowSeconds(60);

        LoginRateLimiter limiter = new LoginRateLimiter(provider, props);
        String key = RevocationKeys.loginRateLimitKey("10.0.0.1", "user@orderflow.local");

        when(ops.get(key)).thenReturn("2");
        assertThatCode(() -> limiter.checkAllowed("10.0.0.1", "user@orderflow.local")).doesNotThrowAnyException();

        when(ops.increment(key)).thenReturn(1L);
        limiter.recordFailure("10.0.0.1", "user@orderflow.local");
        verify(redis).expire(key, Duration.ofSeconds(60));

        when(ops.get(key)).thenReturn("3");
        assertThatThrownBy(() -> limiter.checkAllowed("10.0.0.1", "user@orderflow.local"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> org.assertj.core.api.Assertions.assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED));

        limiter.clearFailures("10.0.0.1", "user@orderflow.local");
        verify(redis).delete(key);
    }

    @Test
    void supportsExplicitFallbackLocalAndFailClosedWhenRedisIsUnavailable() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenThrow(new RuntimeException("Redis down"));
        when(ops.increment(any())).thenThrow(new RuntimeException("Redis down"));

        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);

        AuthSecurityProperties fallbackProps = new AuthSecurityProperties();
        fallbackProps.getRateLimit().setMaxAttempts(2);
        fallbackProps.getRateLimit().setRedisFailureMode(AuthSecurityProperties.RedisFailureMode.FALLBACK_LOCAL);

        LoginRateLimiter fallbackLimiter = new LoginRateLimiter(provider, fallbackProps);
        fallbackLimiter.recordFailure("127.0.0.1", "a@orderflow.local");
        fallbackLimiter.recordFailure("127.0.0.1", "a@orderflow.local");

        assertThatThrownBy(() -> fallbackLimiter.checkAllowed("127.0.0.1", "a@orderflow.local"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> org.assertj.core.api.Assertions.assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED));

        AuthSecurityProperties closedProps = new AuthSecurityProperties();
        closedProps.getRateLimit().setRedisFailureMode(AuthSecurityProperties.RedisFailureMode.FAIL_CLOSED);
        LoginRateLimiter closedLimiter = new LoginRateLimiter(provider, closedProps);

        assertThatThrownBy(() -> closedLimiter.checkAllowed("127.0.0.1", "a@orderflow.local"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> org.assertj.core.api.Assertions.assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.DOWNSTREAM_UNAVAILABLE));
    }
}
