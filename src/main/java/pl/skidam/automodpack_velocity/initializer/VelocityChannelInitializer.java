package pl.skidam.automodpack_velocity.initializer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Consumer;

import com.velocitypowered.api.proxy.ProxyServer;

import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;

public final class VelocityChannelInitializer {
    private VelocityChannelInitializer() {}

    public static void inject(ProxyServer proxy, Consumer<Channel> player, Consumer<Channel> backend) {
        try {
            Object connectionManager = read(proxy, "cm");
            Wrap players = prepare(read(connectionManager, "serverChannelInitializer"), player);
            Wrap backends = prepare(read(connectionManager, "backendChannelInitializer"), backend);
            players.install();
            backends.install();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("Cannot hook into Velocity's network initializers; this Velocity build is not supported by this AutoModpack Velocity version", e);
        }
    }

    private static Wrap prepare(Object holder, Consumer<Channel> extra) throws ReflectiveOperationException {
        Field field = field(holder.getClass(), "initializer");
        if (!(field.get(holder) instanceof ChannelInitializer<?> original)) {
            throw new IllegalStateException(holder.getClass().getName() + ".initializer is not a ChannelInitializer");
        }
        if (!field.getType().isAssignableFrom(Wrapped.class)) {
            throw new IllegalStateException(holder.getClass().getName() + ".initializer cannot hold a wrapper");
        }
        return new Wrap(holder, field, new Wrapped(original, method(original.getClass(), "initChannel", Channel.class), extra));
    }

    private static Object read(Object owner, String name) throws ReflectiveOperationException {
        Object value = field(owner.getClass(), name).get(owner);
        if (value == null) throw new IllegalStateException(owner.getClass().getName() + "." + name + " is null");
        return value;
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(type.getName() + "." + name);
    }

    private static Method method(Class<?> type, String name, Class<?> argument) throws NoSuchMethodException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, argument);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private record Wrap(Object holder, Field field, Wrapped wrapper) {
        void install() throws IllegalAccessException {
            field.set(holder, wrapper);
        }
    }

    private static final class Wrapped extends ChannelInitializer<Channel> {
        private final ChannelInitializer<?> original;
        private final Method initChannel;
        private final Consumer<Channel> extra;

        Wrapped(ChannelInitializer<?> original, Method initChannel, Consumer<Channel> extra) {
            this.original = original;
            this.initChannel = initChannel;
            this.extra = extra;
        }

        @Override
        protected void initChannel(Channel channel) throws Exception {
            initChannel.invoke(original, channel);
            extra.accept(channel);
        }
    }
}
