package io.kestra.storage.cloudflare;

import io.kestra.core.storage.StorageTestSuite;
import io.kestra.core.storages.StorageInterface;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.GenericContainer;

import java.io.IOException;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudflareStorageTest extends StorageTestSuite {

    StorageInterface storageInterface;

    private static GenericContainer<?> versityGw;

    @BeforeAll
    void startVersityGw() throws IOException {
        versityGw = VersityGw.start();
        String endpoint = VersityGw.endpoint(versityGw);

        storageInterface = CloudflareStorage.builder()
            .accountId("test")
            .accessKeyId(VersityGw.ACCESS_KEY)
            .secretAccessKey(VersityGw.SECRET_KEY)
            .bucket("kestra-unit-test")
            .endpointOverride(endpoint)
            .path("kestra")
            .build();
        storageInterface.init();
    }

    @AfterAll
    void stopVersityGw() {
        if (versityGw != null) {
            versityGw.stop();
        }
    }

    @BeforeEach
    void createBucket() {
        try {
            ((CloudflareStorage) storageInterface).createBucket();
        } catch (IOException ignored) {
        }
    }
}
