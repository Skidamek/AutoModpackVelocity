package pl.skidam.automodpack_velocity;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;

import io.netty.channel.Channel;
import io.netty.handler.traffic.GlobalTrafficShapingHandler;
import pl.skidam.mcholepunch.Marker;
import pl.skidam.mcholepunch.server.netty.NettyLoginRouter;

final class HolepunchRoutes implements NettyLoginRouter.Routes {
    // Must equal AutoModpack's NetUtils.HOLEPUNCH_MARKER: backends claim only logins sealed under it.
    static final Marker AUTOMODPACK = Marker.derive("automodpack:holepunch-marker");

    private final ProxyServer proxy;
    private final ProxyConfig config;
    private final Logger logger;
    private final GlobalTrafficShapingHandler shaper;
    private final Map<String, Marker> backendMarkers = new ConcurrentHashMap<>();

    HolepunchRoutes(ProxyServer proxy, ProxyConfig config, Logger logger, GlobalTrafficShapingHandler shaper) {
        this.proxy = proxy;
        this.config = config;
        this.logger = logger;
        this.shaper = shaper;
    }

    static Marker markerFor(String serverName) {
        return Marker.derive("automodpack-velocity:marker:" + serverName);
    }

    void backendMarker(String serverName, Marker marker) {
        if (marker == null) backendMarkers.remove(serverName);
        else backendMarkers.put(serverName, marker);
    }

    Marker sealFor(String serverName) {
        return backendMarkers.getOrDefault(serverName, AUTOMODPACK);
    }

    @Override
    public Optional<NettyLoginRouter.Target> route(NettyLoginRouter.Login login) {
        Optional<RegisteredServer> server = login.marker().equals(AUTOMODPACK) ? fallback(login.host()) : byMarker(login.marker());
        return server.map(s -> new NettyLoginRouter.Target(s.getServerInfo().getAddress(), sealFor(s.getServerInfo().getName())));
    }

    @Override
    public void relaying(Channel client, Channel server) {
        if (shaper != null) client.pipeline().addFirst("automodpack-bandwidth", shaper);
    }

    @Override
    public void failed(NettyLoginRouter.Login login, NettyLoginRouter.Target target, String reason) {
        logger.warn("Could not relay an AutoModpack download from {} to {}: {}", login.channel().remoteAddress(), target.address(), reason);
    }

    private Optional<RegisteredServer> byMarker(Marker marker) {
        return proxy.getAllServers().stream().filter(s -> markerFor(s.getServerInfo().getName()).equals(marker)).findFirst();
    }

    private Optional<RegisteredServer> fallback(String handshakeHost) {
        if (!config.fallbackServer().isEmpty()) {
            Optional<RegisteredServer> configured = proxy.getServer(config.fallbackServer());
            if (configured.isPresent()) return configured;
            logger.warn("fallback-server \"{}\" is not a Velocity server; using the try list", config.fallbackServer());
        }
        List<String> order = proxy.getConfiguration().getForcedHosts().getOrDefault(virtualHost(handshakeHost), proxy.getConfiguration().getAttemptConnectionOrder());
        for (String name : order) {
            Optional<RegisteredServer> server = proxy.getServer(name);
            if (server.isPresent()) return server;
        }
        return Optional.empty();
    }

    // Velocity's forced-host key for a handshake host: no Forge or TCPShield suffix, no trailing dot.
    static String virtualHost(String host) {
        String cleaned = host;
        int nul = cleaned.indexOf('\0');
        if (nul >= 0) cleaned = cleaned.substring(0, nul);
        int shield = cleaned.indexOf("///");
        if (shield >= 0) cleaned = cleaned.substring(0, shield);
        if (cleaned.endsWith(".")) cleaned = cleaned.substring(0, cleaned.length() - 1);
        return cleaned.toLowerCase(Locale.ROOT);
    }
}
