package pe.secureflow;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class AuditOutbox {
    record Ticket(long id, String site, String parent) {}

    private final JdbcClient db;
    private final Clock clock;

    AuditOutbox(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    List<Ticket> ready() {
        return db.sql("""
            SELECT id,site,traceparent FROM audit_event
            WHERE projected_at IS NULL AND (next_attempt_at IS NULL OR next_attempt_at <= ?)
            ORDER BY id LIMIT 32
            """).param(Timestamp.from(clock.instant()))
            .query((rs, i) -> new Ticket(rs.getLong("id"), rs.getString("site"), rs.getString("traceparent"))).list();
    }

    // Claim a short lease in a single statement. Never hold a DB lock across Kafka I/O.
    boolean claim(long id) {
        var now = clock.instant();
        return db.sql("""
            UPDATE audit_event SET attempts=attempts+1, next_attempt_at=?
            WHERE id=? AND projected_at IS NULL AND (next_attempt_at IS NULL OR next_attempt_at <= ?)
            """).params(Timestamp.from(now.plusSeconds(10)), id, Timestamp.from(now)).update() == 1;
    }

    void published(long id) {
        var now = clock.instant();
        // A lost broker log or an uncommitted consumer transaction must be recoverable.
        db.sql("UPDATE audit_event SET published_at=?, next_attempt_at=? WHERE id=?")
            .params(Timestamp.from(now), Timestamp.from(now.plusSeconds(120)), id).update();
    }
}
