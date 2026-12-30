package fr.novadev.novaprofil;

import fr.novadev.novaprofil.Session.State;
import fr.novadev.novaprofil.api.Profile;
import fr.novadev.novaprofil.api.ProfileAPI;
import fr.novadev.novaprofil.api.ProfileDataHandler;
import fr.novadev.novaprofil.api.ProfileEvent;
import fr.novadev.novaprofil.api.ProfileModeEvent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;

/**
 * Cycle de vie des profils. Le joueur est touché sur son thread (le thread principal, sauf sous Folia), la base sur le thread {@link #db}.
 * Règle anti-duplication : l'ancien profil est écrit et le nouveau sélectionné dans la même transaction,
 * avant de toucher à l'inventaire, et rien n'est sauvegardé tant que le joueur n'est pas READY.
 */
class SessionManager implements ProfileAPI {

    private interface DbWork {
        void run() throws SQLException;
    }

    private static final String LOCATION = "location";
    private static final int RETRY_SECONDS = 3;
    private static final int PRELOAD_SECONDS = 3;

    private final Plugin plugin;
    private final Storage storage;
    private final String server;
    private final ScheduledExecutorService db = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "NovaProfil-DB"));
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, Account> accounts = new ConcurrentHashMap<>();
    private final Map<UUID, Profile> profiles = new ConcurrentHashMap<>();
    private final List<ProfileDataHandler> handlers = new ArrayList<>();
    private final List<Function<Profile, List<String>>> loreProviders = new CopyOnWriteArrayList<>();
    private volatile FileConfiguration config;
    private volatile RedisBus bus;
    private volatile Modes modes;
    /** Prévient LuckPerms que le mode d'un joueur a changé. */
    private Consumer<Player> contextUpdater = player -> {
    };

    SessionManager(Plugin plugin, FileConfiguration config, Storage storage, String server) {
        this.plugin = plugin;
        this.config = config;
        this.storage = storage;
        this.server = server;
        this.modes = new Modes(new YamlConfiguration(), plugin.getLogger());
    }

    void start() throws SQLException {
        storage.init();
        storage.read(null).values().forEach(this::cache);
    }

    void setConfig(FileConfiguration config) {
        this.config = config;
    }

    FileConfiguration config() {
        return config;
    }

    void setModes(Modes modes) {
        this.modes = modes;
        for (Session session : sessions.values())
            onPlayer(session.player, () -> {
                if (session.state == State.READY)
                    refreshMode(session);
            });
    }

    Modes modes() {
        return modes;
    }

    void setContextUpdater(Consumer<Player> contextUpdater) {
        this.contextUpdater = contextUpdater;
    }

    void setBus(RedisBus bus) {
        this.bus = bus;
    }

    // ---------------------------------------------------------------- connexion

    /**
     * Relit le compte avant la connexion : le joueur a pu changer de profil sur un autre serveur, et d'autres plugins
     * demandent son profil dès son arrivée. Attend la réponse, donc jamais sur le thread principal.
     */
    void preload(UUID accountId) {
        CountDownLatch done = new CountDownLatch(1);
        reread(accountId, done::countDown);
        try {
            // Trop long : il se connecte quand même, open() relira le compte.
            done.await(PRELOAD_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    void join(Player player) {
        Session session = new Session(player);
        sessions.put(player.getUniqueId(), session);
        send(player, "loading");
        UUID id = player.getUniqueId();
        String name = player.getName();
        boolean legacy = player.hasPlayedBefore();
        db.execute(() -> open(session, id, name, legacy));
    }

    private void open(Session session, UUID id, String name, boolean legacy) {
        if (!isCurrent(session) || session.account != null)
            return;
        Account account = null;
        try {
            account = storage.open(id, name, legacy);
        } catch (SQLException error) {
            plugin.getLogger().log(Level.SEVERE, "Lecture du compte " + id + " impossible, nouvel essai", error);
        }
        if (account == null) {
            // Encore verrouillé par le serveur précédent, ou base indisponible.
            later(() -> open(session, id, name, legacy), 1);
            return;
        }
        Account opened = account;
        session.account = opened;
        main(session.player, () -> opened(session, opened));
    }

    private void opened(Session session, Account account) {
        if (!isCurrent(session))
            return;
        cacheAndNotify(account);
        Profile selected = account.active == null ? null : account.find(account.active);
        if (account.profiles.isEmpty() && account.legacy && config.getBoolean("profiles.migrate-existing-players", true)) {
            create(session, randomName(account), account.id, "MIGRATION", modes.defaultId());
        } else if (selected != null && selected.isUsable() && !isOverflow(session, selected)) {
            activate(session, selected);
        } else {
            waitForChoice(session);
        }
    }

    private void waitForChoice(Session session) {
        session.state = State.WAITING;
        send(session.player, "must-choose");
        Menus.openMain(this, session);
    }

    void quit(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null)
            return;
        Map<UUID, Map<String, String>> snapshots = null;
        if (session.state == State.READY || session.saveOnQuit) {
            Profile profile = profile(session);
            fire(ProfileEvent.Type.UNLOAD, profile);
            try {
                player.closeInventory();
                snapshots = Collections.singletonMap(profile.getId(), capture(player, false));
            } catch (Exception error) {
                failure("SAVE_ERROR", session, "Sauvegarde impossible à la déconnexion", error);
            }
        }
        sessions.remove(player.getUniqueId(), session);
        UUID account = player.getUniqueId();
        Map<UUID, Map<String, String>> saved = snapshots;
        db.execute(() -> {
            if (saved != null)
                saveOrDump(account, saved);
            attempt("Déverrouillage de " + account, () -> storage.release(account));
            publish("unlock", account);
        });
    }

    // ---------------------------------------------------------------- changement de profil

    /** Demande d'un joueur : vérifie tout, puis change. */
    void select(Session session, UUID profileId) {
        Player player = session.player;
        if (session.state != State.READY && session.state != State.WAITING)
            return;
        Profile target = session.account.find(profileId);
        if (target == null || !target.isUsable() || isOverflow(session, target) || target.getId().equals(session.account.active))
            return;
        if (session.state == State.READY && !maySwitch(session))
            return;
        if (player.isDead()) {
            send(player, "dead");
            return;
        }
        activate(session, target);
    }

    private boolean maySwitch(Session session) {
        long now = System.currentTimeMillis();
        long combat = remaining(session.lastCombat, config.getLong("profiles.combat-seconds"), now);
        long cooldown = remaining(session.lastSwitch, config.getLong("profiles.switch-cooldown-seconds"), now);
        if (combat > 0)
            send(session.player, "combat", "{seconds}", String.valueOf(combat));
        else if (cooldown > 0)
            send(session.player, "cooldown", "{seconds}", String.valueOf(cooldown));
        return combat <= 0 && cooldown <= 0;
    }

    private static long remaining(long since, long seconds, long now) {
        return (since + seconds * 1000 - now + 999) / 1000;
    }

    /** Chemin unique pour la connexion, la première création et le changement. */
    private void activate(Session session, Profile target) {
        Player player = session.player;
        Account account = session.account;
        boolean wasReady = session.state == State.READY;
        Profile old = wasReady ? profile(session) : null;
        // Tout premier profil du compte : il garde ce que le joueur possède déjà.
        boolean adopt = account.live == null;
        boolean swapExternal = !adopt && !account.live.equals(target.getId());
        boolean switched = !target.getId().equals(account.active);

        if (old != null)
            fire(ProfileEvent.Type.UNLOAD, old);
        session.state = State.BUSY;
        Map<UUID, Map<String, String>> snapshots = new HashMap<>();
        try {
            player.closeInventory();
            player.leaveVehicle();
            if (old != null)
                snapshots.computeIfAbsent(old.getId(), k -> new HashMap<>()).putAll(capture(player, false));
            if (swapExternal)
                snapshots.computeIfAbsent(account.live, k -> new HashMap<>()).putAll(capture(player, true));
            if (adopt) {
                Map<String, String> data = snapshots.computeIfAbsent(target.getId(), k -> new HashMap<>());
                data.putAll(capture(player, false));
                data.putAll(capture(player, true));
                data.remove(LOCATION);
            }
        } catch (Exception error) {
            failure("SAVE_ERROR", session, "Lecture des données du joueur impossible, changement annulé", error);
            if (wasReady) {
                session.state = State.READY;
                fire(ProfileEvent.Type.LOAD, old);
                send(player, "error");
            } else {
                block(session);
            }
            return;
        }

        retry(session, snapshots, () -> {
            Map<String, String> data = storage.activate(account.id, target.getId(), snapshots, player.getName());
            main(player, () -> load(session, target, data, adopt, swapExternal, switched, false));
        });
    }

    private void load(Session session, Profile target, Map<String, String> data, boolean adopt, boolean swapExternal, boolean switched,
                      boolean respawning) {
        // Parti entre-temps : la base est déjà cohérente, la prochaine connexion chargera le nouveau profil.
        if (!isCurrent(session)) {
            session.account.active = target.getId();
            return;
        }
        Player player = session.player;
        Account account = session.account;
        try {
            if (player.isDead()) {
                if (!respawning)
                    player.spigot().respawn();
                // Folia le fait réapparaître plus tard ; le charger avant remplirait un joueur mort.
                if (player.isDead()) {
                    main(player, () -> load(session, target, data, adopt, swapExternal, switched, true));
                    return;
                }
            }
            if (!adopt)
                for (ProfileDataHandler handler : handlers)
                    if (!handler.external() || swapExternal)
                        handler.load(player, data.get(handler.key()));
        } catch (Exception error) {
            failure("LOAD_ERROR", session, "Chargement du profil " + target.getId() + " impossible", error);
            block(session);
            return;
        }
        account.active = target.getId();
        if (!adopt && !swapExternal) {
            ready(session, target, data.get(LOCATION), switched);
            return;
        }
        // Le joueur reste bloqué jusqu'à ce que la base sache à qui appartient l'argent affiché.
        retry(session, Collections.emptyMap(), () -> {
            storage.setLive(account.id, target.getId());
            main(session.player, () -> {
                account.live = target.getId();
                if (isCurrent(session))
                    ready(session, target, data.get(LOCATION), switched);
            });
        });
    }

    private void ready(Session session, Profile profile, String location, boolean switched) {
        Player player = session.player;
        session.state = State.READY;
        boolean handled = false;
        if (switched) {
            session.lastSwitch = System.currentTimeMillis();
            handled = fire(ProfileEvent.Type.SELECT, profile).isDestinationHandled();
            publish("changed", profile.getAccount());
        }
        fire(ProfileEvent.Type.LOAD, profile);
        refreshMode(session);
        send(player, "switched", "{name}", profile.getName());
        if (!handled)
            sendToDestination(player, location, switched);
        String mode = getMode(profile.getId());
        for (String command : config.getStringList("commands-on-load")) {
            String line = command.replace("{player}", player.getName())
                    .replace("{profile}", profile.getName()).replace("{mode}", mode == null ? "" : mode);
            if (Folia.ACTIVE)
                main(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line));
            else
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line);
        }
    }

    /** Nom affiché et contexte LuckPerms, qui dépendent du mode du profil actif. */
    private void refreshMode(Session session) {
        Profile profile = profile(session);
        if (config.getBoolean("display.change-minecraft-name")) {
            Modes.Mode mode = modes.of(profile);
            String name = mode == null ? profile.getName() : ChatColor.translateAlternateColorCodes('&',
                    modes.config.getString("display-format", "{tag}{name}").replace("{tag}", mode.tag).replace("{name}", profile.getName()));
            session.player.setDisplayName(name);
            session.player.setPlayerListName(name);
        }
        contextUpdater.accept(session.player);
    }

    private void sendToDestination(Player player, String location, boolean switched) {
        boolean lastPosition = !switched || "LAST_POSITION".equalsIgnoreCase(config.getString("teleport.on-switch"));
        if (lastPosition && location != null) {
            String[] parts = location.split(";", 7);
            if (!parts[0].equals(server))
                return;
            World world = Bukkit.getWorld(parts[6]);
            if (world != null) {
                teleport(player, new Location(world, Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                        Double.parseDouble(parts[3]), Float.parseFloat(parts[4]), Float.parseFloat(parts[5])));
                return;
            }
        }
        if (!player.performCommand(config.getString("teleport.spawn-command", "spawn")))
            teleport(player, Bukkit.getWorlds().get(0).getSpawnLocation());
    }

    private static void teleport(Player player, Location to) {
        if (Folia.ACTIVE)
            Folia.teleport(player, to);
        else
            player.teleport(to);
    }

    /** Au tick suivant : appelé pendant un évènement, le chargement en cours doit d'abord se terminer. */
    void kick(UUID accountId) {
        Session session = sessions.get(accountId);
        if (session != null)
            main(session.player, () -> session.player.kickPlayer(message("error")));
    }

    private void block(Session session) {
        session.state = State.ERROR;
        send(session.player, "error");
    }

    // ---------------------------------------------------------------- création et suppression

    /** Vérifie un nom choisi par le joueur ; renvoie la clé du message d'erreur ou null. */
    String checkName(Session session, String name) {
        if (!name.matches(config.getString("name.pattern", "^[A-Za-z0-9_]{3,16}$")) || name.length() > 64)
            return "name-invalid";
        return isTaken(session.account, name) ? "name-taken" : null;
    }

    void create(Session session, String name) {
        create(session, name, modes.defaultId());
    }

    /** Le mode a été choisi dans le menu, parmi ceux permis au joueur. */
    void create(Session session, String name, String mode) {
        if (session.state != State.READY && session.state != State.WAITING)
            return;
        String problem = usable(session.account).size() >= slots(session.player) ? "no-slot" : checkName(session, name);
        if (problem != null) {
            send(session.player, problem);
            return;
        }
        create(session, name, UUID.randomUUID(), session.player.getName(), mode);
    }

    private void create(Session session, String name, UUID id, String actor, String mode) {
        State before = session.state;
        session.state = State.BUSY;
        session.saveOnQuit = before == State.READY;
        Account account = session.account;
        Profile profile = new Profile(id, account.id, name, System.currentTimeMillis(), Profile.State.ACTIVE, 0, mode);
        dbExecute(() -> {
            try {
                storage.create(profile, actor);
            } catch (Storage.LockLostException lost) {
                main(session.player, () -> lockLost(session));
                return;
            } catch (SQLException error) {
                failure("CREATE_ERROR", session, "Création de profil impossible", error);
                main(session.player, () -> {
                    session.saveOnQuit = false;
                    if (isCurrent(session) && before == State.READY) {
                        session.state = before;
                        send(session.player, "error");
                    } else if (isCurrent(session)) {
                        block(session);
                    }
                });
                return;
            }
            main(session.player, () -> {
                account.profiles.add(profile);
                profiles.put(profile.getId(), profile);
                publish("changed", account.id);
                fire(ProfileEvent.Type.CREATE, profile);
                if (!isCurrent(session))
                    return;
                session.saveOnQuit = false;
                session.state = before;
                send(session.player, "created", "{name}", name);
                if (before == State.READY)
                    Menus.openMain(this, session);
                else
                    activate(session, profile);
            });
        });
    }

    void delete(Session session, UUID profileId) {
        if (session.state != State.READY && session.state != State.WAITING)
            return;
        Account account = session.account;
        Profile profile = account.find(profileId);
        if (profile == null || !profile.isUsable())
            return;
        Player player = session.player;
        State before = session.state;
        boolean current = before == State.READY && profileId.equals(account.active);
        if (current && !maySwitch(session))
            return;

        Map<UUID, Map<String, String>> snapshots = new HashMap<>();
        if (current) {
            fire(ProfileEvent.Type.UNLOAD, profile);
            try {
                player.closeInventory();
                snapshots.put(profileId, capture(player, false));
            } catch (Exception error) {
                failure("SAVE_ERROR", session, "Archivage impossible, suppression annulée", error);
                fire(ProfileEvent.Type.LOAD, profile);
                send(player, "error");
                return;
            }
        }
        session.state = State.BUSY;
        session.saveOnQuit = before == State.READY && !current;
        long now = System.currentTimeMillis();
        retry(session, snapshots, () -> {
            storage.delete(profile, now, snapshots, player.getName());
            main(session.player, () -> {
                Profile deleted = new Profile(profileId, account.id, profile.getName(), profile.getCreatedAt(), Profile.State.DELETED, now,
                        account.find(profileId).getMode());
                replace(account, deleted);
                if (profileId.equals(account.active))
                    account.active = null;
                publish("changed", account.id);
                fire(ProfileEvent.Type.DELETE, deleted);
                if (!isCurrent(session))
                    return;
                session.saveOnQuit = false;
                send(player, "deleted", "{name}", profile.getName());
                if (current || before == State.WAITING) {
                    waitForChoice(session);
                } else {
                    session.state = State.READY;
                    Menus.openMain(this, session);
                }
            });
        });
    }

    private void replace(Account account, Profile profile) {
        account.profiles.set(account.profiles.indexOf(account.find(profile.getId())), profile);
        profiles.put(profile.getId(), profile);
    }

    /** Change le mode d'un profil. {@code actor} : le joueur lui-même, ou un administrateur qui n'est pas limité par convert-to. */
    void changeMode(CommandSender actor, Session session, Profile profile, Modes.Mode mode) {
        if ((session.state != State.READY && session.state != State.WAITING) || !profile.isUsable()
                || session.account.find(profile.getId()) != profile || mode == modes.of(profile))
            return;
        ProfileModeEvent event = new ProfileModeEvent(profile, mode.id);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            send(actor, "mode-refused", "{name}", profile.getName(), "{mode}", mode.name);
            return;
        }
        Account account = session.account;
        // Un menu ouvert peut appartenir à une fonction que le nouveau mode interdit.
        session.player.closeInventory();
        dbExecute(() -> {
            try {
                storage.setMode(profile, mode.id, actor.getName());
            } catch (Storage.LockLostException lost) {
                main(session.player, () -> lockLost(session));
                return;
            } catch (SQLException error) {
                failure("MODE_ERROR", session, "Changement de mode impossible", error);
                main(session.player, () -> send(actor, "error"));
                return;
            }
            main(session.player, () -> {
                replace(account, new Profile(profile.getId(), account.id, profile.getName(), profile.getCreatedAt(),
                        Profile.State.ACTIVE, 0, mode.id));
                publish("changed", account.id);
                if (isCurrent(session) && session.state == State.READY)
                    refreshMode(session);
                send(actor, "mode-changed", "{name}", profile.getName(), "{mode}", mode.name);
                if (isCurrent(session) && session.state == State.WAITING)
                    Menus.openMain(this, session);
            });
        });
    }

    String randomName(Account account) {
        List<String> names = config.getStringList("name.random");
        if (names.isEmpty())
            names = Collections.singletonList("Profil");
        String base = names.get(ThreadLocalRandom.current().nextInt(names.size()));
        String name = base;
        for (int i = 2; isTaken(account, name); i++)
            name = base + i;
        return name;
    }

    private static boolean isTaken(Account account, String name) {
        for (Profile profile : usable(account))
            if (profile.getName().equalsIgnoreCase(name))
                return true;
        return false;
    }

    // ---------------------------------------------------------------- emplacements

    int slots(Player player) {
        int slots = config.getInt("profiles.default-slots", 2);
        String prefix = "novaprofil.slots.";
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue() || !info.getPermission().startsWith(prefix))
                continue;
            try {
                slots = Math.max(slots, Integer.parseInt(info.getPermission().substring(prefix.length())));
            } catch (NumberFormatException ignored) {
                // novaprofil.slots.* ou permission mal écrite.
            }
        }
        return Math.min(slots, config.getIntegerList("menu.slots").size());
    }

    /** Vrai si le grade du joueur ne donne plus accès à ce profil. Les plus anciens restent accessibles. */
    boolean isOverflow(Session session, Profile profile) {
        List<Profile> usable = usable(session.account);
        return usable.indexOf(profile) >= slots(session.player);
    }

    static List<Profile> usable(Account account) {
        List<Profile> usable = new ArrayList<>();
        for (Profile profile : account.profiles)
            if (profile.isUsable())
                usable.add(profile);
        return usable;
    }

    // ---------------------------------------------------------------- sauvegarde

    private Map<String, String> capture(Player player, boolean external) throws Exception {
        Map<String, String> data = new HashMap<>();
        for (ProfileDataHandler handler : handlers) {
            if (handler.external() != external)
                continue;
            String value = handler.save(player);
            if (value != null)
                data.put(handler.key(), value);
        }
        if (!external && !player.isDead()) {
            Location at = player.getLocation();
            data.put(LOCATION, server + ";" + at.getX() + ";" + at.getY() + ";" + at.getZ() + ";"
                    + at.getYaw() + ";" + at.getPitch() + ";" + at.getWorld().getName());
        }
        return data;
    }

    /** Un joueur par tick, pour ne pas figer le serveur. */
    void autosave() {
        saveNext(new ArrayList<>(sessions.values()).iterator());
    }

    private void saveNext(Iterator<Session> queue) {
        if (!queue.hasNext())
            return;
        Session session = queue.next();
        main(session.player, () -> {
            autosave(session);
            saveNext(queue);
        });
    }

    private void autosave(Session session) {
        if (!isCurrent(session) || session.state != State.READY)
            return;
        try {
            Map<UUID, Map<String, String>> snapshot = Collections.singletonMap(session.account.active, capture(session.player, false));
            dbExecute(() -> {
                try {
                    storage.save(session.account.id, snapshot);
                } catch (Storage.LockLostException lost) {
                    main(session.player, () -> lockLost(session));
                } catch (SQLException error) {
                    failure("SAVE_ERROR", session, "Sauvegarde automatique impossible", error);
                }
            });
        } catch (Exception error) {
            failure("SAVE_ERROR", session, "Sauvegarde automatique impossible", error);
        }
    }

    void renewLocks() {
        Map<UUID, Session> held = new HashMap<>();
        for (Session session : sessions.values())
            if (session.account != null)
                held.put(session.account.id, session);
        if (held.isEmpty())
            return;
        dbExecute(() -> {
            // Un joueur parti depuis a déjà rendu son verrou.
            held.values().removeIf(session -> !isCurrent(session));
            attempt("Renouvellement des verrous", () -> {
                for (UUID lost : storage.renew(held.keySet()))
                    main(held.get(lost).player, () -> lockLost(held.get(lost)));
            });
        });
    }

    private void lockLost(Session session) {
        if (!isCurrent(session))
            return;
        if (session.state == State.READY)
            fire(ProfileEvent.Type.UNLOAD, profile(session));
        session.state = State.ERROR;
        failure("LOCK_LOST", session, "Verrou perdu, joueur expulsé sans sauvegarde", null);
        session.player.kickPlayer(message("lock-lost"));
    }

    /** Dernière chance d'écrire les données d'un joueur parti : trois essais, puis un fichier de secours. */
    private void saveOrDump(UUID account, Map<UUID, Map<String, String>> snapshots) {
        SQLException last = null;
        for (int i = 0; i < 3; i++) {
            try {
                storage.save(account, snapshots);
                return;
            } catch (SQLException error) {
                last = error;
                if (error instanceof Storage.LockLostException)
                    break;
            }
        }
        dump(account, snapshots, last);
    }

    private void dump(UUID account, Map<UUID, Map<String, String>> snapshots, Throwable cause) {
        if (snapshots.isEmpty())
            return;
        YamlConfiguration yaml = new YamlConfiguration();
        snapshots.forEach((profile, data) -> data.forEach((key, value) -> yaml.set(profile + "." + key, value)));
        File file = new File(plugin.getDataFolder(), "recovery/" + account + "-" + System.currentTimeMillis() + ".yml");
        try {
            yaml.save(file);
            plugin.getLogger().log(Level.SEVERE, "Base inaccessible : données de " + account + " gardées dans " + file, cause);
        } catch (IOException error) {
            plugin.getLogger().log(Level.SEVERE, "Données de " + account + " PERDUES : " + yaml.saveToString(), error);
        }
    }

    /** Rejoue le travail tant que le joueur est là (il reste bloqué) ; s'il part, garde ses données dans un fichier. */
    private void retry(Session session, Map<UUID, Map<String, String>> snapshots, DbWork work) {
        dbExecute(() -> {
            try {
                work.run();
            } catch (Storage.LockLostException lost) {
                dump(session.account.id, snapshots, lost);
                main(session.player, () -> lockLost(session));
            } catch (SQLException error) {
                failure("STORAGE_ERROR", session, "Base indisponible, nouvel essai", error);
                if (isCurrent(session) && !db.isShutdown())
                    later(() -> {
                        if (isCurrent(session))
                            retry(session, snapshots, work);
                        else
                            dump(session.account.id, snapshots, error);
                    }, RETRY_SECONDS);
                else
                    dump(session.account.id, snapshots, error);
            }
        });
    }

    // ---------------------------------------------------------------- réseau

    void receive(String type, UUID accountId) {
        Session session = sessions.get(accountId);
        if (type.equals("unlock")) {
            if (session != null && session.account == null)
                main(session.player, () -> {
                    Player player = session.player;
                    String name = player.getName();
                    boolean legacy = player.hasPlayedBefore();
                    dbExecute(() -> open(session, accountId, name, legacy));
                });
            return;
        }
        if (session == null)
            reread(accountId, () -> {
            });
    }

    /** Relit un compte sans session ici, puis lance {@code done} sur le thread principal. */
    private void reread(UUID accountId, Runnable done) {
        dbExecute(() -> attempt("Actualisation de " + accountId, () -> {
            Account fresh = storage.read(accountId).get(accountId);
            main(() -> {
                if (fresh != null && !sessions.containsKey(accountId))
                    cacheAndNotify(fresh);
                done.run();
            });
        }));
    }

    /** Annonce aussi les profils créés ou supprimés sur un autre serveur depuis la dernière lecture. */
    private void cacheAndNotify(Account fresh) {
        List<Profile> before = new ArrayList<>();
        for (Profile profile : fresh.profiles)
            before.add(profiles.get(profile.getId()));
        cache(fresh);
        for (int i = 0; i < before.size(); i++) {
            Profile now = fresh.profiles.get(i);
            if (before.get(i) == null && now.isUsable())
                fire(ProfileEvent.Type.CREATE, now);
            else if (before.get(i) != null && before.get(i).isUsable() && !now.isUsable())
                fire(ProfileEvent.Type.DELETE, now);
        }
    }

    private void publish(String type, UUID account) {
        RedisBus current = bus;
        if (current != null)
            current.publish(type, account);
    }

    // ---------------------------------------------------------------- administration

    Account findAccount(String name) {
        for (Account account : accounts.values())
            if (account.name.equalsIgnoreCase(name))
                return account;
        return null;
    }

    /** {@code confirmed} faux : affiche seulement ce qui serait purgé. */
    void purge(CommandSender sender, boolean confirmed) {
        long now = System.currentTimeMillis();
        long deletedBefore = now - TimeUnit.DAYS.toMillis(config.getLong("deletion.retention-days", 180));
        long logsBefore = now - TimeUnit.DAYS.toMillis(config.getLong("logs.retention-days", 360));
        String actor = sender.getName();
        dbExecute(() -> {
            String result;
            try {
                if (confirmed) {
                    result = "§a" + storage.purge(deletedBefore, logsBefore, actor) + " profil(s) purgé(s).";
                    Map<UUID, Account> fresh = storage.read(null);
                    main(() -> {
                        for (Account account : fresh.values())
                            if (!sessions.containsKey(account.id))
                                cache(account);
                    });
                } else {
                    result = "§e" + storage.countPurgeable(deletedBefore)
                            + " profil(s) supprimé(s) à purger définitivement. Confirme avec §f/novaprofil purge confirm";
                }
            } catch (SQLException error) {
                plugin.getLogger().log(Level.SEVERE, "Purge impossible", error);
                result = "§cPurge impossible, voir la console.";
            }
            String text = result;
            main(() -> sender.sendMessage(text));
        });
    }

    // ---------------------------------------------------------------- API

    @Override
    public Profile getActiveProfile(UUID account) {
        Session session = sessions.get(account);
        return session == null || session.state != State.READY ? null : profile(session);
    }

    @Override
    public Profile getSelectedProfile(UUID account) {
        Account found = accounts.get(account);
        UUID active = found == null ? null : found.active;
        return active == null ? null : found.find(active);
    }

    @Override
    public Profile getProfile(UUID profileId) {
        return profiles.get(profileId);
    }

    @Override
    public List<Profile> getProfiles(UUID account) {
        Account found = accounts.get(account);
        return found == null ? Collections.emptyList() : Collections.unmodifiableList(usable(found));
    }

    @Override
    public boolean isSameAccount(UUID profileA, UUID profileB) {
        Profile a = profiles.get(profileA);
        Profile b = profiles.get(profileB);
        return a != null && b != null && a.getAccount().equals(b.getAccount());
    }

    @Override
    public boolean canShareIsland(UUID profileA, UUID profileB) {
        Profile profile = profiles.get(profileA);
        return canShareIslandAs(profileA, profile == null ? "" : profile.getMode(), profileB);
    }

    @Override
    public boolean canShareIslandAs(UUID profileId, String mode, UUID otherId) {
        Profile other = profiles.get(otherId);
        return (config.getBoolean("restrictions.allow-same-account-on-island") || !isSameAccount(profileId, otherId))
                && modes.canShareIsland(mode, other == null ? "" : other.getMode());
    }

    @Override
    public String getMode(UUID profileId) {
        Modes.Mode mode = modes.of(profiles.get(profileId));
        return mode == null ? null : mode.id;
    }

    @Override
    public boolean isFeatureBlocked(UUID profileId, String feature) {
        Profile profile = profiles.get(profileId);
        Modes.Mode mode = modes.of(profile);
        return mode != null && mode.features.contains(feature.toLowerCase(Locale.ROOT))
                && !(profile != null && bypassesModes(Bukkit.getPlayer(profile.getAccount())));
    }

    private static boolean bypassesModes(Player player) {
        return player != null && player.hasPermission("novaprofil.modes.bypass");
    }

    /** Prévient le joueur et renvoie vrai si un mode interdit cette commande. */
    boolean refusesCommand(Player player, String message) {
        Profile profile = getActiveProfile(player.getUniqueId());
        Modes.Mode mode = profile == null ? null : modes.of(profile);
        if (mode == null)
            return false;
        String[] words = message.substring(1).trim().toLowerCase(Locale.ROOT).split("\\s+");
        if (Modes.matches(mode.commands, words) && !bypassesModes(player)) {
            send(player, "mode-blocked", "{mode}", mode.name);
            return true;
        }
        if (!modes.anyMatchFromOthers(words))
            return false;
        for (int i = 1; i < words.length; i++) {
            Account target = findAccount(words[i]);
            Profile selected = target == null || target.id.equals(player.getUniqueId()) ? null : getSelectedProfile(target.id);
            if (selected != null && Modes.matches(modes.of(selected).commandsFromOthers, words) && !bypassesModes(player)) {
                send(player, "mode-target-blocked", "{player}", target.name, "{mode}", modes.of(selected).name);
                return true;
            }
        }
        return false;
    }

    /** {@code thrower} : profil qui a jeté l'objet. */
    boolean mayPickup(Player player, UUID thrower) {
        Profile picker = getActiveProfile(player.getUniqueId());
        Profile from = profiles.get(thrower);
        return picker == null || from == null || from.getId().equals(picker.getId())
                || modes.canPickup(picker, from) || bypassesModes(player);
    }

    @Override
    public boolean canInvite(UUID inviterProfile, UUID targetProfile) {
        return config.getBoolean("restrictions.allow-self-invitation") || !isSameAccount(inviterProfile, targetProfile);
    }

    @Override
    public void registerDataHandler(ProfileDataHandler handler) {
        for (ProfileDataHandler existing : handlers)
            if (existing.key().equals(handler.key()))
                throw new IllegalArgumentException("Clé déjà utilisée : " + handler.key());
        if (handler.key().equals(LOCATION))
            throw new IllegalArgumentException("Clé réservée : " + LOCATION);
        handlers.add(handler);
    }

    @Override
    public void registerLoreProvider(Function<Profile, List<String>> provider) {
        loreProviders.add(provider);
    }

    /** Lignes des autres plugins sous un profil. Un plugin en erreur n'empêche pas d'ouvrir le menu. */
    List<String> extraLore(Profile profile) {
        List<String> lore = new ArrayList<>();
        for (Function<Profile, List<String>> provider : loreProviders) {
            try {
                lore.addAll(provider.apply(profile));
            } catch (RuntimeException | LinkageError error) {
                plugin.getLogger().log(Level.WARNING, "Lignes de menu d'un autre plugin ignorées", error);
            }
        }
        return lore;
    }

    // ---------------------------------------------------------------- outils

    Session session(Player player) {
        return sessions.get(player.getUniqueId());
    }

    /**
     * UUID sous lequel un plugin externe range les données de ce compte. Appelable depuis tout thread.
     * Sans profil sélectionné, un UUID à part : rien ne doit toucher un profil existant.
     */
    UUID dataId(UUID id) {
        Account account = accounts.get(id);
        if (account != null && account.active != null)
            return account.active;
        // Ni compte ni session : PNJ, UUID de profil, ou ancien joueur dont le premier profil gardera cet UUID.
        if (account == null && !sessions.containsKey(id))
            return id;
        return UUID.nameUUIDFromBytes(("novaprofil:sans-profil:" + id).getBytes(StandardCharsets.UTF_8));
    }

    /** Faux pour un PNJ, qui n'a pas de session. */
    boolean isBlocked(Player player) {
        Session session = sessions.get(player.getUniqueId());
        return session != null && session.state != State.READY;
    }

    private boolean isCurrent(Session session) {
        return sessions.get(session.player.getUniqueId()) == session;
    }

    private static Profile profile(Session session) {
        return session.account.find(session.account.active);
    }

    private void cache(Account account) {
        accounts.put(account.id, account);
        for (Profile profile : account.profiles)
            profiles.put(profile.getId(), profile);
    }

    private static ProfileEvent fire(ProfileEvent.Type type, Profile profile) {
        ProfileEvent event = new ProfileEvent(type, profile);
        Bukkit.getPluginManager().callEvent(event);
        return event;
    }

    String message(String key, String... replacements) {
        String path = "messages." + key;
        String text = config.getString(path, modes.config.getString(path, key));
        for (int i = 0; i + 1 < replacements.length; i += 2)
            text = text.replace(replacements[i], replacements[i + 1]);
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    void send(CommandSender target, String key, String... replacements) {
        target.sendMessage(message("prefix") + message(key, replacements));
    }

    void main(Runnable task) {
        if (!plugin.isEnabled())
            return;
        if (Folia.ACTIVE)
            Folia.global(plugin, task);
        else
            Bukkit.getScheduler().runTask(plugin, task);
    }

    /** Au tick suivant, sur le thread du joueur. Fait aussi s'il est parti : la tâche vérifie {@link #isCurrent}. */
    void main(Player player, Runnable task) {
        if (!Folia.ACTIVE)
            main(task);
        else if (plugin.isEnabled())
            Folia.player(plugin, player, task);
    }

    /** Tout de suite, sauf sous Folia où l'appelant (console, autre joueur) n'est pas sur le thread de ce joueur. */
    void onPlayer(Player player, Runnable task) {
        if (Folia.ACTIVE)
            main(player, task);
        else
            task.run();
    }

    private void dbExecute(Runnable task) {
        try {
            db.execute(task);
        } catch (RejectedExecutionException stopping) {
            // Arrêt du serveur : close() a déjà sauvegardé les joueurs.
        }
    }

    private void later(Runnable task, int seconds) {
        try {
            db.schedule(task, seconds, TimeUnit.SECONDS);
        } catch (RejectedExecutionException stopping) {
            // Arrêt du serveur.
        }
    }

    private void attempt(String what, DbWork work) {
        try {
            work.run();
        } catch (SQLException error) {
            plugin.getLogger().log(Level.WARNING, what + " impossible", error);
        }
    }

    private void failure(String action, Session session, String text, Throwable error) {
        Account account = session.account;
        UUID accountId = account == null ? null : account.id;
        plugin.getLogger().log(Level.SEVERE, text + " (" + accountId + ")", error);
        dbExecute(() -> attempt("Journal", () -> storage.log(action, server, accountId, account == null ? null : account.active, text)));
    }

    /** Sauvegarde tout le monde et attend la fin des écritures. */
    void close() {
        for (Session session : new ArrayList<>(sessions.values()))
            quit(session.player);
        db.shutdown();
        try {
            if (!db.awaitTermination(30, TimeUnit.SECONDS))
                plugin.getLogger().severe("Des sauvegardes ne sont pas terminées après 30 s");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        storage.close();
    }
}
