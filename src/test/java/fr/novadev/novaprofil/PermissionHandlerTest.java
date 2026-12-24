package fr.novadev.novaprofil;

import fr.novadev.novaprofil.data.PermissionHandler;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.Context;
import net.luckperms.api.context.ImmutableContextSet;
import net.luckperms.api.model.data.NodeMap;
import net.luckperms.api.model.user.User;
import net.luckperms.api.model.user.UserManager;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeBuilder;
import net.luckperms.api.node.NodeBuilderRegistry;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.node.types.PermissionNode;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Faux LuckPerms en mémoire : seules les permissions choisies suivent le profil. */
class PermissionHandlerTest {

    private final List<Node> nodes = new ArrayList<>();
    private List<String> patterns = Arrays.asList("shopsword", "quete.*");
    private final PermissionHandler handler = new PermissionHandler(() -> patterns);
    private final Player player = fake(Player.class, (name, args) -> name.equals("getUniqueId") ? new UUID(1, 1) : "P");
    private int saves;

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, BiFunction<String, Object[], Object> answer) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class[]{type}, (proxy, method, args) -> {
            if (method.getName().equals("equals"))
                return proxy == args[0];
            if (method.getName().equals("hashCode"))
                return System.identityHashCode(proxy);
            Object result = answer.apply(method.getName(), args);
            return result == NodeBuilder.class ? proxy : result;
        });
    }

    private static <T extends Node> T node(Class<T> type, String key, boolean value, Long expiry, List<Context> contexts) {
        ImmutableContextSet set = fake(ImmutableContextSet.class, (name, args) -> contexts.iterator());
        return fake(type, (name, args) -> name.equals("getKey") ? key : name.equals("getValue") ? (Object) value
                : name.equals("getExpiry") ? (expiry == null ? null : Instant.ofEpochSecond(expiry)) : name.equals("getContexts") ? set : null);
    }

    private static Context context(String key, String value) {
        return fake(Context.class, (name, args) -> name.equals("getKey") ? key : value);
    }

    private static NodeBuilder<?, ?> builder(String key) {
        boolean[] value = {true};
        Long[] expiry = {null};
        List<Context> contexts = new ArrayList<>();
        return fake(NodeBuilder.class, (name, args) -> {
            switch (name) {
                case "value": value[0] = (Boolean) args[0]; break;
                case "expiry": expiry[0] = (Long) args[0]; break;
                case "withContext": contexts.add(context((String) args[0], (String) args[1])); break;
                default: return node(PermissionNode.class, key, value[0], expiry[0], contexts);
            }
            return NodeBuilder.class;
        });
    }

    @BeforeEach
    void setUp() throws Exception {
        NodeMap data = fake(NodeMap.class, (name, args) -> {
            if (name.equals("add"))
                nodes.add((Node) args[0]);
            else if (name.equals("remove"))
                nodes.remove(args[0]);
            else
                return new ArrayList<>(nodes);
            return null;
        });
        User user = fake(User.class, (name, args) -> data);
        UserManager users = fake(UserManager.class, (name, args) -> {
            if (name.equals("getUser"))
                return user;
            saves++;
            return null;
        });
        NodeBuilderRegistry registry = fake(NodeBuilderRegistry.class, (name, args) -> builder((String) args[0]));
        Method register = LuckPermsProvider.class.getDeclaredMethod("register", LuckPerms.class);
        register.setAccessible(true);
        register.invoke(null, fake(LuckPerms.class, (name, args) -> name.equals("getUserManager") ? users : registry));
    }

    @AfterEach
    void tearDown() throws Exception {
        Method unregister = LuckPermsProvider.class.getDeclaredMethod("unregister");
        unregister.setAccessible(true);
        unregister.invoke(null);
    }

    private void permission(String key) {
        nodes.add(node(PermissionNode.class, key, true, null, Collections.emptyList()));
    }

    private String keys() {
        return nodes.stream().map(Node::getKey).sorted().collect(Collectors.joining(" "));
    }

    @Test
    void laPermissionDeQueteResteSurSonProfil() throws Exception {
        permission("shopsword");
        permission("quete.fin.1");
        permission("shopsword2");
        permission("essentials.fly");
        nodes.add(node(InheritanceNode.class, "quete.grade", true, null, Collections.emptyList()));

        String normal = handler.save(player);
        handler.load(player, null);
        assertEquals("essentials.fly quete.grade shopsword2", keys(), "grades et permissions globales communs");

        permission("quete.ironman");
        String ironman = handler.save(player);
        handler.load(player, normal);
        assertEquals("essentials.fly quete.fin.1 quete.grade shopsword shopsword2", keys());
        handler.load(player, ironman);
        assertEquals("essentials.fly quete.grade quete.ironman shopsword2", keys());
        assertEquals(3, saves);
    }

    @Test
    void valeurDureeEtContexteSontGardes() throws Exception {
        long later = Instant.now().getEpochSecond() + 1000;
        nodes.add(node(PermissionNode.class, "quete.a", false, later, Collections.singletonList(context("world", "ile=1"))));
        nodes.add(node(PermissionNode.class, "quete.b", true, 5L, Collections.emptyList()));
        String saved = handler.save(player);
        nodes.clear();
        handler.load(player, saved);
        assertEquals("quete.a", keys(), "une permission expirée ne revient pas");
        Node back = nodes.get(0);
        assertFalse(back.getValue());
        assertEquals(later, back.getExpiry().getEpochSecond());
        Context context = back.getContexts().iterator().next();
        assertEquals("world ile=1", context.getKey() + " " + context.getValue());
    }

    @Test
    void sansListeRienNeBouge() throws Exception {
        patterns = Collections.emptyList();
        permission("shopsword");
        handler.save(player);
        handler.load(player, null);
        assertEquals("shopsword", keys());
        assertEquals(0, saves);
    }
}
