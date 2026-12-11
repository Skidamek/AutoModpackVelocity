**AutoModpack Velocity** is a Velocity companion plugin for [AutoModpack](https://modrinth.com/project/automodpack/), enabling you to use it on your Velocity proxy network.

<p align="center">
    <a href="https://github.com/Skidamek/AutoModpackVelocity/releases"><img src="https://img.shields.io/github/downloads/skidamek/automodpackvelocity/total?logo=github&label=&style=flat&color=242629" alt="GitHub Total Downloads"></a>
    <a href="https://modrinth.com/mod/automodpackvelocity"><img src="https://img.shields.io/modrinth/dt/lCCrKinv?logo=modrinth&label=&style=flat&color=242629" alt="Modrinth Downloads"></a>
</p>

> Before installing this plugin, you should have at least basic knowledge of [AutoModpack](https://modrinth.com/project/automodpack/) itself.

## 🛠️ How does it work

AutoModpack normally expects the Minecraft server and the AutoModpack file host to be directly reachable by the client. In a Velocity network, the client connects to the proxy first, while the actual modded servers live behind it. This plugin bridges that gap by making Velocity look like the AutoModpack host and forwarding the real file traffic to the correct backend server.

There are three parts involved:

1. **Login-phase communication:** AutoModpack sends its connection details during Minecraft's login plugin message phase. Velocity does not normally forward those backend login plugin messages to the player after the proxy login has completed, so this plugin depends on [LoginPhaseProxy](https://modrinth.com/plugin/loginphaseproxy) to proxy that login-phase communication between the player and the selected backend server.
2. **AutoModpack traffic proxying:** When a backend server sends AutoModpack's `automodpack:connect` login message, AutoModpack Velocity writes a marker for that backend into the message sent to the client. The client keeps the marker and sends it with every download from this server, so the plugin knows which backend each download belongs to.
3. **Server switches:** A switch is not a new login for the client, so the client cannot answer the new backend's `automodpack:connect` itself. The plugin answers it with the byte the client sent at its first login. From Minecraft 1.20.2, the plugin then sends the backend's `automodpack:connect` to the client in the configuration phase and holds the switch until the client replies.

After that, the client downloads the modpack exactly as it would with standalone AutoModpack, but its TCP connection goes through this plugin:

1. The client connects to the address the player joined with, or to `advertised-host` if it is set.
2. The client starts a Minecraft login that carries the backend's marker in its profile id.
3. The plugin picks the backend with that marker. A client that has no marker yet, for example on its first join or when it joins with another Minecraft version, uses AutoModpack's own marker. Those downloads go to the `fallback-server`, or the forced host for the address the player used, or the first server in Velocity's try list.
4. The plugin opens a TCP connection to that backend's Minecraft port and passes the login on. It waits until the backend's AutoModpack takes over the download before it passes on anything else from the client, so a backend without AutoModpack never sees more than a login it cannot read.
5. From that point on, bytes are forwarded both ways, so metadata and modpack files still come from the backend AutoModpack server while the client only needs to reach Velocity.

AutoModpack traffic always shares the same public port as Velocity. This plugin injects an early frontend handler into Velocity's network pipeline: normal Minecraft connections continue through Velocity, while AutoModpack downloads are detected by their marker and diverted to the backend.

This plugin does not generate modpacks, decide which files belong in them, or add client-side AutoModpack features. Backend servers still run the normal AutoModpack mod and remain responsible for producing and hosting the modpack data; this plugin only makes that workflow usable through a Velocity proxy.

## ❗️Known Limitations

### One modpack per proxy address

The proxy's address is the server players trust, so the client keeps one trusted certificate for it. Backends that players switch between should share AutoModpack's certificate (copy `automodpack/credentials` from one backend to the others).

### Modpack updates are not triggered on server switches before 1.20.2

Minecraft before 1.20.2 has no configuration phase, so on a server switch the client never sees the new backend's modpack and no update check is triggered. The backend gets the answer the client gave at its first login, so a player who joined with AutoModpack gets in even when the new backend hosts another modpack. A player whose first server has no AutoModpack has no answer to reuse, so a backend that requires AutoModpack refuses them on a switch.

**Workaround 1:** Make the modded server the one players join first (the first server in the try list, or the forced host).

**Workaround 2:** Use a dedicated lobby server with AutoModpack as the entry point, hosting the same modpack as the other backend servers.

### NeoForge players are kicked with "Your connection to backend encountered a problem"

This happens behind Velocity with or without AutoModpack. NeoForge adds its own command argument types, and Velocity cannot read the command list that contains them (the proxy log shows `Argument type identifier ... unknown`). Install [Proxy Compatible Forge](https://modrinth.com/mod/proxy-compatible-forge) or [NeoVelocity](https://modrinth.com/mod/neovelocity) on the NeoForge backends.

### `MAGIC` and `HTTP` backends are not relayed

Only `HOLEPUNCH` downloads go through the proxy. Clients of a `MAGIC` or `HTTP` backend download from that backend's own `advertised-host` and `advertised-port` directly, so that address must be reachable from players' machines. The proxy logs a warning when such a backend has no `advertised-host`.

**Workaround:** Use the default `connection-mode = "HOLEPUNCH"` on the backend.

## ⚠️ Security and Trust!

> With great power comes great responsibility.

We highly recommend following [Velocity's own security guide](https://docs.papermc.io/velocity/security/) as a basis.

Since this plugin acts as a proxy itself, you should securely block direct connections to your backend servers. Downloads use the same port as the game, so no extra port needs to be open on the proxy. You should also be aware of [AutoModpack's security trade-offs](https://modrinth.com/project/automodpack/).

## 🚀 Getting Started
Installing AutoModpack Velocity is as simple as installing any other Velocity plugin.

1.  Set up your Velocity ([guide](https://docs.papermc.io/velocity/getting-started/)) and backend servers with AutoModpack 5 installed ([guide](https://moddedmc.wiki/en/project/automodpack/latest/docs/quick-start)). The default `connection-mode` works as is. The plugin runs on Velocity 3.5 and newer, Velocity 4 included.
2.  Download the AutoModpack Velocity plugin from the releases page on [GitHub](https://github.com/Skidamek/AutoModpackVelocity/releases), or [Modrinth](https://modrinth.com/project/automodpackvelocity).
3.  Download the LoginPhaseProxy dependency (1.0.0 or newer) from the releases page on [GitHub](https://github.com/caiostoduto/LoginPhaseProxy/releases), or [Modrinth](https://modrinth.com/plugin/loginphaseproxy).
4.  Place both downloaded files into the `/plugins/` folder of your proxy.
5.  Restart your proxy.

## Proxy Configuration

**File Location:** `/plugins/automodpack_velocity/proxy.toml`

These settings refer only to the **AutoModpack Velocity**, not the individual backend servers. For AutoModpack configuration on your backend servers, see [AutoModpack's documentation](https://moddedmc.wiki/en/project/automodpack/latest/docs).

### Network

| Setting                   | Default | Description                                                                                                                   |
|---------------------------|---------|-------------------------------------------------------------------------------------------------------------------------------|
| `network.advertised-host` | `""`    | Host clients download from instead of the address they joined with. Empty uses the joined address. A `HOLEPUNCH` backend's own `advertised-host` and `advertised-port` are ignored behind the proxy. |
| `network.advertised-port` | `0`     | Port for `advertised-host`. `0` uses the joined port.                                                                          |
| `network.bandwidth-limit` | `0`     | Upload speed limit for all downloads together, in Mbps (0 = unlimited).                                                       |

### Routing

| Setting                   | Default | Description                                                                                                                         |
|---------------------------|---------|-------------------------------------------------------------------------------------------------------------------------------------|
| `routing.fallback-server` | `""`    | Velocity server that gets downloads from clients that have no marker yet. Empty uses the forced host, then the first server in the try list. |

## 🙏 Acknowledgements

- [Caio Stoduto](https://github.com/caiostoduto), who dedicated his time and effort to creating this plugin!
- **Suerion**, who helped with testing and provided valuable feedback!
- All contributors who contributed to this plugin, whether by reporting issues, suggesting features, or contributing code!
