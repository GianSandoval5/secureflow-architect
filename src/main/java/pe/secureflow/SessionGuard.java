package pe.secureflow;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Component
class SessionGuard implements HandlerInterceptor, WebMvcConfigurer {
    private final KeycloakSessions keycloak;

    SessionGuard(KeycloakSessions keycloak) {
        this.keycloak = keycloak;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(request.getUserPrincipal() instanceof JwtAuthenticationToken principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var jwt = principal.getToken();
        Actor.from(jwt);
        var sid = jwt.getClaimAsString("sid");
        if (sid == null || sid.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var entries = keycloak.active(jwt);
        if (entries.stream().noneMatch(s -> s.id().equals(sid))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        request.setAttribute("activeSessions", entries);
        request.setAttribute("sessionCount", entries.size());
        return true;
    }
}
