package pl.skidam.automodpack_velocity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import pl.skidam.tomledit.ConfigPath;
import pl.skidam.tomledit.Document;
import pl.skidam.tomledit.ParseError;
import pl.skidam.tomledit.ParseResult;
import pl.skidam.tomledit.TableReader;
import pl.skidam.tomledit.TomlEdit;
import pl.skidam.tomledit.TomlSchema;
import pl.skidam.tomledit.TomlValue;

public record ProxyConfig(String advertisedHost, int advertisedPort, int bandwidthLimit, String fallbackServer) {
    public static final String FILE_NAME = "proxy.toml";

    private static final TomlSchema SCHEMA = TomlSchema.builder()
            .banner("AutoModpack Velocity. Backends need AutoModpack with connection-mode = \"HOLEPUNCH\" (the default); nothing else to set up.")
            .comment(ConfigPath.of("network"), "Where clients download modpacks. Downloads ride the proxy's own port and are relayed to the backend the player joined.")
            .field(ConfigPath.of("network", "advertised-host"), TomlValue.str(""),
                    "Host clients download from instead of the address they joined with, e.g. a direct address that skips a DDoS filter.\n"
                            + "Empty uses the joined address. A HOLEPUNCH backend's own advertised-host is ignored behind the proxy.")
            .field(ConfigPath.of("network", "advertised-port"), TomlValue.integer(0),
                    "Port for advertised-host. 0 uses the joined port.")
            .field(ConfigPath.of("network", "bandwidth-limit"), TomlValue.integer(0),
                    "Total download speed across all players, in Mbit/s. 0 is unlimited.")
            .comment(ConfigPath.of("routing"), "Where a download goes when the client cannot name its server yet: its first join, or a join from another Minecraft version.")
            .field(ConfigPath.of("routing", "fallback-server"), TomlValue.str(""),
                    "Velocity server name. Empty uses the forced host for the joined address, then the first server in Velocity's try list.")
            .build();

    public boolean throttled() {
        return bandwidthLimit > 0;
    }

    public static ProxyConfig load(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            Files.createDirectories(file.getParent());
            Files.write(file, SCHEMA.canonical());
        }
        byte[] bytes = Files.readAllBytes(file);
        ParseResult parsed = TomlEdit.parse(bytes);
        if (!parsed.isOk()) {
            ParseError error = parsed.error();
            throw new IOException("Invalid " + file.getFileName() + " at line " + error.line() + ":" + error.column() + ": " + error.message());
        }
        Document document = parsed.document();
        SCHEMA.ensureDefaults(document);
        byte[] completed = document.text();
        if (!Arrays.equals(bytes, completed)) Files.write(file, completed);
        TableReader network = document.reader().tableOrEmpty("network");
        TableReader routing = document.reader().tableOrEmpty("routing");
        return new ProxyConfig(
                network.string("advertised-host", "").strip(),
                network.intVal("advertised-port", 0, 0, 65535),
                network.intVal("bandwidth-limit", 0, 0, Integer.MAX_VALUE),
                routing.string("fallback-server", "").strip());
    }
}
