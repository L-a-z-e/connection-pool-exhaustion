package com.connectionpoolexhaustion;

import com.connectionpoolexhaustion.config.TestContainerConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "management.endpoints.web.exposure.include=*",
                "management.prometheus.metrics.export.enabled=true"
        }
)
@ActiveProfiles("test")
@Import(TestContainerConfig.class)
class Phase1MetricsTest {

    @Autowired
    TestRestTemplate restTemplate;

    @Test
    @DisplayName("Prometheus 메트릭에 HikariCP active/idle/pending 노출")
    void hikariMetricsExposed() {
        ResponseEntity<String> response = restTemplate.getForEntity("/actuator/prometheus", String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody())
                .contains("hikaricp_connections_active")
                .contains("hikaricp_connections_idle")
                .contains("hikaricp_connections_pending");
    }

    @Test
    @DisplayName("Prometheus 메트릭에 HikariCP timeout/acquire 노출")
    void hikariTimeoutMetricsExposed() {
        ResponseEntity<String> response = restTemplate.getForEntity("/actuator/prometheus", String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody())
                .contains("hikaricp_connections_timeout_total")
                .contains("hikaricp_connections_acquire");
    }
}
