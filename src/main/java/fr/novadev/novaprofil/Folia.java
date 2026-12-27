package fr.novadev.novaprofil;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.InvocationTargetException;
import java.util.function.Consumer;

/** Tâches de Folia, par réflexion : ce jar est compilé contre Spigot. N'appeler que si {@link #ACTIVE}. */
final class Folia {

    static final boolean ACTIVE = exists("io.papermc.paper.threadedregions.RegionizedServer");
    private static final String SCHEDULER = "io.papermc.paper.threadedregions.scheduler.";

    private Folia() {
    }

    private static boolean exists(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (ClassNotFoundException absent) {
            return false;
        }
    }

    /** Sur le thread global : console, commandes, données sans joueur. */
    static void global(Plugin plugin, Runnable task) {
        call(SCHEDULER + "GlobalRegionScheduler", "run", global(), new Class<?>[]{Plugin.class, Consumer.class},
                plugin, (Consumer<Object>) scheduled -> task.run());
    }

    static void timer(Plugin plugin, Runnable task, long ticks) {
        call(SCHEDULER + "GlobalRegionScheduler", "runAtFixedRate", global(),
                new Class<?>[]{Plugin.class, Consumer.class, long.class, long.class},
                plugin, (Consumer<Object>) scheduled -> task.run(), ticks, ticks);
    }

    /** Sur le thread qui possède le joueur. S'il est parti, la tâche est quand même faite, sur le thread global. */
    static void player(Plugin plugin, Player player, Runnable task) {
        Object scheduler = call(Entity.class.getName(), "getScheduler", player, new Class<?>[0]);
        Object scheduled = call(SCHEDULER + "EntityScheduler", "run", scheduler,
                new Class<?>[]{Plugin.class, Consumer.class, Runnable.class},
                plugin, (Consumer<Object>) ignored -> task.run(), (Runnable) () -> global(plugin, task));
        if (scheduled == null)
            global(plugin, task);
    }

    static void teleport(Player player, Location to) {
        call(Entity.class.getName(), "teleportAsync", player, new Class<?>[]{Location.class}, to);
    }

    private static Object global() {
        return call(Bukkit.class.getName(), "getGlobalRegionScheduler", null, new Class<?>[0]);
    }

    private static Object call(String type, String method, Object target, Class<?>[] types, Object... args) {
        try {
            return Class.forName(type).getMethod(method, types).invoke(target, args);
        } catch (InvocationTargetException error) {
            throw new IllegalStateException("Folia : " + method, error.getCause());
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Folia : " + method, error);
        }
    }
}
