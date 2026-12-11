package pl.skidam.automodpack_velocity;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.player.ServerLoginPluginMessageEvent;
import com.velocitypowered.api.event.player.configuration.PlayerConfigurationEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.LoginPhaseConnection;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.proxy.protocol.ProtocolUtils;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.kyori.adventure.text.Component;

// A reply only means the client joins; a client that does not join disconnects by itself, so nothing reads the reply.
final class ConfigConnect {
    static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.from(ConnectRewriter.CHANNEL);
    // AutoModpack's ServerLoginNetworkAddon.QUERY_TIMEOUT_TICKS: 12_000 ticks at 20 per second.
    private static final long REPLY_TIMEOUT_SECONDS = 12_000 / 20;
    static final byte[] PROBE = probe();

    private record Switch(ServerConnection server, byte[] connect) {}

    private final Map<InetSocketAddress, byte[]> probeAnswers = new ConcurrentHashMap<>();
    private final Map<Player, byte[]> loginAnswers = new ConcurrentHashMap<>();
    private final Map<Player, Switch> switches = new ConcurrentHashMap<>();
    private final Map<Player, CompletableFuture<Boolean>> replies = new ConcurrentHashMap<>();

    void saveLoginAnswer(Player player, byte[] answer) {
        loginAnswers.put(player, answer);
    }

    @Subscribe
    public void onPreLogin(PreLoginEvent event) {
        if (!(event.getConnection() instanceof LoginPhaseConnection login)
                || login.getProtocolVersion().lessThan(ProtocolVersion.MINECRAFT_1_20_2)) return;
        InetSocketAddress address = login.getRemoteAddress();
        probeAnswers.remove(address);
        login.sendLoginPluginMessage(CHANNEL, PROBE, answer -> {
            if (answer != null && answer.length > 0) probeAnswers.put(address, answer);
        });
    }

    @Subscribe
    public void onPostLogin(PostLoginEvent event) {
        byte[] answer = probeAnswers.remove(event.getPlayer().getRemoteAddress());
        if (answer != null) loginAnswers.putIfAbsent(event.getPlayer(), answer);
    }

    @Subscribe
    public void onBackendQuery(ServerLoginPluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) return;
        Player player = event.getConnection().getPlayer();
        byte[] answer = loginAnswers.get(player);
        // No saved answer: Velocity answers "not understood", as for a client without AutoModpack.
        if (answer == null || player.getCurrentServer().isEmpty()) return;
        if (player.getProtocolVersion().noLessThan(ProtocolVersion.MINECRAFT_1_20_2)) {
            switches.put(player, new Switch(event.getConnection(), event.getContents()));
        }
        event.setResult(ServerLoginPluginMessageEvent.ResponseResult.reply(answer));
    }

    @Subscribe
    public EventTask onConfiguration(PlayerConfigurationEvent event) {
        Player player = event.player();
        Switch pending = switches.remove(player);
        if (pending == null || pending.server() != event.server()) return null;
        CompletableFuture<Boolean> reply = new CompletableFuture<>();
        replies.put(player, reply);
        // Resumed only on a reply: Velocity sends the held configuration packet on resume, which fails for a player who left.
        CompletableFuture<Void> joins = new CompletableFuture<>();
        player.sendPluginMessage(CHANNEL, pending.connect());
        reply.completeOnTimeout(false, REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS).thenAccept(replied -> {
            replies.remove(player, reply);
            if (!player.isActive()) return;
            if (replied) joins.complete(null);
            else player.disconnect(Component.translatable("multiplayer.disconnect.slow_login"));
        });
        return EventTask.resumeWhenComplete(joins);
    }

    @Subscribe
    public void onClientReply(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier()) || !(event.getSource() instanceof Player player)) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        CompletableFuture<Boolean> reply = replies.get(player);
        if (reply != null) reply.complete(true);
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        probeAnswers.remove(player.getRemoteAddress());
        loginAnswers.remove(player);
        switches.remove(player);
        CompletableFuture<Boolean> reply = replies.remove(player);
        if (reply != null) reply.complete(false);
    }

    private static byte[] probe() {
        ByteBuf buf = Unpooled.buffer();
        ProtocolUtils.writeString(buf, "{\"probe\":true}");
        return ByteBufUtil.getBytes(buf);
    }
}
