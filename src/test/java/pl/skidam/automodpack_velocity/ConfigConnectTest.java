package pl.skidam.automodpack_velocity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.player.ServerLoginPluginMessageEvent;
import com.velocitypowered.api.event.player.configuration.PlayerConfigurationEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.LoginPhaseConnection;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.proxy.protocol.ProtocolUtils;

import io.netty.buffer.Unpooled;

class ConfigConnectTest {
    private static final byte[] CONNECT = {1, 2, 3};
    private static final byte[] ANSWER = {0};

    @Test
    void theProbeIsAMinecraftStringTheClientReadsAsAProbe() {
        assertEquals("{\"probe\":true}", ProtocolUtils.readString(Unpooled.wrappedBuffer(ConfigConnect.PROBE)));
    }

    @Test
    void onlyClientsWithAConfigurationPhaseGetTheProbe() {
        assertEquals(List.of(), probed(ProtocolVersion.MINECRAFT_1_20));
        assertEquals(1, probed(ProtocolVersion.MINECRAFT_1_20_2).size());
    }

    private static List<byte[]> probed(ProtocolVersion version) {
        List<byte[]> sent = new ArrayList<>();
        LoginPhaseConnection login = (LoginPhaseConnection) Proxy.newProxyInstance(LoginPhaseConnection.class.getClassLoader(), new Class<?>[] {LoginPhaseConnection.class}, (self, method, args) -> switch (method.getName()) {
            case "getProtocolVersion" -> version;
            case "getRemoteAddress" -> new InetSocketAddress("127.0.0.1", 1);
            case "sendLoginPluginMessage" -> sent.add((byte[]) args[1]);
            default -> null;
        });
        new ConfigConnect().onPreLogin(new PreLoginEvent(login, "player", null));
        return sent;
    }

    @Test
    void aSwitchReplaysTheLoginAnswerAndHoldsConfigurationUntilTheClientReplies() {
        List<byte[]> sent = new ArrayList<>();
        AtomicReference<ServerConnection> current = new AtomicReference<>();
        Player player = player(ProtocolVersion.MINECRAFT_1_21, current, sent);
        ServerConnection lobby = server(player);
        ServerConnection target = server(player);
        ConfigConnect connect = new ConfigConnect();

        ServerLoginPluginMessageEvent first = query(lobby);
        connect.onBackendQuery(first);
        assertFalse(first.getResult().isAllowed(), "the first login's query goes to the client");

        connect.saveLoginAnswer(player, ANSWER);
        current.set(lobby);
        ServerLoginPluginMessageEvent onSwitch = query(target);
        connect.onBackendQuery(onSwitch);
        assertArrayEquals(ANSWER, onSwitch.getResult().getResponse(), "the switch gets the login answer byte for byte");

        EventTask held = connect.onConfiguration(new PlayerConfigurationEvent(player, target));
        assertArrayEquals(CONNECT, sent.getFirst(), "the client gets the new backend's connect");
        AtomicReference<Boolean> resumed = new AtomicReference<>(false);
        held.execute(continuation(resumed));
        assertFalse(resumed.get());
        connect.onClientReply(new PluginMessageEvent(player, lobby, ConfigConnect.CHANNEL, ANSWER));
        assertTrue(resumed.get(), "any reply releases the configuration phase");
    }

    @Test
    void beforeOneTwentyTwoASwitchOnlyReplaysTheAnswer() {
        AtomicReference<ServerConnection> current = new AtomicReference<>();
        Player player = player(ProtocolVersion.MINECRAFT_1_20, current, new ArrayList<>());
        ServerConnection target = server(player);
        ConfigConnect connect = new ConfigConnect();
        connect.saveLoginAnswer(player, ANSWER);
        current.set(server(player));
        ServerLoginPluginMessageEvent onSwitch = query(target);
        connect.onBackendQuery(onSwitch);
        assertArrayEquals(ANSWER, onSwitch.getResult().getResponse());
        assertNull(connect.onConfiguration(new PlayerConfigurationEvent(player, target)));
    }

    private static ServerLoginPluginMessageEvent query(ServerConnection server) {
        return new ServerLoginPluginMessageEvent(server, ConfigConnect.CHANNEL, CONNECT, 1);
    }

    private static com.velocitypowered.api.event.Continuation continuation(AtomicReference<Boolean> resumed) {
        return new com.velocitypowered.api.event.Continuation() {
            @Override
            public void resume() {
                resumed.set(true);
            }

            @Override
            public void resumeWithException(Throwable exception) {
                throw new AssertionError(exception);
            }
        };
    }

    private static Player player(ProtocolVersion version, AtomicReference<ServerConnection> current, List<byte[]> sent) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class}, (self, method, args) -> switch (method.getName()) {
            case "getProtocolVersion" -> version;
            case "getCurrentServer" -> Optional.ofNullable(current.get());
            case "isActive" -> true;
            case "sendPluginMessage" -> sent.add((byte[]) args[1]);
            case "hashCode" -> System.identityHashCode(self);
            case "equals" -> self == args[0];
            default -> null;
        });
    }

    private static ServerConnection server(Player player) {
        return (ServerConnection) Proxy.newProxyInstance(ServerConnection.class.getClassLoader(), new Class<?>[] {ServerConnection.class}, (self, method, args) -> switch (method.getName()) {
            case "getPlayer" -> player;
            case "hashCode" -> System.identityHashCode(self);
            case "equals" -> self == args[0];
            default -> null;
        });
    }
}
