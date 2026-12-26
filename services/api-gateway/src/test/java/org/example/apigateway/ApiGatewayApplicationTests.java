package org.example.apigateway;

import org.example.observability.reactive.CorrelationIdReactiveWebFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class ApiGatewayApplicationTests {

    @Autowired
    private CorrelationIdReactiveWebFilter correlationIdReactiveWebFilter;

    @Test
    void contextLoads() {
        assertThat(correlationIdReactiveWebFilter).isNotNull();
    }

}
