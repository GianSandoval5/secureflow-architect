package pe.secureflow;

import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuditProjection {
    private final JdbcClient db;
    private final Clock clock;

    AuditProjection(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    @Transactional
    public void apply(String site, long id) {
        // The marker and the counter commit together. Kafka may redeliver after the commit.
        int first = db.sql("""
            UPDATE audit_event SET projected_at=?
            WHERE id=? AND site=? AND projected_at IS NULL
            """).params(Timestamp.from(clock.instant()), id, site).update();
        if (first == 0) {
            db.sql("UPDATE audit_event SET duplicates=duplicates+1 WHERE id=? AND site=? AND projected_at IS NOT NULL")
                .params(id, site).update();
            return;
        }
        String action = db.sql("SELECT action FROM audit_event WHERE id=?").param(id)
            .query(String.class).single();
        int updated = db.sql("UPDATE audit_totals SET hits=hits+1 WHERE site=? AND action=?")
            .params(site, action).update();
        if (updated == 0) {
            // A concurrent first insert conflicts on (site, action). Roll back and retry the record.
            db.sql("INSERT INTO audit_totals(site,action,hits) VALUES (?,?,1)")
                .params(site, action).update();
        }
    }
}
