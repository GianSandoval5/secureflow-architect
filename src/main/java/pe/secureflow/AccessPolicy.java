package pe.secureflow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Context for actions that create, approve or consume a reconciliation grant. */
@Component
final class AccessPolicy {
    private final JdbcClient db;

    AccessPolicy(JdbcClient db) {
        this.db = db;
    }

    enum Reason { NO_POLICY, SITE_SUSPENDED, MULTIPLE_SESSIONS, DURATION_LIMIT }

    record Context(String site, int activeSessions, int maxMinutes, Reason restriction) {
        Reason evaluate(int requestedMinutes) {
            if (restriction != null) return restriction;
            return requestedMinutes > maxMinutes ? Reason.DURATION_LIMIT : null;
        }
    }

    Context current(Actor actor, int sessions) {
        return db.sql("SELECT suspended, max_minutes FROM site_policy WHERE site=?")
            .param(actor.site()).query((rs, i) -> {
                Reason restriction = null;
                if (rs.getBoolean("suspended")) restriction = Reason.SITE_SUSPENDED;
                else if (sessions != 1) restriction = Reason.MULTIPLE_SESSIONS;
                return new Context(actor.site(), sessions, rs.getInt("max_minutes"), restriction);
            }).optional().orElseGet(() -> new Context(actor.site(), sessions, 0, Reason.NO_POLICY));
    }
}
