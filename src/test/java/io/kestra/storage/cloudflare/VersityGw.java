package io.kestra.storage.cloudflare;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

/** S3-compatible versitygw container shared by the storage tests; the client always signs with region "auto". */
final class VersityGw {
    static final String ACCESS_KEY = "testuser";
    static final String SECRET_KEY = "testsecret";
    static final int PORT = 7070;

    private VersityGw() {
    }

    static GenericContainer<?> start() {
        var container = new GenericContainer<>(DockerImageName.parse("versity/versitygw:v1.3.1"))
            .withEnv("ROOT_ACCESS_KEY", ACCESS_KEY)
            .withEnv("ROOT_SECRET_KEY", SECRET_KEY)
            .withEnv("VGW_REGION", "auto")
            .withEnv("VGW_DATA_DIR", "/tmp/vgw-data")
            .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint(
                "sh", "-c", "mkdir -p /tmp/vgw-data && /usr/local/bin/docker-entrypoint.sh posix /tmp/vgw-data"
            ))
            .withExposedPorts(PORT)
            .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofSeconds(30)));
        container.start();
        return container;
    }

    static String endpoint(GenericContainer<?> container) {
        return "http://" + container.getHost() + ":" + container.getMappedPort(PORT);
    }
}
