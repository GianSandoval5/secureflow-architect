package pe.secureflow;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@SpringBootApplication
public class SecureFlow {
    public static void main(String[] args) {
        SpringApplication.run(SecureFlow.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, IdentityConfig identity) throws Exception {
        // Only explicit bearer credentials authenticate the API. No session cookies.
        return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(c -> c.ignoringRequestMatchers("/api/**"))
            .authorizeHttpRequests(a -> a
                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                .requestMatchers("/", "/index.html", "/app.js", "/style.css", "/auth/config", "/actuator/health").permitAll()
                .requestMatchers(request -> request.getLocalPort() == 9091
                    && "/actuator/prometheus".equals(request.getRequestURI())).permitAll()
                .requestMatchers("/api/**").authenticated()
                .anyRequest().denyAll())
            .headers(h -> h.contentSecurityPolicy(p -> p.policyDirectives(
                "default-src 'self'; connect-src 'self' " + identity.origin() + "; base-uri 'none'; " +
                "frame-ancestors 'none'; object-src 'none'; form-action 'self'")))
            .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()))
            .build();
    }
}
