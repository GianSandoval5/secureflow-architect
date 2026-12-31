package pe.secureflow;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.api.trace.SpanKind;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class MonitoringTests {
    @Test void failedSnapshotMustNotLookLikeAnEmptyQueue() {
        var db = mock(JdbcClient.class);
        when(db.sql(anyString())).thenThrow(new DataAccessResourceFailureException("unavailable"));
        var vault = mock(VaultPool.class);
        when(vault.status()).thenReturn(new VaultPool.Status(false, java.time.Instant.EPOCH, 0));
        var meters = new SimpleMeterRegistry();
        try {
            var metrics = new OperationsMetrics(meters, db, vault);
            metrics.refresh();
            assertThat(meters.get("secureflow.audit.readable").gauge().value()).isZero();
            assertThat(meters.get("secureflow.audit.pending").gauge().value()).isNaN();
            assertThat(meters.get("secureflow.vault.healthy").gauge().value()).isZero();
            verify(db, times(1)).sql(anyString());
        } finally {
            meters.close();
        }
    }

    @Test void healthReturnsUnavailableWithoutDependencyDetails() {
        var health = mock(HealthEndpoint.class);
        when(health.health()).thenReturn(Health.down().withDetail("internal", "diagnostic").build());
        var response = new PublicHealth(health).health();
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).containsOnlyKeys("status").containsEntry("status", "DOWN");
    }

    @Test void malformedAndLegacyContextStartIndependentTraces() {
        var tracing = new AuditTracing("");
        try {
            for (String parent : new String[] {null, "short", "x".repeat(55)}) {
                var root = tracing.start("audit.publish", SpanKind.PRODUCER, parent);
                try (var scope = root.makeCurrent()) {
                    String context = AuditTracing.current();
                    assertThat(context).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
                    var child = tracing.start("audit.project", SpanKind.CONSUMER, context);
                    assertThat(child.getSpanContext().getTraceId()).isEqualTo(root.getSpanContext().getTraceId());
                    assertThat(child.getSpanContext().getSpanId()).isNotEqualTo(root.getSpanContext().getSpanId());
                    child.end();
                } finally {
                    root.end();
                }
                assertThat(AuditTracing.current()).isNull();
            }
        } finally {
            tracing.shutdown();
        }
    }
}
