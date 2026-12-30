package fr.novadev.novaprofil;

import fr.novadev.novaprofil.Session.State;
import fr.novadev.novaprofil.api.Profile;
import fr.novadev.novaprofil.api.ProfileAPI;
import fr.novadev.novaprofil.data.AuroraProfiles;
import fr.novadev.novaprofil.data.EcoProfiles;
import fr.novadev.novaprofil.data.EconomyHandler;
import fr.novadev.novaprofil.data.PaperItems;
import fr.novadev.novaprofil.data.PermissionHandler;
import fr.novadev.novaprofil.data.PlayerStateHandler;
import fr.novadev.novaprofil.data.StatisticHandler;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.logging.Level;

public final class NovaProfil extends JavaPlugin {

    private SessionManager manager;
    private RedisBus bus;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        PaperItems.install();
        FileConfiguration config = getConfig();
        String server = serverId(config.getString("server-id", "")).replace(";", "_").replace("|", "_");
        long lockSeconds = Math.max(30, config.getLong("storage.lock-seconds", 60));
        Storage storage = new Storage(url(config), config.getString("storage.username"), config.getString("storage.password"),
                server, lockSeconds * 1000);
        SessionManager starting = new SessionManager(this, config, storage, server);
        try {
            starting.start();
        } catch (SQLException error) {
            // Laisser jouer sans profil écraserait la progression au redémarrage suivant.
            getLogger().log(Level.SEVERE, "Base de données inaccessible : connexions refusées jusqu'au redémarrage", error);
            refuseLogins(starting.message("storage-down"));
            return;
        }
        manager = starting;
        try {
            manager.setModes(readModes());
        } catch (IOException | InvalidConfigurationException error) {
            // Sans règles, un profil Ironman aurait accès à tout.
            getLogger().log(Level.SEVERE, "modes.yml illisible : réglages d'origine utilisés jusqu'à sa correction", error);
            manager.setModes(new Modes(YamlConfiguration.loadConfiguration(
                    new InputStreamReader(getResource("modes.yml"), StandardCharsets.UTF_8)), getLogger()));
        }

        manager.registerDataHandler(new PlayerStateHandler());
        if (config.getBoolean("data.statistics", true))
            manager.registerDataHandler(new StatisticHandler());
        boolean ecoSeparated = config.getBoolean("data.eco", true) && Bukkit.getPluginManager().isPluginEnabled("eco")
                && EcoProfiles.install(this, manager::dataId);
        if (config.getBoolean("data.economy", true) && Bukkit.getPluginManager().getPlugin("Vault") != null)
            manager.registerDataHandler(new EconomyHandler(config.getDouble("data.economy-starting-balance"), ecoSeparated));

        if (config.getBoolean("data.aurora", true) && Bukkit.getPluginManager().isPluginEnabled("Aurora"))
            AuroraProfiles.install(this, manager, manager::kick);

        if (config.getBoolean("redis.enabled")) {
            bus = new RedisBus(config.getString("redis.host", "localhost"), config.getInt("redis.port", 6379),
                    config.getString("redis.password", ""), config.getString("redis.channel", "novaprofil"),
                    server, getLogger(), manager::receive);
            manager.setBus(bus);
        }

        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            manager.setContextUpdater(LuckPermsContext.install(manager));
            manager.registerDataHandler(new PermissionHandler(() -> getConfig().getStringList("data.permissions")));
        }
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI"))
            new Placeholders(manager).register();
        Bukkit.getServicesManager().register(ProfileAPI.class, manager, this, ServicePriority.Normal);
        Bukkit.getPluginManager().registerEvents(new ProfileListener(this, manager), this);
        long autosave = Math.max(30, config.getLong("storage.autosave-seconds", 300)) * 20;
        repeat(manager::autosave, autosave);
        repeat(manager::renewLocks, lockSeconds * 5);
        if (config.getBoolean("deletion.automatic-purge"))
            manager.purge(Bukkit.getConsoleSender(), true);
        Bukkit.getOnlinePlayers().forEach(manager::join);
    }

    @Override
    public void onDisable() {
        if (manager != null)
            manager.close();
        if (bus != null)
            bus.close();
        PaperItems.uninstall();
    }

    private void repeat(Runnable task, long ticks) {
        if (Folia.ACTIVE)
            Folia.timer(this, task, ticks);
        else
            Bukkit.getScheduler().runTaskTimer(this, task, ticks, ticks);
    }

    private Modes readModes() throws IOException, InvalidConfigurationException {
        File file = new File(getDataFolder(), "modes.yml");
        if (!file.exists())
            saveResource("modes.yml", false);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        return new Modes(yaml, getLogger());
    }

    private String url(FileConfiguration config) {
        String type = config.getString("storage.type", "SQLITE").toUpperCase();
        if (type.equals("SQLITE"))
            return "jdbc:sqlite:" + new File(getDataFolder(), "profils.db");
        if (!type.equals("MYSQL") && !type.equals("MARIADB"))
            throw new IllegalArgumentException("storage.type inconnu : " + type + " (SQLITE, MYSQL ou MARIADB)");
        return "jdbc:mysql://" + config.getString("storage.host") + ":" + config.getInt("storage.port") + "/"
                + config.getString("storage.database") + "?" + config.getString("storage.options", "");
    }

    private void refuseLogins(String reason) {
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onLogin(AsyncPlayerPreLoginEvent event) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, reason);
            }
        }, this);
        Bukkit.getOnlinePlayers().forEach(player -> player.kickPlayer(reason));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (manager == null) {
            sender.sendMessage("§cNovaProfil n'a pas démarré, voir la console.");
            return true;
        }
        if (command.getName().equals("novaprofil"))
            return admin(sender, args);
        if (!(sender instanceof Player)) {
            sender.sendMessage("§cCommande réservée aux joueurs.");
            return true;
        }
        Session session = manager.session((Player) sender);
        if (session == null || (session.state != State.READY && session.state != State.WAITING)) {
            manager.send(sender, "not-ready");
            return true;
        }
        session.naming = false;
        Menus.openMain(manager, session);
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            manager.setConfig(getConfig());
            try {
                manager.setModes(readModes());
            } catch (IOException | InvalidConfigurationException error) {
                getLogger().log(Level.SEVERE, "modes.yml illisible, anciens modes gardés", error);
                sender.sendMessage("§cmodes.yml contient une erreur (voir la console) : les anciens modes restent actifs.");
            }
            sender.sendMessage("§aMenus, messages, modes et règles rechargés. Le stockage et Redis demandent un redémarrage.");
            return true;
        }
        if (args.length >= 1 && args.length <= 2 && args[0].equalsIgnoreCase("purge")) {
            if (!sender.hasPermission("novaprofil.purge"))
                sender.sendMessage("§cTu n'as pas la permission de purger.");
            else
                manager.purge(sender, args.length == 2 && args[1].equalsIgnoreCase("confirm"));
            return true;
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("mode")) {
            setMode(sender, args[1], args[2], args[3]);
            return true;
        }
        if (args.length != 2 || !args[0].equalsIgnoreCase("list"))
            return false;
        Account account = manager.findAccount(args[1]);
        if (account == null) {
            sender.sendMessage("§cAucun compte connu avec ce pseudo.");
            return true;
        }
        sender.sendMessage("§b" + account.name + " §7(" + account.id + ")");
        SimpleDateFormat date = new SimpleDateFormat("dd/MM/yyyy HH:mm");
        for (Profile profile : account.profiles)
            sender.sendMessage("§7- §f" + profile.getName() + " §7" + profile.getId() + " " + profile.getState()
                    + (manager.getMode(profile.getId()) == null ? "" : " [" + manager.getMode(profile.getId()) + "]")
                    + (profile.getId().equals(account.active) ? " §a(sélectionné)§7" : "")
                    + ", créé le " + date.format(new Date(profile.getCreatedAt()))
                    + (profile.isUsable() ? "" : ", supprimé le " + date.format(new Date(profile.getDeletedAt()))));
        return true;
    }

    private void setMode(CommandSender sender, String playerName, String profileName, String modeId) {
        Player player = Bukkit.getPlayerExact(playerName);
        Session session = player == null ? null : manager.session(player);
        if (session == null || (session.state != State.READY && session.state != State.WAITING)) {
            sender.sendMessage("§cLe joueur doit être connecté à ce serveur, avec ses profils chargés.");
            return;
        }
        Modes.Mode mode = manager.modes().find(modeId);
        if (mode == null || !manager.modes().enabled) {
            sender.sendMessage("§cMode inconnu. Modes disponibles : " + String.join(", ", manager.modes().ids()));
            return;
        }
        for (Profile profile : SessionManager.usable(session.account))
            if (profile.getName().equalsIgnoreCase(profileName)) {
                if (mode == manager.modes().of(profile))
                    sender.sendMessage("§eCe profil a déjà ce mode.");
                else
                    manager.onPlayer(player, () -> manager.changeMode(sender, session, profile, mode));
                return;
            }
        sender.sendMessage("§cCe joueur n'a pas de profil avec ce nom.");
    }

    /** Nom écrit, avec des ${VARIABLES}, ou vide : NOVA_SERVER_ID / -Dnova.server-id (serveurs renommés à chaque démarrage). */
    private String serverId(String configured) {
        String text = configured == null ? "" : configured.trim();
        if (text.isEmpty())
            text = System.getProperty("nova.server-id", "${NOVA_SERVER_ID}");
        text = resolve(text, name -> System.getProperty(name, System.getenv(name)));
        if (text.isEmpty()) {
            // Deux serveurs du même nom partageraient leurs verrous : un nom au hasard est sans risque.
            text = "auto-" + java.util.UUID.randomUUID().toString().substring(0, 8);
            getLogger().warning("server-id vide, ou variable absente (NOVA_SERVER_ID par défaut) : nom de ce démarrage " + text);
        }
        return text;
    }

    /** Remplace les ${VARIABLES}. Vide s'il en manque une : « island- » serait le même nom sur tous les serveurs. */
    static String resolve(String text, java.util.function.UnaryOperator<String> variables) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\$\\{([A-Za-z0-9_.-]+)}").matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String value = variables.apply(m.group(1));
            if (value == null || value.trim().isEmpty())
                return "";
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(value));
        }
        return m.appendTail(out).toString().trim();
    }
}
