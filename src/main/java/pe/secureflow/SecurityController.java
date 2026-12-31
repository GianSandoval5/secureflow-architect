package pe.secureflow;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/security")
class SecurityController {
    private final KeycloakSessions keycloak;
    private final JdbcClient db;
    private final Clock clock;

    private final VaultPool vault;

    SecurityController(KeycloakSessions keycloak, JdbcClient db, Clock clock, VaultPool vault) {
        this.vault = vault;
        this.keycloak = keycloak;
        this.db = db;
        this.clock = clock;
    }

    record Session(String id, String browser, boolean current, Instant started, Instant lastAccess) {}
    record Alert(String actor, long attempts, Instant lastAttempt) {}
    record Summary(long blocked, long successful, long closures, List<Alert> alerts) {}

    @GetMapping("/sessions")
    List<Session> sessions(@AuthenticationPrincipal Jwt jwt,
            @RequestAttribute("activeSessions") List<KeycloakSessions.Entry> entries) {
        String sid = jwt.getClaimAsString("sid");
        return entries.stream().map(s -> new Session(s.id(), s.browser(), s.id().equals(sid),
            Instant.ofEpochSecond(s.started()), Instant.ofEpochSecond(s.lastAccess()))).toList();
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
            @RequestAttribute("activeSessions") List<KeycloakSessions.Entry> entries) {
        Actor a = Actor.from(jwt);
        if (id.equals(jwt.getClaimAsString("sid"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        if (entries.stream().noneMatch(s -> s.id().equals(id))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        keycloak.terminate(jwt, id);
        db.sql("INSERT INTO audit_event(occurred_at,actor,site,action,traceparent) VALUES (?,?,?,'REMOTE_LOGOUT',?)")
            .params(Timestamp.from(clock.instant()), a.name(), a.site()).param(AuditTracing.current()).update();
    }

    @GetMapping("/credentials")
    VaultPool.Status credentials(@AuthenticationPrincipal Jwt jwt) {
        Actor.from(jwt).require("auditor");
        return vault.status();
    }

    @GetMapping("/summary")
    Summary summary(@AuthenticationPrincipal Jwt jwt) {
        Actor a = Actor.from(jwt);
        a.require("auditor");
        Instant now = clock.instant();
        var alerts = db.sql("""
            SELECT actor, count(*) AS attempts, max(occurred_at) AS latest
            FROM audit_event WHERE site=? AND action='BLOCKED'
            AND occurred_at > ? AND occurred_at <= ?
            GROUP BY actor HAVING count(*) >= 3
            ORDER BY attempts DESC, latest DESC, actor LIMIT 100
            """).params(a.site(), Timestamp.from(now.minusSeconds(300)), Timestamp.from(now))
            .query((rs, i) -> new Alert(rs.getString("actor"), rs.getLong("attempts"),
                rs.getTimestamp("latest").toInstant())).list();
        return db.sql("""
            SELECT count(CASE WHEN action='BLOCKED' THEN 1 END) AS blocked,
                   count(CASE WHEN action='ACCESSED' THEN 1 END) AS successful,
                   count(CASE WHEN action='REMOTE_LOGOUT' THEN 1 END) AS closures
            FROM audit_event WHERE site=? AND occurred_at > ? AND occurred_at <= ?
            """).params(a.site(), Timestamp.from(now.minusSeconds(86400)), Timestamp.from(now))
            .query((rs, i) -> new Summary(rs.getLong("blocked"), rs.getLong("successful"),
                rs.getLong("closures"), alerts)).single();
    }
}
