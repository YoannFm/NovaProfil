package fr.novadev.novaprofil.data;

import fr.novadev.novaprofil.api.ProfileDataHandler;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.Context;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeBuilder;
import net.luckperms.api.node.NodeType;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Permissions choisies dans data.permissions. LuckPerms les range par compte, donc elles sont échangées. Jamais les grades. */
public final class PermissionHandler implements ProfileDataHandler {

    private final Supplier<List<String>> patterns;

    public PermissionHandler(Supplier<List<String>> patterns) {
        this.patterns = patterns;
    }

    @Override
    public String key() {
        return "permissions";
    }

    @Override
    public boolean external() {
        return true;
    }

    @Override
    public String save(Player player) {
        List<Map<String, Object>> saved = new ArrayList<>();
        for (Node node : separated(user(player))) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", node.getKey());
            entry.put("value", node.getValue());
            if (node.getExpiry() != null)
                entry.put("expiry", node.getExpiry().getEpochSecond());
            List<String> contexts = new ArrayList<>();
            for (Context context : node.getContexts())
                contexts.add(context.getKey() + "=" + context.getValue());
            entry.put("contexts", contexts);
            saved.add(entry);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("nodes", saved);
        return yaml.saveToString();
    }

    @Override
    public void load(Player player, String data) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        if (data != null)
            yaml.loadFromString(data);
        List<Node> wanted = new ArrayList<>();
        for (Map<?, ?> entry : yaml.getMapList("nodes")) {
            NodeBuilder<?, ?> builder = Node.builder((String) entry.get("key")).value((Boolean) entry.get("value"));
            if (entry.get("expiry") != null) {
                long expiry = ((Number) entry.get("expiry")).longValue();
                if (expiry <= Instant.now().getEpochSecond())
                    continue;
                builder.expiry(expiry);
            }
            for (Object context : (List<?>) entry.get("contexts")) {
                String[] parts = ((String) context).split("=", 2);
                builder.withContext(parts[0], parts[1]);
            }
            wanted.add(builder.build());
        }

        LuckPerms luckPerms = LuckPermsProvider.get();
        User user = user(player);
        List<Node> current = separated(user);
        if (current.isEmpty() && wanted.isEmpty())
            return;
        current.forEach(user.data()::remove);
        wanted.forEach(user.data()::add);
        // shortcut: écrit sans attendre, un arrêt brutal dans la seconde laisserait les permissions de l'ancien profil ; attendre ce futur si ça arrive
        luckPerms.getUserManager().saveUser(user);
    }

    private List<Node> separated(User user) {
        List<Pattern> accepted = new ArrayList<>();
        for (String pattern : patterns.get())
            accepted.add(Pattern.compile(("\\Q" + pattern + "\\E").replace("*", "\\E.*\\Q"), Pattern.CASE_INSENSITIVE));
        List<Node> nodes = new ArrayList<>();
        for (Node node : user.data().toCollection())
            if (NodeType.PERMISSION.matches(node) && accepted.stream().anyMatch(pattern -> pattern.matcher(node.getKey()).matches()))
                nodes.add(node);
        return nodes;
    }

    private static User user(Player player) {
        User user = LuckPermsProvider.get().getUserManager().getUser(player.getUniqueId());
        if (user == null)
            throw new IllegalStateException("LuckPerms n'a pas chargé " + player.getName());
        return user;
    }
}
