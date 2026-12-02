package com.orderflow.common.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * Spring Boot auto-configuration providing unified REST conventions for OrderFlow Servlet services.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(ServiceMetadataProperties.class)
public class OrderFlowWebAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CorrelationIdFilter correlationIdFilter(ServiceMetadataProperties metadata) {
        return new CorrelationIdFilter(metadata.getId());
    }

    @Bean
    @ConditionalOnMissingBean
    public ApiResponseFactory apiResponseFactory(ServiceMetadataProperties metadata) {
        return new ApiResponseFactory(metadata);
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionHandler globalExceptionHandler(ApiResponseFactory responseFactory) {
        return new GlobalExceptionHandler(responseFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    public SystemInfoController systemInfoController(
            ServiceMetadataProperties metadata,
            Environment environment,
            ServerProperties serverProperties,
            ApiResponseFactory responseFactory
    ) {
        return new SystemInfoController(metadata, environment, serverProperties, responseFactory);
    }

    @Bean
    @ConditionalOnClass(AuthenticationEntryPoint.class)
    @ConditionalOnMissingBean
    public JsonSecurityErrorHandler jsonSecurityErrorHandler(
            ObjectMapper objectMapper,
            ApiResponseFactory responseFactory
    ) {
        return new JsonSecurityErrorHandler(objectMapper, responseFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    public OpenAPI orderFlowOpenApi(ServiceMetadataProperties metadata) {
        return new OpenAPI()
                .info(new Info()
                        .title(metadata.getDisplayName() + " API")
                        .version(metadata.getVersion())
                        .description(metadata.getDescription() + " (" + metadata.getPhase() + ")")
                        .contact(new Contact().name("OrderFlow Enterprise Engineering")));
    }
}
