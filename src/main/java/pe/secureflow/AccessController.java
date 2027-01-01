package pe.secureflow;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class AccessController {
    private final JdbcClient db;
    private final Clock clock;

    private final AccessPolicy policy;

    AccessController(JdbcClient db, Clock clock, AccessPolicy policy) {
        this.policy = policy;
        this.db = db;
        this.clock = clock;
    }

    record RequestForm(@NotBlank @Size(min = 8, max = 160) String purpose, int minutes) {}
    record RequestView(long id, String owner, String purpose, String state,
                       int minutes, Instant created, Instant expires) {}
    record Event(long id, Instant time, String actor, String action, Long requestId, String policyReason) {}
    enum Decision { APPROVE, DENY, REVOKE }

    private static final class PolicyDenied extends RuntimeException {
        PolicyDenied(AccessPolicy.Reason reason) {
            super(reason.name());
        }
    }

    @ExceptionHandler(PolicyDenied.class)
    ResponseEntity<Map<String, String>> denied(PolicyDenied error) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).header("X-Policy-Reason", error.getMessage())
            .body(Map.of("reason", error.getMessage()));
    }

    @GetMapping("/security/policy")
    AccessPolicy.Context context(@AuthenticationPrincipal Jwt token, @RequestAttribute int sessionCount) {
        return policy.current(Actor.from(token), sessionCount);
    }

    // Called before any state change. Only the denial event commits on a policy refusal.
    private void enforce(Actor actor, int sessions, int minutes, String event, Long id) {
        var reason = policy.current(actor, sessions).evaluate(minutes);
        if (reason != null) {
            recordEvent(actor, event, id, reason.name());
            throw new PolicyDenied(reason);
        }
    }

    @GetMapping("/me")
    Map<String, String> me(@AuthenticationPrincipal Jwt token) {
        Actor a = Actor.from(token);
        return Map.of("name", a.name(), "site", a.site(), "role", a.role());
    }

    @GetMapping("/requests")
    List<RequestView> requests(@AuthenticationPrincipal Jwt token) {
        Actor a = Actor.from(token);
        var query = db.sql("""
            SELECT * FROM access_request WHERE site = ? AND (owner_id = ? OR ?)
            ORDER BY id DESC LIMIT 100
            """).params(a.site(), a.id(), !a.role().equals("analyst"));
        return query.query(this::view).list();
    }

    private RequestView view(ResultSet rs, int row) throws SQLException {
        var deadline = rs.getTimestamp("expires_at");
        var state = rs.getString("state");
        if ("APPROVED".equals(state) && !deadline.toInstant().isAfter(clock.instant())) {
            state = "EXPIRED";
        }
        return new RequestView(rs.getLong("id"), rs.getString("owner_name"),
            rs.getString("purpose"), state, rs.getInt("minutes"),
            rs.getTimestamp("created_at").toInstant(), deadline == null ? null : deadline.toInstant());
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional(noRollbackFor = PolicyDenied.class)
    Map<String, Long> create(@AuthenticationPrincipal Jwt token, @RequestAttribute int sessionCount,
                             @Valid @RequestBody RequestForm form) {
        Actor a = Actor.from(token);
        a.require("analyst");
        if (!Set.of(15, 30, 60).contains(form.minutes()) || form.purpose().strip().length() < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        enforce(a, sessionCount, form.minutes(), "REQUEST_BLOCKED", null);
        var now = Timestamp.from(clock.instant());
        // A unique slot prevents concurrent open grants for the same subject.
        db.sql("UPDATE access_request SET open_owner = NULL WHERE open_owner = ? AND expires_at <= ?")
            .params(a.id(), now).update();
        try {
            db.sql("""
                INSERT INTO access_request(owner_id, owner_name, site, purpose, minutes, state, created_at, open_owner)
                VALUES (?,?,?,?,?,'PENDING',?,?)
                """).params(a.id(), a.name(), a.site(), form.purpose().strip(), form.minutes(), now, a.id()).update();
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        long id = db.sql("SELECT id FROM access_request WHERE open_owner = ?")
            .param(a.id()).query(Long.class).single();
        recordEvent(a, "REQUESTED", id);
        return Map.of("id", id);
    }

    @PostMapping("/requests/{id}/{decision}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional(noRollbackFor = PolicyDenied.class)
    void decide(@AuthenticationPrincipal Jwt token, @RequestAttribute int sessionCount,
                @PathVariable long id, @PathVariable Decision decision) {
        Actor a = Actor.from(token);
        a.require("reviewer");
        var row = db.sql("""
            SELECT * FROM access_request WHERE id = ? AND site = ? AND owner_id <> ? FOR UPDATE
            """).params(id, a.site(), a.id()).query(this::view).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String required = decision == Decision.REVOKE ? "APPROVED" : "PENDING";
        if (!required.equals(row.state())) throw new ResponseStatusException(HttpStatus.CONFLICT);

        String next = switch (decision) {
            case APPROVE -> "APPROVED";
            case DENY -> "DENIED";
            case REVOKE -> "REVOKED";
        };
        if (decision == Decision.APPROVE) {
            enforce(a, sessionCount, row.minutes(), "APPROVAL_BLOCKED", id);
            Timestamp end = Timestamp.from(clock.instant().plusSeconds(60L * row.minutes()));
            db.sql("UPDATE access_request SET state=?, expires_at=? WHERE id=?")
                .params(next, end, id).update();
        } else {
            db.sql("UPDATE access_request SET state=?, open_owner=NULL WHERE id=?")
                .params(next, id).update();
        }
        recordEvent(a, next, id);
    }

    @GetMapping("/reconciliation")
    @Transactional(noRollbackFor = {ResponseStatusException.class, PolicyDenied.class})
    Map<String, Object> reconciliation(@AuthenticationPrincipal Jwt token, @RequestAttribute int sessionCount) {
        Actor a = Actor.from(token);
        a.require("analyst");
        var grant = db.sql("""
            SELECT * FROM access_request WHERE open_owner=? AND site=? AND state='APPROVED'
            FOR UPDATE
            """).params(a.id(), a.site()).query(this::view).optional();
        if (grant.isEmpty() || !"APPROVED".equals(grant.get().state())) {
            recordEvent(a, "BLOCKED", null);
            throw Actor.forbidden();
        }
        var approved = grant.get();
        enforce(a, sessionCount, approved.minutes(), "BLOCKED", approved.id());
        recordEvent(a, "ACCESSED", approved.id());
        // Synthetic resource for the authorization demo.
        return Map.of("batch", "SF-2048", "matches", 142, "differences", 3);
    }

    @GetMapping("/audit")
    List<Event> events(@AuthenticationPrincipal Jwt token) {
        Actor a = Actor.from(token);
        a.require("auditor");
        return db.sql("SELECT * FROM audit_event WHERE site=? ORDER BY id DESC LIMIT 100")
            .param(a.site()).query((rs, i) -> new Event(rs.getLong("id"),
                rs.getTimestamp("occurred_at").toInstant(), rs.getString("actor"),
                rs.getString("action"), rs.getObject("request_id", Long.class), rs.getString("policy_reason"))).list();
    }

    private void recordEvent(Actor a, String action, Long id) {
        recordEvent(a, action, id, null);
    }

    private void recordEvent(Actor a, String action, Long id, String reason) {
        db.sql("""
            INSERT INTO audit_event(occurred_at,actor,site,action,request_id,traceparent,policy_reason)
            VALUES (?,?,?,?,?,?,?)
            """)
            .param(Timestamp.from(clock.instant())).param(a.name()).param(a.site()).param(action)
            .param(id).param(AuditTracing.current()).param(reason).update();
    }
}
