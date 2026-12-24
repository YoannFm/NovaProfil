package fr.novadev.novaprofil;

import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPubSub;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Messages entre serveurs. Une panne de Redis ralentit le réseau mais ne perd aucune donnée. */
final class RedisBus implements AutoCloseable {

    private final HostAndPort address;
    private final DefaultJedisClientConfig config;
    private final String channel;
    private final String server;
    private final Logger logger;
    private final ExecutorService publisher = Executors.newSingleThreadExecutor(r -> daemon(r, "NovaProfil-RedisPub"));
    private volatile boolean closed;
    private volatile Jedis subscriber;

    RedisBus(String host, int port, String password, String channel, String server, Logger logger, BiConsumer<String, UUID> receiver) {
        this.address = new HostAndPort(host, port);
        this.config = DefaultJedisClientConfig.builder().password(password.isEmpty() ? null : password).build();
        this.channel = channel;
        this.server = server;
        this.logger = logger;
        daemon(() -> listen(receiver), "NovaProfil-RedisSub").start();
    }

    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }

    private void listen(BiConsumer<String, UUID> receiver) {
        while (!closed) {
            try (Jedis jedis = new Jedis(address, config)) {
                subscriber = jedis;
                jedis.subscribe(new JedisPubSub() {
                    @Override
                    public void onMessage(String ignored, String message) {
                        String[] parts = message.split("\\|", 3);
                        if (parts.length != 3 || parts[2].equals(server))
                            return;
                        try {
                            receiver.accept(parts[0], UUID.fromString(parts[1]));
                        } catch (RuntimeException error) {
                            logger.log(Level.WARNING, "Message Redis ignoré : " + message, error);
                        }
                    }
                }, channel);
            } catch (RuntimeException error) {
                if (closed)
                    return;
                logger.warning("Redis indisponible, nouvel essai dans 5 s : " + error.getMessage());
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }

    void publish(String type, UUID account) {
        publisher.execute(() -> {
            try (Jedis jedis = new Jedis(address, config)) {
                jedis.publish(channel, type + "|" + account + "|" + server);
            } catch (RuntimeException error) {
                logger.warning("Message Redis non envoyé : " + error.getMessage());
            }
        });
    }

    @Override
    public void close() {
        closed = true;
        publisher.shutdown();
        Jedis current = subscriber;
        if (current != null)
            current.disconnect();
    }
}
