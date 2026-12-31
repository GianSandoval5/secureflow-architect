package pe.secureflow;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Gauge;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class OperationsMetrics {
    record Snapshot(long pending, long processed, long retries, long duplicates) {}
    private volatile Snapshot latest;
    private final JdbcClient db;

    OperationsMetrics(MeterRegistry registry, JdbcClient db, VaultPool vault) {
        this.db = db;
        Gauge.builder("secureflow.vault.healthy", vault, v -> v.status().healthy() ? 1 : 0).register(registry);
        Gauge.builder("secureflow.vault.rotations", vault, v -> v.status().rotations()).register(registry);
        Gauge.builder("secureflow.audit.readable", this, m -> m.latest == null ? 0 : 1).register(registry);
        gauge(registry, "pending", Snapshot::pending);
        gauge(registry, "processed", Snapshot::processed);
        gauge(registry, "retried", Snapshot::retries);
        gauge(registry, "duplicates", Snapshot::duplicates);
    }

    private void gauge(MeterRegistry registry, String name, java.util.function.ToLongFunction<Snapshot> value) {
        Gauge.builder("secureflow.audit." + name, this, metrics -> {
            Snapshot snapshot = metrics.latest;
            return snapshot == null ? Double.NaN : value.applyAsLong(snapshot);
        }).register(registry);
    }

    // One aggregate per cycle, never a SQL query on a Prometheus scrape.
    @Scheduled(fixedDelay = 2000)
    void refresh() {
        try {
            latest = db.sql("""
                SELECT count(*) - count(projected_at), count(projected_at),
                       count(CASE WHEN attempts > 1 THEN 1 END), coalesce(sum(duplicates),0)
                FROM audit_event
                """).query((rs, n) -> new Snapshot(rs.getLong(1), rs.getLong(2),
                    rs.getLong(3), rs.getLong(4))).single();
        } catch (org.springframework.dao.DataAccessException unavailable) {
            latest = null;
        }
    }
}
