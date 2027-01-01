package pe.secureflow;

import java.net.URI;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
final class IdentityConfig {
    private final String origin;

    IdentityConfig(@Value("${secureflow.identity.origin}") String origin) {
        URI uri = URI.create(origin);
        // The same value goes into CSP, the browser and the issuer. Accept one origin only.
        if (!"http://localhost:8180".equals(origin)
                && (!"https".equals(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getPort() > 65535 || uri.getPort() == 0
                    || !origin.equals("https://" + uri.getRawAuthority()))) {
            throw new IllegalArgumentException("Expected a Keycloak HTTPS origin");
        }
        this.origin = origin;
    }

    @GetMapping("/auth/config")
    Map<String, String> config() {
        return Map.of("keycloak", origin);
    }

    String origin() {
        return origin;
    }
}
