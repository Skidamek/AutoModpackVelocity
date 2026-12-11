package pl.skidam.automodpack_velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import pl.skidam.mcholepunch.Marker;

class ConnectRewriterTest {
    private static final ProxyConfig PLAIN = new ProxyConfig("", 0, 0, "");
    private static final HolepunchRoutes ROUTES = new HolepunchRoutes(null, PLAIN, null, null);

    @Test
    void holepunchRoutesGetTheirServersMarker() {
        JsonObject route = route(ConnectRewriter.rewrite("{\"contract\":1,\"route\":{\"mode\":\"HOLEPUNCH\"},\"secret\":{\"secret\":\"s\"}}", "lobby", PLAIN, ROUTES));
        assertEquals(HolepunchRoutes.markerFor("lobby").hex(), route.get("marker").getAsString());
        assertFalse(route.has("host"), "no host keeps the address the player joined");
        assertEquals("3bffee6de5610acd1036", HolepunchRoutes.AUTOMODPACK.hex(), "backends claim only AutoModpack's own marker");
        assertEquals("2a5b035017a485caa0b7", HolepunchRoutes.markerFor("lobby").hex(), "clients keep this marker across plugin updates");
    }

    @Test
    void holepunchDownloadsAlwaysGoThroughTheProxy() {
        ProxyConfig direct = new ProxyConfig("dl.example.com", 25600, 0, "");
        JsonObject filled = route(ConnectRewriter.rewrite("{\"route\":{\"mode\":\"HOLEPUNCH\"}}", "a", direct, ROUTES));
        assertEquals("dl.example.com", filled.get("host").getAsString());
        assertEquals(25600, filled.get("port").getAsInt());
        JsonObject own = route(ConnectRewriter.rewrite("{\"route\":{\"mode\":\"HOLEPUNCH\",\"host\":\"b.example.com\",\"port\":1}}", "b", PLAIN, ROUTES));
        assertFalse(own.has("host"), "a HOLEPUNCH backend's own host is dropped, so its downloads go through the proxy");
        assertFalse(own.has("port"));
        assertEquals(HolepunchRoutes.markerFor("b").hex(), own.get("marker").getAsString());
    }

    @Test
    void otherModesPassOrAreFlagged() {
        String http = "{\"route\":{\"mode\":\"HTTP\",\"host\":\"cdn.example.com\"}}";
        assertEquals(http, ConnectRewriter.rewrite(http, "a", PLAIN, ROUTES));
        assertEquals("!MAGIC", ConnectRewriter.rewrite("{\"route\":{\"mode\":\"MAGIC\"}}", "a", PLAIN, ROUTES));
        String noRoute = "{\"contract\":1,\"required\":false}";
        assertEquals(noRoute, ConnectRewriter.rewrite(noRoute, "a", PLAIN, ROUTES));
    }

    @Test
    void aBackendsOwnMarkerSealsItsRelayedLogins() {
        HolepunchRoutes routes = new HolepunchRoutes(null, PLAIN, null, null);
        String own = Marker.derive("some-backend-marker").hex();
        JsonObject route = route(ConnectRewriter.rewrite("{\"route\":{\"mode\":\"HOLEPUNCH\",\"marker\":\"" + own + "\"}}", "lobby", PLAIN, routes));
        assertEquals(HolepunchRoutes.markerFor("lobby").hex(), route.get("marker").getAsString(), "the client still gets the proxy's marker");
        assertEquals(own, routes.sealFor("lobby").hex());
        ConnectRewriter.rewrite("{\"route\":{\"mode\":\"HOLEPUNCH\"}}", "lobby", PLAIN, routes);
        assertEquals(HolepunchRoutes.AUTOMODPACK, routes.sealFor("lobby"), "a backend that names no marker gets AutoModpack's again");
    }

    @Test
    void virtualHostMatchesVelocitysForcedHostKeys() {
        assertEquals("play.example.com", HolepunchRoutes.virtualHost("Play.Example.com.\0FML3\0"));
        assertEquals("play.example.com", HolepunchRoutes.virtualHost("play.example.com///1.2.3.4///123"));
    }

    private static JsonObject route(String json) {
        return JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("route");
    }
}
