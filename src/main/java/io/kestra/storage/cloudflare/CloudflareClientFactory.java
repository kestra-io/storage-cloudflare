package io.kestra.storage.cloudflare;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.crt.S3CrtHttpConfiguration;
import software.amazon.awssdk.services.s3.crt.S3CrtProxyConfiguration;

import java.net.Proxy;
import java.net.URI;
import java.net.URISyntaxException;

public final class CloudflareClientFactory {

    private static final Logger LOG = LoggerFactory.getLogger(CloudflareClientFactory.class);

    // R2 does not use AWS-style regions; "auto" routes to the nearest location.
    private static final Region R2_REGION = Region.of("auto");

    private CloudflareClientFactory() {}

    public static S3Client getS3Client(final CloudflareConfig config) {
        validateProxy(config);
        var proxy = config.getProxy();
        var proxyEnabled = isProxyEnabled(proxy);
        return S3Client.builder()
            .httpClientBuilder(serviceDefaults -> {
                var http = ApacheHttpClient.builder();
                if (proxyEnabled) {
                    http.proxyConfiguration(apacheProxy(proxy));
                }
                return http.build();
            })
            .endpointOverride(endpoint(config))
            .region(R2_REGION)
            .forcePathStyle(true)
            .credentialsProvider(credentials(config))
            .build();
    }

    public static S3AsyncClient getAsyncS3Client(final CloudflareConfig config) {
        validateProxy(config);
        var proxy = config.getProxy();
        var builder = S3AsyncClient.crtBuilder()
            .endpointOverride(endpoint(config))
            .region(R2_REGION)
            .forcePathStyle(true)
            .credentialsProvider(credentials(config));
        if (isProxyEnabled(proxy)) {
            builder.httpConfiguration(S3CrtHttpConfiguration.builder().proxyConfiguration(crtProxy(proxy)).build());
        }
        return builder.build();
    }

    private static boolean isProxyEnabled(final ProxyConfiguration proxy) {
        return proxy != null && proxy.getType() != Proxy.Type.DIRECT;
    }

    static void validateProxy(final CloudflareConfig config) {
        var proxy = config.getProxy();
        if (proxy == null || proxy.getType() == Proxy.Type.DIRECT) {
            return;
        }
        if (proxy.getType() == Proxy.Type.SOCKS) {
            throw new IllegalArgumentException(
                "Invalid 'proxy.type': Cloudflare R2 storage only supports an HTTP proxy. Use 'HTTP' or 'DIRECT'.");
        }
        var address = proxy.getAddress();
        if (StringUtils.isBlank(address)) {
            throw new IllegalArgumentException("Missing 'proxy.address': set the proxy host, or use 'type: DIRECT'.");
        }
        if (address.contains("://") || address.contains("/") || address.contains("@")) {
            throw new IllegalArgumentException(
                "Invalid 'proxy.address': use a bare host name or IP address without scheme or path, e.g. 'proxy.corp.local'.");
        }
        var port = proxy.getPort();
        if (port == null || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Invalid 'proxy.port': set a port between 1 and 65535.");
        }
        if (StringUtils.isNotEmpty(proxy.getUsername()) != StringUtils.isNotEmpty(proxy.getPassword())) {
            throw new IllegalArgumentException(
                "Invalid proxy credentials: 'proxy.username' and 'proxy.password' must be set together.");
        }
    }

    private static software.amazon.awssdk.http.apache.ProxyConfiguration apacheProxy(final ProxyConfiguration proxy) {
        LOG.debug("Routing Cloudflare R2 sync client through HTTP proxy {}:{}", proxy.getAddress(), proxy.getPort());
        var builder = software.amazon.awssdk.http.apache.ProxyConfiguration.builder().endpoint(proxyUri(proxy));
        if (StringUtils.isNotEmpty(proxy.getUsername())) {
            builder.username(proxy.getUsername())
                .password(proxy.getPassword())
                .preemptiveBasicAuthenticationEnabled(true);
        }
        return builder.build();
    }

    private static S3CrtProxyConfiguration crtProxy(final ProxyConfiguration proxy) {
        LOG.debug("Routing Cloudflare R2 async client through HTTP proxy {}:{}", proxy.getAddress(), proxy.getPort());
        var builder = S3CrtProxyConfiguration.builder()
            .host(proxy.getAddress())
            .port(proxy.getPort())
            .scheme("http");
        if (StringUtils.isNotEmpty(proxy.getUsername())) {
            builder.username(proxy.getUsername()).password(proxy.getPassword());
        }
        return builder.build();
    }

    // Multi-arg constructor brackets IPv6 literals, unlike URI.create("http://" + host + ":" + port).
    private static URI proxyUri(final ProxyConfiguration proxy) {
        try {
            return new URI("http", null, proxy.getAddress(), proxy.getPort(), null, null, null);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid 'proxy.address': " + proxy.getAddress(), e);
        }
    }

    private static URI endpoint(CloudflareConfig config) {
        if (config.getEndpointOverride() != null) {
            return URI.create(config.getEndpointOverride());
        }
        return URI.create("https://" + config.getAccountId() + ".r2.cloudflarestorage.com");
    }

    private static AwsCredentialsProvider credentials(final CloudflareConfig config) {
        if (StringUtils.isNotEmpty(config.getAccessKeyId()) &&
            StringUtils.isNotEmpty(config.getSecretAccessKey())) {
            return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(config.getAccessKeyId(), config.getSecretAccessKey())
            );
        }
        return DefaultCredentialsProvider.builder().build();
    }
}
