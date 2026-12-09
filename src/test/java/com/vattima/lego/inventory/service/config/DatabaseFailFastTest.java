package com.vattima.lego.inventory.service.config;

import com.zaxxer.hikari.HikariDataSource;
import io.legohunter.lego.data.builder.DataSourceBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Losing the database must fail fast and must not need a restart afterwards (HOMELAB-10).
 *
 * <p>In October 2026 the database host resolved to an address that did not answer.
 * {@code lego-data-ingress}, which had the same pool settings as this service, then took up to
 * 44 minutes per health check, piled up HTTP threads behind the pool's start-up, and stayed broken
 * after the address was fixed. Three settings in {@code spring.datasource.hikari} prevent that, and
 * these tests hold them in place:
 *
 * <ul>
 *   <li>{@code initialization-fail-timeout: -1}: the pool starts without a first connection, so
 *       callers no longer start it one after another;</li>
 *   <li>{@code connection-timeout}: the longest a caller waits for a connection;</li>
 *   <li>{@code data-source-properties.connectTimeout} and {@code socketTimeout}: MySQL Connector/J
 *       gives up on a host that does not answer, so the pool's connection-creating thread is free
 *       to connect when the database is back.</li>
 * </ul>
 *
 * <p>Every pool here is built as the application builds it: the lego-data starter's
 * {@link DataSourceBuilder} binds {@code spring.datasource.hikari} from the files a pod reads
 * ({@code application.yml}, {@code application-<env>.yml}, {@code application-kubernetes.yml}).
 *
 * <p>There is no MySQL server in a unit test. A socket that accepts a connection and never replies
 * plays a host that does not answer, against the real MySQL driver. Reconnecting when a database
 * comes back is tested in {@code lego-data-ingress}, with the same settings and the same builder.
 */
class DatabaseFailFastTest {

    private static final String RESOURCES = "src/main/resources/";
    private static final String HIKARI = "spring.datasource.hikari";

    /** A caller must have its answer in under 15 seconds. */
    private static final Duration FAIL_FAST_LIMIT = Duration.ofSeconds(15);

    private final List<AutoCloseable> toClose = new ArrayList<>();

    @AfterEach
    void closeEverything() throws Exception {
        for (int i = toClose.size() - 1; i >= 0; i--) {
            toClose.get(i).close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sandbox", "dev", "prod"})
    void everyEnvironmentBoundsItsWaitsForTheDatabase(String env) {
        HikariDataSource pool = pool(env, "jdbc:mysql://127.0.0.1:1/not-used", Map.of());

        assertThat(pool.getInitializationFailTimeout()).isEqualTo(-1);
        assertThat(pool.getConnectionTimeout()).isEqualTo(10_000);
        assertThat(pool.getValidationTimeout()).isLessThan(pool.getConnectionTimeout());
        // A caller can wait connection-timeout and then one more validation of a dead connection.
        assertThat(pool.getConnectionTimeout() + pool.getValidationTimeout()).isLessThan(FAIL_FAST_LIMIT.toMillis());
        assertThat(pool.getDataSourceProperties())
                .containsEntry("connectTimeout", "5000")
                .containsEntry("socketTimeout", "120000");
        // Hikari retires connections long before MySQL's wait_timeout (8 hours) closes them.
        assertThat(pool.getMaxLifetime()).isLessThanOrEqualTo(Duration.ofMinutes(30).toMillis());
    }

    @Test
    void callersGiveUpTogetherWhenTheDatabaseDoesNotAnswer() throws Exception {
        SilentServer silent = closeLater(new SilentServer());
        HikariDataSource pool = pool("sandbox", "jdbc:mysql://127.0.0.1:" + silent.port() + "/lego", Map.of());
        int callers = 20;
        ExecutorService executor = Executors.newFixedThreadPool(callers);
        toClose.add(executor::shutdownNow);

        long start = System.nanoTime();
        List<Future<Throwable>> results = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            results.add(executor.submit(failureOf(pool::getConnection)));
        }
        for (Future<Throwable> result : results) {
            // Before the fix each caller waited behind the one in front, so twenty callers took twenty times as long.
            assertThat(result.get(FAIL_FAST_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).isInstanceOf(SQLException.class);
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(FAIL_FAST_LIMIT);
    }

    @Test
    void anAttemptThatGetsNoReplyIsAbandonedAndTriedAgain() throws Exception {
        SilentServer silent = closeLater(new SilentServer());
        // The shipped socketTimeout is two minutes. Shortened here, through the same property, so the
        // test sees the driver give up; without a socketTimeout the first attempt never returns and
        // the pool makes no second one.
        HikariDataSource pool = pool("sandbox", "jdbc:mysql://127.0.0.1:" + silent.port() + "/lego", Map.of(
                HIKARI + ".data-source-properties.socketTimeout", "1000",
                HIKARI + ".connection-timeout", "2000",
                HIKARI + ".validation-timeout", "1000"));

        assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);

        long deadline = System.nanoTime() + FAIL_FAST_LIMIT.toNanos();
        while (silent.accepted() < 2 && System.nanoTime() < deadline) {
            assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);
        }
        assertThat(silent.accepted()).isGreaterThanOrEqualTo(2);
    }

    /** Builds the pool the way {@code LegoDataAutoConfiguration} does, from the files a pod of {@code env} reads. */
    private HikariDataSource pool(String env, String url, Map<String, Object> overrides) {
        Properties effective = new Properties();
        for (String file : new String[]{"application.yml", "application-%s.yml".formatted(env), "application-kubernetes.yml"}) {
            YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
            factory.setResources(new FileSystemResource(RESOURCES + file));
            factory.afterPropertiesSet();
            effective.putAll(factory.getObject());
        }
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new PropertiesPropertySource("pod", effective));
        environment.getPropertySources().addFirst(new MapPropertySource("test", overrides));

        Map<String, Object> databases = Map.of("test", Map.of("url", url, "username", "test", "password", "test"));
        HikariDataSource pool = (HikariDataSource) new DataSourceBuilder().dataSource("test", databases, HIKARI, environment);
        toClose.add(pool);
        return pool;
    }

    private <T extends AutoCloseable> T closeLater(T closeable) {
        toClose.add(closeable);
        return closeable;
    }

    private static Callable<Throwable> failureOf(Callable<Connection> call) {
        return () -> {
            try (Connection ignored = call.call()) {
                return null;
            } catch (Exception e) {
                return e;
            }
        };
    }

    /** Accepts connections and never sends a byte: a database host that does not answer. */
    private static final class SilentServer implements AutoCloseable {
        private final ServerSocket serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private final AtomicInteger accepted = new AtomicInteger();
        private final Thread acceptor = new Thread(this::accept, "silent-database");

        SilentServer() throws IOException {
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return serverSocket.getLocalPort();
        }

        int accepted() {
            return accepted.get();
        }

        private void accept() {
            while (!serverSocket.isClosed()) {
                try {
                    sockets.add(serverSocket.accept());
                    accepted.incrementAndGet();
                } catch (IOException closed) {
                    return;
                }
            }
        }

        @Override
        public void close() throws IOException {
            serverSocket.close();
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }
}
