package pe.secureflow;

import java.util.Map;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

// Keep the existing readiness URL when Actuator moves to the internal port.
@RestController
class PublicHealth {
    private final HealthEndpoint endpoint;

    PublicHealth(HealthEndpoint endpoint) {
        this.endpoint = endpoint;
    }

    @GetMapping("/actuator/health")
    ResponseEntity<Map<String,String>> health() {
        return response(endpoint.health().getStatus());
    }

    static ResponseEntity<Map<String,String>> response(Status status) {
        return ResponseEntity.status(Status.UP.equals(status) ? 200 : 503)
            .body(Map.of("status", status.getCode()));
    }
}
