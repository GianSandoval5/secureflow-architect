package pe.secureflow;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Component
class KeycloakSessions {
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Entry(String id, long started, long lastAccess, String browser, boolean current) {}

    private final RestClient account;

    KeycloakSessions(@Value("${KEYCLOAK_INTERNAL:http://localhost:8180}") String server) {
        var client = java.net.http.HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(4));
        account = RestClient.builder().requestFactory(factory)
            .baseUrl(server + "/realms/secureflow/account/sessions").build();
    }

    List<Entry> active(Jwt jwt) {
        try {
            Entry[] body = account.get().accept(MediaType.APPLICATION_JSON)
                .headers(h -> h.setBearerAuth(jwt.getTokenValue()))
                .retrieve().body(Entry[].class);
            if (body == null || Arrays.stream(body).anyMatch(e -> e == null || e.id() == null || e.id().isBlank())) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            }
            return List.of(body);
        } catch (RestClientException failure) {
            throw status(failure, false);
        }
    }

    void terminate(Jwt jwt, String id) {
        try {
            account.delete().uri("/{id}", id).accept(MediaType.APPLICATION_JSON)
                .headers(h -> h.setBearerAuth(jwt.getTokenValue()))
                .retrieve().toBodilessEntity();
        } catch (RestClientException failure) {
            throw status(failure, true);
        }
    }

    private ResponseStatusException status(RestClientException failure, boolean closing) {
        if (failure instanceof RestClientResponseException error) {
            int code = error.getStatusCode().value();
            if (code == 401) return new ResponseStatusException(HttpStatus.UNAUTHORIZED);
            if (closing && code == 404) return new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        // Never expose upstream response bodies or authorization headers.
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }
}
