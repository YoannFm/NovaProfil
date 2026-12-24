package fr.novadev.novaprofil;

import fr.novadev.novaprofil.api.Profile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StorageTest {

    @TempDir
    Path dir;
    private final UUID player = UUID.randomUUID();
    private Storage a;
    private Storage b;

    @BeforeEach
    void setUp() throws SQLException {
        a = storage("a", 60_000);
        b = storage("b", 60_000);
        a.init();
    }

    @AfterEach
    void tearDown() {
        a.close();
        b.close();
    }

    private Storage storage(String server, long lock) {
        return new Storage("jdbc:sqlite:" + dir.resolve("t.db"), "", "", server, lock);
    }

    private Profile profile(String name) {
        return new Profile(UUID.randomUUID(), player, name, 1, Profile.State.ACTIVE, 0);
    }

    @Test
    void unCompteNEstOuvertQueSurUnServeur() throws SQLException {
        assertNotNull(a.open(player, "P", false));
        assertNull(b.open(player, "P", false));
        a.release(player);
        assertNotNull(b.open(player, "P", false));
        // L'ancien serveur ne peut plus écrire par-dessus.
        assertThrows(Storage.LockLostException.class, () -> a.save(player, Collections.emptyMap()));
        assertEquals(Collections.singletonList(player), a.renew(Collections.singletonList(player)));
    }

    @Test
    void unVerrouExpireEstRepris() throws Exception {
        Storage crashed = storage("crash", 1);
        assertNotNull(crashed.open(player, "P", false));
        crashed.close();
        Thread.sleep(20);
        assertNotNull(a.open(player, "P", false));
    }

    @Test
    void unUuidPurgeNEstJamaisReutilise() throws SQLException {
        a.open(player, "P", false);
        Profile profile = profile("Shadow");
        a.create(profile, "test");
        a.delete(profile, 100, Collections.singletonMap(profile.getId(), Collections.singletonMap("player", "x")), "test");
        assertEquals(0, a.countPurgeable(100));
        assertEquals("x", a.data(profile.getId()).get("player"));

        assertEquals(1, a.purge(101, 0, "test"));
        assertTrue(a.data(profile.getId()).isEmpty());
        assertEquals(Profile.State.PURGED, a.read(player).get(player).find(profile.getId()).getState());
        assertThrows(SQLException.class, () -> a.create(profile, "test"));
    }

    @Test
    void uneAncienneBaseRecoitLesModesSansRienPerdre() throws SQLException {
        String url = "jdbc:sqlite:" + dir.resolve("old.db");
        try (Connection c = DriverManager.getConnection(url); Statement st = c.createStatement()) {
            st.executeUpdate("CREATE TABLE novaprofil_accounts (id CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(64) NOT NULL, "
                    + "legacy INT NOT NULL, active CHAR(36), live CHAR(36), locked_by VARCHAR(64), locked_until BIGINT NOT NULL)");
            st.executeUpdate("CREATE TABLE novaprofil_profiles (account CHAR(36) NOT NULL, id CHAR(36) NOT NULL, name VARCHAR(64) NOT NULL, "
                    + "created_at BIGINT NOT NULL, state VARCHAR(16) NOT NULL, deleted_at BIGINT NOT NULL, PRIMARY KEY (account, id), UNIQUE (id))");
            st.executeUpdate("INSERT INTO novaprofil_accounts VALUES ('" + player + "', 'P', 0, NULL, NULL, NULL, 0)");
            st.executeUpdate("INSERT INTO novaprofil_profiles VALUES ('" + player + "', '" + player + "', 'Shadow', 1, 'ACTIVE', 0)");
        }
        try (Storage old = new Storage(url, "", "", "a", 60_000)) {
            old.init();
            old.init();
            Profile profile = old.open(player, "P", false).find(player);
            assertEquals("Shadow", profile.getName());
            assertEquals("", profile.getMode());
            old.setMode(profile, "ironman", "test");
            assertEquals("ironman", old.read(player).get(player).find(player).getMode());
        }
    }

    @Test
    void laPurgeNeToucheQueLesProfilsSupprimes() throws SQLException {
        a.open(player, "P", false);
        Profile kept = profile("Frost");
        a.create(kept, "test");
        a.save(player, Collections.singletonMap(kept.getId(), Collections.singletonMap("player", "x")));
        assertEquals(0, a.purge(Long.MAX_VALUE, 0, "test"));
        assertEquals("x", a.data(kept.getId()).get("player"));
    }
}
