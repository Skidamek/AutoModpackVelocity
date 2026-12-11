package pl.skidam.automodpack_velocity;

import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import org.bstats.velocity.Metrics;
import org.slf4j.Logger;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;

import io.netty.handler.traffic.GlobalTrafficShapingHandler;
import pl.skidam.automodpack_velocity.initializer.VelocityChannelInitializer;
import pl.skidam.mcholepunch.server.netty.NettyLoginRouter;

import static com.velocitypowered.proxy.network.Connections.MINECRAFT_ENCODER;

@Plugin(
        id = BuildConstants.ID,
        name = BuildConstants.NAME,
        version = BuildConstants.VERSION,
        description = BuildConstants.DESCRIPTION,
        url = "https://github.com/skidamek/AutoModpack",
        authors = {"Caio Stoduto", "Skidam"},
        dependencies = {@Dependency(id = "loginphaseproxy")})
public class AutoModpack {
    private static final int BSTATS_ID = 31550;

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDirectory;
    private final Metrics.Factory metricsFactory;
    private ScheduledExecutorService shaperExecutor;

    @Inject
    public AutoModpack(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory, Metrics.Factory metricsFactory) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.metricsFactory = metricsFactory;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) throws Exception {
        metricsFactory.make(this, BSTATS_ID);
        ProxyConfig config = ProxyConfig.load(dataDirectory.resolve(ProxyConfig.FILE_NAME));
        GlobalTrafficShapingHandler shaper = null;
        if (config.throttled()) {
            shaperExecutor = Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "AutoModpack bandwidth limit");
                thread.setDaemon(true);
                return thread;
            });
            shaper = new GlobalTrafficShapingHandler(shaperExecutor, config.bandwidthLimit() * 1024L * 1024L / 8L, 0);
            logger.info("AutoModpack downloads are limited to {} Mbit/s in total", config.bandwidthLimit());
        }
        HolepunchRoutes routes = new HolepunchRoutes(proxy, config, logger, shaper);
        ConfigConnect configConnect = new ConfigConnect();
        proxy.getChannelRegistrar().register(ConfigConnect.CHANNEL);
        proxy.getEventManager().register(this, configConnect);
        VelocityChannelInitializer.inject(proxy,
                channel -> {
                    NettyLoginRouter router = new NettyLoginRouter(routes);
                    if (channel.pipeline().get("legacy-ping-decoder") != null) {
                        channel.pipeline().addBefore("legacy-ping-decoder", NettyLoginRouter.HANDLER_NAME, router);
                    } else {
                        channel.pipeline().addFirst(NettyLoginRouter.HANDLER_NAME, router);
                    }
                },
                channel -> {
                    if (channel.pipeline().get(MINECRAFT_ENCODER) != null) {
                        channel.pipeline().addAfter(MINECRAFT_ENCODER, ConnectRewriter.HANDLER_NAME, new ConnectRewriter(config, logger, configConnect, routes));
                    }
                });
        logger.info("AutoModpack downloads are relayed through the proxy port");
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        if (shaperExecutor != null) shaperExecutor.shutdownNow();
    }
}
