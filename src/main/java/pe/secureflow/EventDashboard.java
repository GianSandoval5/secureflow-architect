package pe.secureflow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class EventDashboard {
    record Status(long total, long processed, long retried, long duplicates) {}
    record Counter(String action, long hits) {}
    record Report(Status status, List<Counter> counters, String source) {}

    private final JdbcClient db;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    EventDashboard(JdbcClient db, StringRedisTemplate redis, ObjectMapper json) {
        this.db = db;
        this.redis = redis;
        this.json = json;
    }

    @GetMapping("/api/security/events")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(@AuthenticationPrincipal Jwt jwt) {
        Actor user = Actor.from(jwt);
        user.require("auditor");
        var status = db.sql("""
            SELECT count(*) AS total, count(projected_at) AS processed,
                   count(CASE WHEN attempts > 1 THEN 1 END) AS retried,
                   coalesce(sum(duplicates),0) AS duplicates
            FROM audit_event WHERE site=?
            """).param(user.site()).query((rs, n) -> new Status(rs.getLong("total"),
                rs.getLong("processed"), rs.getLong("retried"), rs.getLong("duplicates"))).single();

        // The monotonically increasing processed count versions this site's immutable snapshot.
        String key = "secureflow:v1:totals:" + user.site() + ":" + status.processed();
        boolean available = true;
        try {
            String value = redis.opsForValue().get(key);
            if (value != null) {
                Counter[] cached = json.readValue(value, Counter[].class);
                if (valid(cached, status.processed())) return new Report(status, List.of(cached), "REDIS");
            }
        } catch (DataAccessException offline) {
            available = false;
        } catch (JsonProcessingException corrupt) {
            // Rebuild from the durable projection below.
        }
        List<Counter> rows = db.sql("SELECT action,hits FROM audit_totals WHERE site=? ORDER BY hits DESC,action")
            .param(user.site()).query((rs, i) -> new Counter(rs.getString(1), rs.getLong(2))).list();
        if (available) {
            try {
                redis.opsForValue().set(key, json.writeValueAsString(rows), Duration.ofSeconds(60));
            } catch (DataAccessException | JsonProcessingException ignored) {
                available = false;
            }
        }
        return new Report(status, rows, available ? "POSTGRES" : "FALLBACK");
    }

    private boolean valid(Counter[] rows, long expected) {
        if (rows == null) return false;
        long remaining = expected;
        for (var row : rows) {
            if (row == null || row.action() == null || row.hits() < 1 || row.hits() > remaining) return false;
            remaining -= row.hits();
        }
        return remaining == 0;
    }
}
