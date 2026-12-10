package io.kestra.storage.cloudflare;

import io.kestra.core.storage.StorageTestSuite;
import io.kestra.core.storages.StorageObject;
import io.kestra.core.utils.IdUtils;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.GenericContainer;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.S3Error;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CloudflareStorageTest extends StorageTestSuite {

    private static GenericContainer<?> versityGw;
    private CloudflareStorage cloudflare;
    private CloudflareStorage cloudflareWithPath;

    @BeforeAll
    void startVersityGw() throws IOException {
        versityGw = VersityGw.start();
        cloudflare = storage(null);
        cloudflareWithPath = storage("kestra");
        cloudflare.createBucket();
    }

    @AfterAll
    void stopVersityGw() {
        if (cloudflare != null) {
            cloudflare.close();
        }
        if (cloudflareWithPath != null) {
            cloudflareWithPath.close();
        }
        if (versityGw != null) {
            versityGw.stop();
        }
    }

    @BeforeEach
    void useCloudflareStorage() {
        // StorageTestSuite injects the configured (local) storage into this field before each test, replace it
        storageInterface = cloudflare;
    }

    private static CloudflareStorage storage(String path) {
        var storage = CloudflareStorage.builder()
            .accountId("test")
            .accessKeyId(VersityGw.ACCESS_KEY)
            .secretAccessKey(VersityGw.SECRET_KEY)
            .bucket("kestra-unit-test")
            .endpointOverride(VersityGw.endpoint(versityGw))
            .path(path)
            .build();
        storage.init();
        return storage;
    }

    private static URI putEmpty(CloudflareStorage storage, String tenant, String uri) throws IOException {
        return storage.put(tenant, null, URI.create(uri), new StorageObject(Map.of(), InputStream.nullInputStream()));
    }

    @Test
    void shouldNotMoveSiblingSharingTheFolderName() throws IOException {
        var tenant = IdUtils.create();
        putEmpty(cloudflare, tenant, "/a/level1/1.yml");
        putEmpty(cloudflare, tenant, "/a/level12.yml");

        cloudflare.move(tenant, null, URI.create("/a/level1"), URI.create("/a/moved"));

        assertThat(
            cloudflare.allByPrefix(tenant, null, URI.create("/a/"), false),
            containsInAnyOrder(URI.create("kestra:///a/moved/1.yml"), URI.create("kestra:///a/level12.yml"))
        );
    }

    @Test
    void shouldReturnUsableUrisForNamesWithSpaces() throws IOException {
        var tenant = IdUtils.create();
        var uri = URI.create("kestra:///a/my%20file.yml");

        assertThat(putEmpty(cloudflare, tenant, "/a/my%20file.yml"), is(uri));
        assertThat(cloudflare.allByPrefix(tenant, null, URI.create("/a/"), false), contains(uri));
        assertThat(cloudflare.exists(tenant, null, uri), is(true));
    }

    @Test
    void shouldNotExposeConfiguredPathInDeletedUris() throws IOException {
        var tenant = IdUtils.create();
        putEmpty(cloudflareWithPath, tenant, "/d/1.yml");

        assertThat(
            cloudflareWithPath.deleteByPrefix(tenant, null, URI.create("/d/")),
            containsInAnyOrder(URI.create("kestra:///d"), URI.create("kestra:///d/1.yml"))
        );
    }

    @Test
    void shouldDeleteMoreThanOnePageByPrefix() throws IOException {
        var tenant = IdUtils.create();
        for (var i = 0; i < 1005; i++) {
            putEmpty(cloudflare, tenant, "/many/%d.txt".formatted(i));
        }

        // 1005 files and the folder marker
        assertThat(cloudflare.deleteByPrefix(tenant, null, URI.create("/many/")), hasSize(1006));
        assertThat(cloudflare.allByPrefix(tenant, null, URI.create("/many/"), true), is(empty()));
    }

    @Test
    void shouldFailWhenDeleteObjectsReportsPerKeyErrors() throws Exception {
        var failing = storage(null);
        try {
            var field = CloudflareStorage.class.getDeclaredField("s3Client");
            field.setAccessible(true);
            var delegate = (S3Client) field.get(failing);
            // versitygw cannot inject per-key failures, so DeleteObjects is stubbed to report one
            S3Client stub = (S3Client) java.lang.reflect.Proxy.newProxyInstance(
                S3Client.class.getClassLoader(),
                new Class<?>[]{S3Client.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("deleteObjects") && args[0] instanceof DeleteObjectsRequest) {
                        return DeleteObjectsResponse.builder()
                            .errors(S3Error.builder().key("some/key").code("AccessDenied").build())
                            .build();
                    }
                    try {
                        return method.invoke(delegate, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                }
            );
            field.set(failing, stub);

            var tenant = IdUtils.create();
            putEmpty(failing, tenant, "/a/1.yml");

            var exception = Assertions.assertThrows(IOException.class, () -> failing.deleteByPrefix(tenant, null, URI.create("/a")));
            assertThat(exception.getMessage(), allOf(containsString("1 object(s)"), containsString("AccessDenied"), containsString("some/key")));
        } finally {
            failing.close();
        }
    }
}
