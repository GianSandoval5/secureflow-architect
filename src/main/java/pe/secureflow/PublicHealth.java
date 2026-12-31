package pe.secureflow;

import java.util.Map;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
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
        Status status = endpoint.health().getStatus();
        return ResponseEntity.status(Status.UP.equals(status) ? 200 : 503)
            .body(Map.of("status", status.getCode()));
    }
}
