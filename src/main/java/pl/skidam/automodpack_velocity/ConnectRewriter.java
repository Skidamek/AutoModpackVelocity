package pl.skidam.automodpack_velocity;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.velocitypowered.proxy.connection.MinecraftConnection;
import com.velocitypowered.proxy.connection.backend.VelocityServerConnection;
import com.velocitypowered.proxy.protocol.ProtocolUtils;
import com.velocitypowered.proxy.protocol.packet.LoginPluginMessagePacket;
import com.velocitypowered.proxy.protocol.packet.LoginPluginResponsePacket;
import com.velocitypowered.proxy.protocol.packet.ServerLoginSuccessPacket;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import pl.skidam.mcholepunch.Marker;

// After the encoder, so it sees packets both ways.
final class ConnectRewriter extends ChannelDuplexHandler {
    static final String HANDLER_NAME = "automodpack-connect-rewriter";
    static final String CHANNEL = "automodpack:connect";
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private final ProxyConfig config;
    private final Logger logger;
    private final ConfigConnect configConnect;
    private final HolepunchRoutes routes;
    private int connectQueryId = Integer.MIN_VALUE;

    ConnectRewriter(ProxyConfig config, Logger logger, ConfigConnect configConnect, HolepunchRoutes routes) {
        this.config = config;
        this.logger = logger;
        this.configConnect = configConnect;
        this.routes = routes;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (msg instanceof LoginPluginMessagePacket packet && CHANNEL.equals(packet.getChannel())) {
            connectQueryId = packet.getId();
            msg = rewritten(ctx, packet);
        } else if (msg instanceof ServerLoginSuccessPacket) {
            ctx.pipeline().remove(this);
        }
        ctx.fireChannelRead(msg);
    }

    // Any reply byte means an rc.8+ client.
    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (msg instanceof LoginPluginResponsePacket response && response.getId() == connectQueryId
                && response.isSuccess() && response.content().isReadable()) {
            if (association(ctx) instanceof VelocityServerConnection server) {
                configConnect.saveLoginAnswer(server.getPlayer(), ByteBufUtil.getBytes(response.content()));
            }
        }
        super.write(ctx, msg, promise);
    }

    private Object rewritten(ChannelHandlerContext ctx, LoginPluginMessagePacket packet) {
        String server = serverName(ctx);
        if (server == null) {
            logger.warn("Cannot tell which server sent an AutoModpack connect packet; its downloads use the fallback server");
            return packet;
        }
        String json;
        try {
            json = rewrite(ProtocolUtils.readString(packet.content().duplicate()), server, config, routes);
        } catch (RuntimeException exception) {
            logger.warn("Cannot read the AutoModpack connect packet from {}; passing it on unchanged", server, exception);
            return packet;
        }
        if (json.startsWith("!")) {
            if (WARNED.add(server)) {
                logger.warn("Server {} serves AutoModpack over {} without an advertised host, so its players look for it on the proxy and fail. "
                        + "Set advertised-host in its AutoModpack config, or use connection-mode = \"HOLEPUNCH\".", server, json.substring(1));
            }
            return packet;
        }
        ByteBuf content = ctx.alloc().buffer();
        ProtocolUtils.writeString(content, json);
        LoginPluginMessagePacket replacement = new LoginPluginMessagePacket(packet.getId(), packet.getChannel(), content);
        packet.release();
        return replacement;
    }

    // "!" + mode when the route cannot work through the proxy; the input unchanged when it has no route.
    static String rewrite(String json, String server, ProxyConfig config, HolepunchRoutes routes) {
        JsonObject connect = JsonParser.parseString(json).getAsJsonObject();
        if (!(connect.get("route") instanceof JsonObject route)) return json;
        String mode = string(route.get("mode"));
        if (!"HOLEPUNCH".equals(mode)) return !string(route.get("host")).isBlank() || mode.isEmpty() ? json : "!" + mode;
        route.remove("host");
        route.remove("port");
        routes.backendMarker(server, marker(string(route.get("marker"))));
        route.addProperty("marker", HolepunchRoutes.markerFor(server).hex());
        if (!config.advertisedHost().isEmpty()) {
            route.addProperty("host", config.advertisedHost());
            if (config.advertisedPort() > 0) route.addProperty("port", config.advertisedPort());
        }
        return connect.toString();
    }

    private static Marker marker(String hex) {
        try {
            return hex.isEmpty() ? null : Marker.fromHex(hex);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String string(JsonElement element) {
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static String serverName(ChannelHandlerContext ctx) {
        return association(ctx) instanceof VelocityServerConnection server ? server.getServerInfo().getName() : null;
    }

    private static Object association(ChannelHandlerContext ctx) {
        MinecraftConnection connection = ctx.pipeline().get(MinecraftConnection.class);
        return connection == null ? null : connection.getAssociation();
    }
}
