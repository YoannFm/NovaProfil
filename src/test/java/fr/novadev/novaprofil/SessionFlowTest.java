package fr.novadev.novaprofil;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.PlayerMock;
import fr.novadev.novaprofil.Session.State;
import fr.novadev.novaprofil.api.Profile;
import fr.novadev.novaprofil.api.ProfileDataHandler;
import fr.novadev.novaprofil.api.ProfileModeEvent;
import fr.novadev.novaprofil.data.EconomyHandler;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** Parcours complet d'un joueur, avec un inventaire simulé et une monnaie gardée par un « autre plugin ». */
class SessionFlowTest {

    @TempDir
    Path dir;
    private ServerMock server;
    private SessionManager manager;
    private PlayerMock player;
    private String money = "100";
    private boolean failLoad;
    private boolean playedBefore;
    private String kicked;
    private final Queue<Runnable> mainThread = new ConcurrentLinkedQueue<>();

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        player = newPlayer("YoannFM");
        manager = newManager();
    }

    private PlayerMock newPlayer(String name) {
        PlayerMock created = new PlayerMock(server, name) {
            @Override
            public boolean leaveVehicle() {
                return false;
            }

            @Override
            public boolean hasPlayedBefore() {
                return playedBefore;
            }

            @Override
            public void kickPlayer(String message) {
                kicked = message;
            }

            @Override
            public boolean isDead() {
                return false;
            }
        };
        server.addPlayer(created);
        return created;
    }

    @AfterEach
    void tearDown() {
        manager.close();
        MockBukkit.unmock();
    }

    private SessionManager newManager() throws Exception {
        Plugin plugin = MockBukkit.createMockPlugin();
        Storage storage = new Storage("jdbc:sqlite:" + dir.resolve("t.db"), "", "", "s1", 60_000);
        SessionManager created = new SessionManager(plugin,
                YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml")), storage, "s1") {
            // La file de MockBukkit perd les tâches envoyées depuis un autre thread.
            @Override
            void main(Runnable task) {
                mainThread.add(task);
            }
        };
        created.start();
        created.registerDataHandler(new ProfileDataHandler() {
            @Override
            public String key() {
                return "items";
            }

            @Override
            public boolean external() {
                return false;
            }

            @Override
            public String save(Player p) {
                return String.valueOf(diamonds());
            }

            @Override
            public void load(Player p, String data) {
                if (failLoad)
                    throw new IllegalStateException("panne simulée");
                p.getInventory().clear();
                if (data != null && !data.equals("0"))
                    p.getInventory().addItem(new ItemStack(Material.DIAMOND, Integer.parseInt(data)));
            }
        });
        created.registerDataHandler(new ProfileDataHandler() {
            @Override
            public String key() {
                return "money";
            }

            @Override
            public boolean external() {
                return true;
            }

            @Override
            public String save(Player p) {
                return money;
            }

            @Override
            public void load(Player p, String data) {
                money = data == null ? "0" : data;
            }
        });
        return created;
    }

    private int diamonds() {
        int count = 0;
        for (ItemStack item : player.getInventory().getContents())
            if (item != null && item.getType() == Material.DIAMOND)
                count += item.getAmount();
        return count;
    }

    private void await(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 500 && !condition.getAsBoolean(); i++) {
            for (Runnable task = mainThread.poll(); task != null; task = mainThread.poll())
                task.run();
            Thread.sleep(5);
        }
        assertTrue(condition.getAsBoolean(), () -> "délai dépassé, état : " + (manager.session(player) == null ? "parti" : manager.session(player).state));
    }

    private Session join() throws InterruptedException {
        manager.join(player);
        Session session = manager.session(player);
        await(() -> session.state != State.LOADING && session.state != State.BUSY);
        return session;
    }

    private Session joinAndCreate(String name) throws InterruptedException {
        Session session = join();
        assertEquals(State.WAITING, session.state);
        manager.create(session, name);
        await(() -> session.state == State.READY);
        return session;
    }

    private void select(Session session, Profile profile) throws InterruptedException {
        manager.select(session, profile.getId());
        await(() -> session.state == State.READY && profile.getId().equals(session.account.active));
    }

    private Profile addProfile(Session session, String name) throws InterruptedException {
        int before = session.account.profiles.size();
        manager.create(session, name);
        await(() -> session.state == State.READY && session.account.profiles.size() == before + 1);
        return session.account.profiles.get(before);
    }

    @Test
    void unNouveauJoueurDoitCreerSonProfil() throws Exception {
        Session session = join();
        assertEquals(State.WAITING, session.state);
        assertTrue(manager.isBlocked(player));
        assertTrue(manager.getProfiles(player.getUniqueId()).isEmpty());
        manager.create(session, "Shadow");
        await(() -> session.state == State.READY);
        assertNotEquals(player.getUniqueId(), manager.getActiveProfile(player.getUniqueId()).getId());
    }

    @Test
    void unAncienJoueurGardeSonUuidEtSesDonnees() throws Exception {
        playedBefore = true;
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));
        Session session = join();
        assertEquals(State.READY, session.state);
        assertEquals(player.getUniqueId(), session.account.active);
        assertEquals(5, diamonds());
        assertEquals("100", money);
    }

    @Test
    void lesCommandesSontLanceesAChaqueChargement() throws Exception {
        List<String> commands = new java.util.ArrayList<>();
        server.getCommandMap().register("test", new org.bukkit.command.Command("kit") {
            @Override
            public boolean execute(org.bukkit.command.CommandSender sender, String label, String[] args) {
                return commands.add(sender.getName() + " " + String.join(" ", args));
            }
        });
        manager.setModes(modes());
        manager.config().set("commands-on-load", java.util.Collections.singletonList("kit {player} {profile} {mode}"));
        Session session = joinAndCreate("Shadow");
        select(session, addProfile(session, "Frost"));
        assertEquals(2, commands.size());
        assertTrue(commands.get(0).endsWith(" YoannFM Shadow normal"), commands.get(0));
        assertTrue(commands.get(1).endsWith(" YoannFM Frost normal"), commands.get(1));
    }

    @Test
    void laSauvegardeAutomatiqueEcritTousLesJoueurs() throws Exception {
        Session session = joinAndCreate("Shadow");
        PlayerMock other = newPlayer("Autre");
        manager.join(other);
        Session second = manager.session(other);
        await(() -> second.state == State.WAITING);
        manager.create(second, "Frost");
        await(() -> second.state == State.READY);
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 4));
        manager.autosave();
        try (Storage reader = new Storage("jdbc:sqlite:" + dir.resolve("t.db"), "", "", "s2", 60_000)) {
            await(() -> saved(reader, session).equals("4") && saved(reader, second).equals("4"));
        }
    }

    private static String saved(Storage reader, Session session) {
        try {
            return String.valueOf(reader.data(session.account.active).get("items"));
        } catch (java.sql.SQLException error) {
            return "";
        }
    }

    @Test
    void changerDeProfilNeDupliqueRien() throws Exception {
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));
        Session session = joinAndCreate("Shadow");
        assertEquals(5, diamonds(), "le premier profil garde ce que le joueur possède");
        assertEquals("100", money);
        Profile first = session.account.profiles.get(0);
        Profile second = addProfile(session, "Frost");

        select(session, second);
        assertEquals(0, diamonds());
        assertEquals("0", money);
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 2));
        money = "7";

        select(session, first);
        assertEquals(5, diamonds());
        assertEquals("100", money);
        select(session, second);
        assertEquals(2, diamonds());
        assertEquals("7", money);
    }

    @Test
    void laReconnexionRechargeLeDernierProfilSansToucherALArgentRecuHorsLigne() throws Exception {
        Session session = joinAndCreate("Shadow");
        Profile second = addProfile(session, "Frost");
        select(session, second);
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 3));
        manager.quit(player);
        player.getInventory().clear();
        money = "50";

        Session again = join();
        assertEquals(State.READY, again.state);
        assertEquals(second.getId(), again.account.active);
        assertEquals(3, diamonds());
        assertEquals("50", money);
    }

    @Test
    void unChargementRateBloqueSansRienEcraser() throws Exception {
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));
        Session session = joinAndCreate("Shadow");
        Profile first = session.account.profiles.get(0);
        Profile second = addProfile(session, "Frost");
        failLoad = true;
        manager.select(session, second.getId());
        await(() -> session.state == State.ERROR);
        assertTrue(manager.isBlocked(player));
        manager.quit(player);

        failLoad = false;
        Session again = join();
        assertEquals(second.getId(), again.account.active);
        assertEquals(0, diamonds());
        assertEquals("0", money, "l'échange d'argent interrompu est terminé à la reconnexion");
        select(again, first);
        assertEquals(5, diamonds());
        assertEquals("100", money);
    }

    @Test
    void quitterPendantLeChangementNeMelangePasLesProfils() throws Exception {
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));
        Session session = joinAndCreate("Shadow");
        Profile first = session.account.profiles.get(0);
        Profile second = addProfile(session, "Frost");
        manager.select(session, second.getId());
        manager.quit(player);

        Session again = join();
        assertEquals(second.getId(), again.account.active);
        assertEquals(0, diamonds());
        assertEquals("0", money);
        select(again, first);
        assertEquals(5, diamonds());
        assertEquals("100", money);
    }

    @Test
    void leProfilSelectionneResteJusteApresUnDepartPendantLeChangement() throws Exception {
        Session session = joinAndCreate("Shadow");
        Profile second = addProfile(session, "Frost");
        manager.select(session, second.getId());
        manager.quit(player);
        await(() -> second.equals(manager.getSelectedProfile(player.getUniqueId())));
    }

    @Test
    void leCompteEstReluAvantLaConnexion() throws Exception {
        UUID id = player.getUniqueId();
        Session session = joinAndCreate("Shadow");
        Profile second = addProfile(session, "Frost");
        UUID first = session.account.active;
        manager.quit(player);
        // Un autre serveur, sans Redis : le joueur y change de profil et y supprime l'ancien.
        try (Storage elsewhere = new Storage("jdbc:sqlite:" + dir.resolve("t.db"), "", "", "s2", 60_000)) {
            Account[] opened = new Account[1];
            await(() -> {
                try {
                    return (opened[0] = elsewhere.open(id, "YoannFM", false)) != null;
                } catch (java.sql.SQLException busy) {
                    return false;
                }
            });
            elsewhere.activate(id, second.getId(), new HashMap<>(), "YoannFM");
            elsewhere.delete(opened[0].find(first), 1, new HashMap<>(), "YoannFM");
        }
        assertEquals(first, manager.getSelectedProfile(id).getId());

        Thread login = new Thread(() -> manager.preload(id));
        login.start();
        await(() -> !login.isAlive());
        assertEquals(second.getId(), manager.getSelectedProfile(id).getId());
        assertFalse(manager.getProfile(first).isUsable());
    }

    @Test
    void unComptePerduEstExpulse() throws Exception {
        joinAndCreate("Shadow");
        manager.kick(player.getUniqueId());
        assertNull(kicked, "pas pendant l'évènement en cours");
        await(() -> kicked != null);
        manager.kick(UUID.randomUUID());
    }

    @Test
    void supprimerLeProfilActifObligeAEnChoisirUnAutre() throws Exception {
        Session session = joinAndCreate("Shadow");
        UUID first = session.account.active;
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));
        manager.delete(session, first);
        await(() -> session.state == State.WAITING);
        assertFalse(manager.getProfile(first).isUsable());
        manager.create(session, "Frost");
        await(() -> session.state == State.READY);
        assertEquals(0, diamonds(), "le nouveau profil n'hérite de rien");
        assertEquals("0", money);
    }

    @Test
    void leNombreDeProfilsEtLesNomsSontLimites() throws Exception {
        Session session = joinAndCreate("Shadow");
        manager.create(session, "shadow");
        assertEquals(1, session.account.profiles.size());
        assertEquals("name-invalid", manager.checkName(session, "a b"));
        addProfile(session, "Frost");
        manager.create(session, "Ember");
        assertEquals(State.READY, session.state);
        assertEquals(2, session.account.profiles.size());

        player.addAttachment(MockBukkit.createMockPlugin(), "novaprofil.slots.3", true);
        assertEquals(3, manager.slots(player));
    }

    @Test
    void lesRestrictionsVisentLesProfilsDuMemeCompte() throws Exception {
        Session session = joinAndCreate("Shadow");
        Profile second = addProfile(session, "Frost");
        List<Profile> profiles = manager.getProfiles(player.getUniqueId());
        assertEquals(2, profiles.size());
        assertFalse(manager.canShareIsland(profiles.get(0).getId(), second.getId()));
        assertFalse(manager.canInvite(profiles.get(0).getId(), second.getId()));
        assertTrue(manager.canShareIsland(second.getId(), UUID.randomUUID()));
    }

    /** Une économie Vault qui, comme EcoBits, range l'argent sous l'UUID donné par dataId. */
    private Map<UUID, Double> economy(String name) {
        Map<UUID, Double> balances = new HashMap<>();
        Economy economy = (Economy) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Economy.class}, (proxy, method, args) -> {
            if (method.getName().equals("getName"))
                return name;
            if (method.getName().equals("hashCode"))
                return System.identityHashCode(proxy);
            if (method.getName().equals("equals"))
                return proxy == args[0];
            UUID id = manager.dataId(((OfflinePlayer) args[0]).getUniqueId());
            if (method.getName().equals("getBalance"))
                return balances.getOrDefault(id, 0D);
            double amount = method.getName().equals("depositPlayer") ? (double) args[1] : -(double) args[1];
            return new EconomyResponse(amount, balances.merge(id, amount, Double::sum), EconomyResponse.ResponseType.SUCCESS, null);
        });
        Bukkit.getServicesManager().register(Economy.class, economy, MockBukkit.createMockPlugin(), ServicePriority.Highest);
        return balances;
    }

    @Test
    void lesDonneesEcoSuiventLeProfilSansToucherAuxAutres() throws Exception {
        UUID account = player.getUniqueId();
        assertEquals(account, manager.dataId(account), "ancien joueur pas encore migré");
        Session session = join();
        UUID nobody = manager.dataId(account);
        assertNotEquals(account, nobody, "sans profil, rien ne doit aller au compte");
        manager.create(session, "Shadow");
        await(() -> session.state == State.READY);
        UUID first = session.account.active;
        assertEquals(first, manager.dataId(account));
        Profile second = addProfile(session, "Frost");
        select(session, second);
        assertEquals(second.getId(), manager.dataId(account));
        assertEquals(first, manager.dataId(first), "un UUID de profil (classements) reste tel quel");

        manager.quit(player);
        assertEquals(second.getId(), manager.dataId(account), "hors ligne : dernier profil sélectionné");
        Session again = join();
        manager.delete(again, second.getId());
        await(() -> again.state == State.WAITING);
        assertEquals(nobody, manager.dataId(account), "le profil supprimé ne reçoit plus rien");
    }

    @Test
    void lArgentEcoBitsNestPasEchangeDeuxFois() throws Exception {
        Map<UUID, Double> balances = economy("EcoBits coins");
        manager.registerDataHandler(new EconomyHandler(5, true));
        Session session = joinAndCreate("Shadow");
        UUID first = session.account.active;
        balances.put(first, 100D);
        Profile second = addProfile(session, "Frost");
        select(session, second);
        assertEquals(100D, balances.get(first), "l'ancien profil garde son argent");
        assertNull(balances.get(second.getId()));
        balances.put(second.getId(), 7D);
        select(session, session.account.find(first));
        assertEquals(100D, balances.get(first));
        assertEquals(7D, balances.get(second.getId()));
    }

    private Modes modes(String... changes) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(new File("src/main/resources/modes.yml"));
        for (int i = 0; i < changes.length; i += 2)
            yaml.set(changes[i], changes[i + 1]);
        return new Modes(yaml, java.util.logging.Logger.getLogger("test"));
    }

    @Test
    void leModeEstEnregistreEtAppliqueSesRegles() throws Exception {
        manager.setModes(modes());
        Session session = join();
        manager.create(session, "Shadow", "ironman");
        await(() -> session.state == State.READY);
        UUID iron = session.account.active;
        assertEquals("ironman", manager.getMode(iron));
        assertTrue(manager.isFeatureBlocked(iron, "bazaar"));
        assertFalse(manager.isFeatureBlocked(iron, "autre"));
        assertTrue(manager.refusesCommand(player, "/pay Bob 5"));
        assertTrue(manager.refusesCommand(player, "/cmi:PAY Bob 5"));
        assertTrue(manager.refusesCommand(player, "/cmi pay Bob 5"));
        assertFalse(manager.refusesCommand(player, "/cmi heal"));
        assertFalse(manager.refusesCommand(player, "/"));
        assertFalse(manager.canShareIsland(iron, UUID.randomUUID()), "Ironman refuse un profil Normal");
        assertFalse(manager.canShareIsland(UUID.randomUUID(), iron), "dans les deux sens");

        Profile normal = addProfile(session, "Frost");
        assertFalse(manager.mayPickup(player, normal.getId()), "objet jeté par son propre profil Normal");
        assertTrue(manager.mayPickup(player, iron));
        select(session, normal);
        assertFalse(manager.isFeatureBlocked(normal.getId(), "bazaar"));
        assertFalse(manager.refusesCommand(player, "/pay Bob 5"));
        assertTrue(manager.mayPickup(player, iron));

        PlayerMock other = newPlayer("Bob");
        manager.join(other);
        await(() -> manager.session(other).state == State.WAITING);
        manager.create(manager.session(other), "Ember", "ironman");
        await(() -> manager.session(other).state == State.READY);
        assertTrue(manager.refusesCommand(player, "/pay bob 5"), "on ne peut pas envoyer d'argent à un Ironman");
        assertFalse(manager.refusesCommand(player, "/msg bob salut"));
        assertTrue(manager.canShareIsland(iron, manager.session(other).account.active), "entre Ironman");
        player.addAttachment(MockBukkit.createMockPlugin(), "novaprofil.modes.bypass", true);
        assertFalse(manager.refusesCommand(player, "/pay bob 5"));
    }

    @Test
    void changerDeModeEstDefinitifEtPeutEtreRefuse() throws Exception {
        manager.setModes(modes());
        Session session = join();
        manager.create(session, "Shadow", "ironman");
        await(() -> session.state == State.READY);
        Profile iron = session.account.profiles.get(0);
        Modes.Mode normal = manager.modes().find("normal");
        assertEquals(java.util.Collections.singletonList(normal), manager.modes().conversions(player, iron));

        boolean[] refuse = {true};
        Bukkit.getPluginManager().registerEvent(ProfileModeEvent.class, new Listener() {
        }, EventPriority.NORMAL, (listener, event) -> ((ProfileModeEvent) event).setCancelled(refuse[0]), MockBukkit.createMockPlugin());
        manager.changeMode(player, session, iron, normal);
        assertEquals("ironman", manager.getMode(iron.getId()));

        refuse[0] = false;
        manager.changeMode(player, session, iron, normal);
        await(() -> "normal".equals(manager.getMode(iron.getId())));
        assertEquals(State.READY, session.state);
        assertTrue(manager.modes().conversions(player, session.account.profiles.get(0)).isEmpty(), "pas de retour");

        manager.quit(player);
        assertEquals("normal", join().account.profiles.get(0).getMode(), "gardé en base");
        manager.delete(manager.session(player), iron.getId());
        await(() -> !manager.getProfile(iron.getId()).isUsable());
        assertEquals("normal", manager.getProfile(iron.getId()).getMode());
    }

    @Test
    void lesReglesDIleSontLibres() throws Exception {
        assertTrue(modes("modes.ironman.island", "ALL").canShareIsland("ironman", "normal"));
        assertFalse(modes("modes.ironman.island", "SOLO").canShareIsland("ironman", "ironman"));
        assertTrue(modes().canShareIsland("ironman", "ironman"));
        assertTrue(modes().canShareIsland("", "mode-retire"), "mode inconnu : mode par défaut");

        YamlConfiguration custom = new YamlConfiguration();
        custom.loadFromString("default: a\nmodes:\n  a: {island: [b, c]}\n  b: {island: [A]}\n  c: {}\n  d: {island: a}\n");
        Modes modes = new Modes(custom, java.util.logging.Logger.getLogger("test"));
        assertTrue(modes.canShareIsland("a", "b"));
        assertTrue(modes.canShareIsland("a", "c"));
        assertFalse(modes.canShareIsland("a", "a"));
        assertFalse(modes.canShareIsland("a", "d"), "les deux doivent accepter");
        assertFalse(modes.canShareIsland("b", "c"));
        assertEquals(4, modes.choices(player).size());
    }

    @Test
    void leMenuFaitChoisirLeMode() throws Exception {
        manager.setModes(modes());
        Session session = join();
        Menus.openCreate(manager, session, "Shadow");
        assertEquals(Material.IRON_CHESTPLATE, session.openMenu.getInventory().getItem(15).getType());
        session.openMenu.click(15, org.bukkit.event.inventory.ClickType.LEFT);
        assertTrue(session.openMenu.getInventory().getItem(11).getItemMeta().getLore().get(0).contains("Ironman"));
        session.openMenu.click(11, org.bukkit.event.inventory.ClickType.LEFT);
        await(() -> session.state == State.READY);
        assertEquals("ironman", manager.getMode(session.account.active));

        Menus.openMain(manager, session);
        session.openMenu.click(10, org.bukkit.event.inventory.ClickType.SHIFT_LEFT);
        session.openMenu.click(11, org.bukkit.event.inventory.ClickType.LEFT);
        await(() -> "normal".equals(manager.getMode(session.account.active)));
    }

    @Test
    void leMenuMontreTousLesModes() throws Exception {
        StringBuilder text = new StringBuilder("menu: {size: 27, cancel-slot: 22}\nmodes:\n");
        for (int i = 0; i < 40; i++)
            text.append("  Mode").append(i).append(": {item: {slot: ").append(i % 5).append(", material: DIRT}}\n");
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text.toString());
        manager.setModes(new Modes(yaml, java.util.logging.Logger.getLogger("test")));
        Session session = join();
        Menus.openCreate(manager, session, "Shadow");
        int icons = 0;
        for (ItemStack item : session.openMenu.getInventory().getContents())
            if (item != null && item.getType() == Material.DIRT)
                icons++;
        assertEquals(40, icons);
    }

    @Test
    void partirPendantUneCreationGardeLInventaire() throws Exception {
        Session session = joinAndCreate("Shadow");
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 4));
        manager.create(session, "Frost");
        assertEquals(State.BUSY, session.state);
        manager.quit(player);
        player.getInventory().clear();
        join();
        assertEquals(4, diamonds());
    }
}
