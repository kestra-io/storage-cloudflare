package io.kestra.storage.cloudflare;

import io.kestra.core.models.annotations.PluginProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.jackson.Jacksonized;

import java.net.Proxy;

@Getter
@Builder(toBuilder = true)
@Jacksonized
public class ProxyConfiguration {

    @Schema(
        title = """
            The proxy type.""",
        description = """
            `HTTP` (default) routes R2 calls through the proxy, `DIRECT` disables it. `SOCKS` is not supported."""
    )
    @PluginProperty(group = "connection")
    @Builder.Default
    private Proxy.Type type = Proxy.Type.HTTP;

    @Schema(
        title = """
            The proxy host.""",
        description = """
            A bare host name or IP address, without scheme or path, e.g. `proxy.corp.local`."""
    )
    @PluginProperty(group = "connection")
    private String address;

    @Schema(
        title = """
            The proxy port.""",
        description = """
            A value between 1 and 65535."""
    )
    @PluginProperty(group = "connection")
    private Integer port;

    @Schema(
        title = """
            The proxy username.""",
        description = """
            Used for Basic authentication. Must be set together with the password."""
    )
    @PluginProperty(group = "connection", secret = true)
    private String username;

    @Schema(
        title = """
            The proxy password.""",
        description = """
            Used for Basic authentication. Must be set together with the username."""
    )
    @PluginProperty(group = "connection", secret = true)
    private String password;
}
