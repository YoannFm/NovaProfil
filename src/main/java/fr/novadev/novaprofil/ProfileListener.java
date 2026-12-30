package fr.novadev.novaprofil;

import fr.novadev.novaprofil.Session.State;
import fr.novadev.novaprofil.api.Profile;
import org.bukkit.NamespacedKey;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Objects;
import java.util.UUID;

/** Connexions, clics dans les menus, et blocage des joueurs sans profil chargé. */
final class ProfileListener implements Listener {

    private final SessionManager manager;
    /** Profil qui a jeté un objet au sol. Le joueur ne suffit pas : il peut changer de profil et le ramasser. */
    private final NamespacedKey thrower;

    ProfileListener(Plugin plugin, SessionManager manager) {
        this.manager = manager;
        this.thrower = new NamespacedKey(plugin, "thrower");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED)
            manager.preload(event.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        manager.join(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        manager.quit(event.getPlayer());
    }

    // ---------------------------------------------------------------- menus

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof Menus.Menu)) {
            block(event.getWhoClicked(), event);
            return;
        }
        event.setCancelled(true);
        Session session = manager.session((Player) event.getWhoClicked());
        if (session != null && session.openMenu == holder)
            // Tick suivant : Bukkit interdit d'ouvrir un inventaire pendant un clic.
            manager.main(session.player, () -> {
                if (session.openMenu == holder)
                    ((Menus.Menu) holder).click(event.getRawSlot(), event.getClick());
            });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Menus.Menu)
            event.setCancelled(true);
        else
            block(event.getWhoClicked(), event);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        Session session = manager.session((Player) event.getPlayer());
        if (!(holder instanceof Menus.Menu) || session == null || session.openMenu != holder)
            return;
        session.openMenu = null;
        manager.main(session.player, () -> {
            // Fermer le menu ne permet pas de jouer sans profil.
            if (session.state == State.WAITING && session.openMenu == null && !session.naming && session.player.isOnline())
                Menus.openMain(manager, session);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onOpen(InventoryOpenEvent event) {
        if (!(event.getInventory().getHolder() instanceof Menus.Menu))
            block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Session session = manager.session(event.getPlayer());
        if (session == null || !session.naming) {
            block(event.getPlayer(), event);
            return;
        }
        event.setCancelled(true);
        String name = event.getMessage().trim();
        manager.main(session.player, () -> {
            if (!session.naming || (session.state != State.READY && session.state != State.WAITING))
                return;
            if (name.equalsIgnoreCase("annuler")) {
                session.naming = false;
                Menus.openMain(manager, session);
                return;
            }
            String problem = manager.checkName(session, name);
            if (problem != null) {
                manager.send(session.player, problem);
                return;
            }
            session.naming = false;
            Menus.openCreate(manager, session, name);
        });
    }

    // ---------------------------------------------------------------- blocage

    private void block(Entity entity, Cancellable event) {
        if (entity instanceof Player && manager.isBlocked((Player) entity))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!manager.isBlocked(event.getPlayer())) {
            if (manager.refusesCommand(event.getPlayer(), event.getMessage()))
                event.setCancelled(true);
            return;
        }
        String command = event.getMessage().substring(1).split(" ", 2)[0].toLowerCase();
        if (command.equals("profile") || command.equals("profil") || command.equals("profiles"))
            return;
        event.setCancelled(true);
        manager.send(event.getPlayer(), "not-ready");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to != null && (from.getX() != to.getX() || from.getZ() != to.getZ() || from.getY() < to.getY()))
            block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent event) {
        block(event.getEntity(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAttack(EntityDamageByEntityEvent event) {
        block(attacker(event), event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCombat(EntityDamageByEntityEvent event) {
        Entity attacker = attacker(event);
        if (!(event.getEntity() instanceof Player) || !(attacker instanceof Player) || attacker == event.getEntity())
            return;
        for (Entity fighter : new Entity[]{attacker, event.getEntity()}) {
            Session session = manager.session((Player) fighter);
            if (session != null)
                session.lastCombat = System.currentTimeMillis();
        }
    }

    private static Entity attacker(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (damager instanceof Projectile && ((Projectile) damager).getShooter() instanceof Entity)
            return (Entity) ((Projectile) damager).getShooter();
        return damager;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTarget(EntityTargetEvent event) {
        block(event.getTarget(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFood(FoodLevelChangeEvent event) {
        block(event.getEntity(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onShoot(EntityShootBowEvent event) {
        block(event.getEntity(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent event) {
        block(event.getEntity(), event);
        String from = thrower(event.getItem());
        if (from != null && event.getEntity() instanceof Player
                && !manager.mayPickup((Player) event.getEntity(), UUID.fromString(from)))
            event.setCancelled(true);
    }

    private String thrower(Item item) {
        return item.getPersistentDataContainer().get(thrower, PersistentDataType.STRING);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDropped(PlayerDropItemEvent event) {
        Profile profile = manager.getActiveProfile(event.getPlayer().getUniqueId());
        if (profile != null && manager.modes().enabled)
            event.getItemDrop().getPersistentDataContainer().set(thrower, PersistentDataType.STRING, profile.getId().toString());
    }

    /** Sinon l'objet d'un autre profil passerait dans une pile que le joueur a le droit de ramasser. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onMerge(ItemMergeEvent event) {
        if (manager.modes().enabled && !Objects.equals(thrower(event.getEntity()), thrower(event.getTarget())))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onConsume(PlayerItemConsumeEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onExperience(PlayerExpChangeEvent event) {
        if (manager.isBlocked(event.getPlayer()))
            event.setAmount(0);
    }
}
