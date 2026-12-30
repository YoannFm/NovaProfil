package fr.novadev.novaprofil.data;

import fr.novadev.novaprofil.api.Profile;
import fr.novadev.novaprofil.api.ProfileAPI;
import fr.novadev.novaprofil.api.ProfileEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuroraProfilesTest {

    /** Mêmes méthodes que celle d'Aurora. */
    interface Provider {
        UUID getActiveProfile(UUID player);

        UUID getLegacyProfile(UUID player);

        String getName(UUID profile);

        boolean isDeleted(UUID profile);
    }

    @Test
    void answersFromNovaProfil() {
        UUID account = UUID.randomUUID(), other = UUID.randomUUID(), gone = UUID.randomUUID(), joining = UUID.randomUUID();
        ProfileAPI api = (ProfileAPI) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ProfileAPI.class}, (proxy, method, args) -> {
            if (method.getName().equals("getActiveProfile"))
                return args[0].equals(account) ? profile(other, account, Profile.State.ACTIVE) : null;
            if (method.getName().equals("getSelectedProfile"))
                return args[0].equals(joining) ? profile(other, joining, Profile.State.ACTIVE)
                        : args[0].equals(gone) ? profile(gone, gone, Profile.State.DELETED) : null;
            if (args[0].equals(account))
                return profile(account, account, Profile.State.ACTIVE);
            return args[0].equals(gone) ? profile(gone, account, Profile.State.DELETED) : null;
        });
        Provider provider = (Provider) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Provider.class}, AuroraProfiles.provider(api));

        assertEquals(other, provider.getActiveProfile(account));
        assertNull(provider.getActiveProfile(other));
        assertEquals(other, provider.getActiveProfile(joining), "connu avant d'être chargé");
        assertNull(provider.getActiveProfile(gone), "jamais un profil supprimé");
        assertEquals(account, provider.getLegacyProfile(account));
        assertNull(provider.getLegacyProfile(other));
        assertNull(provider.getLegacyProfile(gone), "supprimé, ses données seraient effacées avec lui");
        assertEquals("Test", provider.getName(account));
        assertNull(provider.getName(other));
        assertTrue(provider.isDeleted(gone));
        assertFalse(provider.isDeleted(account));
        assertFalse(provider.isDeleted(UUID.randomUUID()), "un profil inconnu n'est jamais effacé");
    }

    /** Un UserManager en panne. */
    public static class Broken {
        public void change(UUID player, UUID profile) {
            throw new IllegalStateException("panne simulée");
        }

        public void remove(UUID player, UUID profile) {
            throw new IllegalStateException("panne simulée");
        }
    }

    @Test
    void aFailedSwitchKicksThePlayer() throws Exception {
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        Plugin plugin = (Plugin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Plugin.class}, (proxy, method, args) -> quiet);
        List<UUID> kicked = new ArrayList<>();
        AuroraProfiles profiles = new AuroraProfiles(plugin, new Broken(), Broken.class.getMethod("change", UUID.class, UUID.class),
                Broken.class.getMethod("remove", UUID.class, UUID.class), kicked::add);
        UUID account = UUID.randomUUID();
        profiles.onProfile(new ProfileEvent(ProfileEvent.Type.DELETE, profile(account, account, Profile.State.DELETED)));
        assertTrue(kicked.isEmpty(), "une suppression ratée ne gêne pas le joueur");
        profiles.onProfile(new ProfileEvent(ProfileEvent.Type.LOAD, profile(account, account, Profile.State.ACTIVE)));
        assertEquals(Collections.singletonList(account), kicked);
    }

    private static Profile profile(UUID id, UUID account, Profile.State state) {
        return new Profile(id, account, "Test", 0, state, 0);
    }
}
