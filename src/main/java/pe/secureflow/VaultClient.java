package pe.secureflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class VaultClient {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final URI address;
    private final Path login;
    private final ObjectMapper mapper;

    VaultClient(@Value("${secureflow.vault.address}") URI address,
                @Value("${secureflow.vault.login}") String login, ObjectMapper mapper) {
        this.address = address;
        this.login = Path.of(login);
        this.mapper = mapper;
    }

    private JsonNode send(HttpRequest.Builder request) throws IOException, InterruptedException {
        var response = http.send(request.timeout(Duration.ofSeconds(3)).build(),
            HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IOException();
        return mapper.readTree(response.body());
    }

    String password() {
        try {
            // Re-read the atomic AppRole file on every login, including after a Vault restart.
            var auth = send(HttpRequest.newBuilder(address.resolve("/v1/auth/approle/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(Files.readAllBytes(login))));
            String token = auth.at("/auth/client_token").textValue();
            if (token == null || token.isBlank()) throw new IOException();
            var data = send(HttpRequest.newBuilder(address.resolve("/v1/database/static-creds/secureflow"))
                .header("X-Vault-Token", token).GET()).path("data");
            String value = data.path("password").textValue();
            if (!VaultPool.USER.equals(data.path("username").textValue())
                || value == null || value.isBlank()) throw new IOException();
            return value;
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException rejected) {
            // Neither parser exceptions nor upstream response bodies are safe to log.
        }
        throw new IllegalStateException("Vault credential unavailable");
    }
}
