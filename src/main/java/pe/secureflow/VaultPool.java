package pe.secureflow;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "secureflow.vault.enabled", matchIfMissing = true)
@EnableScheduling
class VaultPool {
    static final String USER = "sf_runtime";
    private static final Logger log = LoggerFactory.getLogger(VaultPool.class);
    private final VaultClient vault;
    private final Clock clock;
    private final String url;
    private HikariDataSource pool;
    private volatile Status status;

    record Status(boolean healthy, Instant lastCheck, long rotations) {}

    VaultPool(VaultClient vault, Clock clock, @Value("${spring.datasource.url}") String url) {
        this.vault = vault;
        this.clock = clock;
        this.url = url;
    }

    @Bean(destroyMethod = "close")
    HikariDataSource dataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(USER);
        config.setPassword(vault.password());
        config.setConnectionTimeout(5000);
        pool = new HikariDataSource(config);
        status = new Status(true, clock.instant(), 0);
        return pool;
    }

    Status status() {
        return status;
    }

    @Scheduled(fixedDelay = 5000, initialDelay = 5000)
    void refresh() {
        Status previous = status;
        long changes = previous.rotations();
        try {
            String next = vault.password();
            if (!next.equals(pool.getPassword())) {
                // A successful independent login is required before changing the working pool.
                try (var probe = DriverManager.getConnection(url, USER, next)) {
                    if (!probe.isValid(2)) throw new SQLException();
                }
                pool.getHikariConfigMXBean().setPassword(next);
                pool.getHikariPoolMXBean().softEvictConnections();
                changes++;
                log.info("Database credential updated");
            }
            if (!previous.healthy()) log.info("Vault checks resumed");
            status = new Status(true, clock.instant(), changes);
        } catch (SQLException | RuntimeException unavailable) {
            if (previous.healthy()) log.warn("Credential refresh deferred");
            status = new Status(false, previous.lastCheck(), previous.rotations());
        }
    }
}
