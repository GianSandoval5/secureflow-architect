package pe.secureflow;

import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

record Actor(String id, String name, String role, String site) {
    static Actor from(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        String username = jwt.getClaimAsString("preferred_username");
        String subject = jwt.getSubject();
        if (roles == null || subject == null || subject.isBlank()
                || username == null || username.isBlank() || jwt.getExpiresAt() == null
                || !"secureflow-web".equals(jwt.getClaimAsString("azp"))) {
            throw forbidden();
        }
        return new Actor(subject, username,
            oneOf(roles, Set.of("analyst", "reviewer", "auditor")),
            oneOf(roles, Set.of("piura", "lima")));
    }

    private static String oneOf(List<String> claims, Set<String> allowed) {
        var found = allowed.stream().filter(r -> claims.contains("sf-" + r)).toList();
        if (found.size() != 1) throw forbidden();
        return found.getFirst();
    }

    void require(String expected) {
        if (!role.equals(expected)) throw forbidden();
    }

    static ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
