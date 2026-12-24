package fr.novadev.novaprofil;

import fr.novadev.novaprofil.api.Profile;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Accès SQL (SQLite, MySQL, MariaDB). Une seule connexion, utilisée par un seul thread :
 * les écritures d'un joueur restent dans l'ordre.
 */
final class Storage implements AutoCloseable {

    /** Le compte est désormais tenu par un autre serveur : ne rien écrire. */
    static final class LockLostException extends SQLException {
        LockLostException(UUID account) {
            super("Le compte " + account + " n'est plus verrouillé par ce serveur");
        }
    }

    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private final String url;
    private final String user;
    private final String password;
    private final String server;
    private final long lockMillis;
    private Connection connection;

    Storage(String url, String user, String password, String server, long lockMillis) {
        this.url = url;
        this.user = user;
        this.password = password;
        this.server = server;
        this.lockMillis = lockMillis;
    }

    void init() throws SQLException {
        tx(c -> {
            String options = url.startsWith("jdbc:sqlite") ? "" : " DEFAULT CHARSET=utf8mb4";
            try (Statement st = c.createStatement()) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS novaprofil_accounts (id CHAR(36) NOT NULL PRIMARY KEY, "
                        + "name VARCHAR(64) NOT NULL, legacy INT NOT NULL, active CHAR(36), live CHAR(36), "
                        + "locked_by VARCHAR(64), locked_until BIGINT NOT NULL)" + options);
                // Une ligne n'est jamais effacée, même purgée : c'est ce qui empêche de réutiliser un UUID.
                st.executeUpdate("CREATE TABLE IF NOT EXISTS novaprofil_profiles (account CHAR(36) NOT NULL, "
                        + "id CHAR(36) NOT NULL, name VARCHAR(64) NOT NULL, created_at BIGINT NOT NULL, "
                        + "state VARCHAR(16) NOT NULL, deleted_at BIGINT NOT NULL, PRIMARY KEY (account, id), UNIQUE (id))" + options);
                st.executeUpdate("CREATE TABLE IF NOT EXISTS novaprofil_data (profile CHAR(36) NOT NULL, "
                        + "data_key VARCHAR(64) NOT NULL, content MEDIUMTEXT NOT NULL, PRIMARY KEY (profile, data_key))" + options);
                st.executeUpdate("CREATE TABLE IF NOT EXISTS novaprofil_logs (id CHAR(36) NOT NULL PRIMARY KEY, "
                        + "created_at BIGINT NOT NULL, server VARCHAR(64) NOT NULL, action VARCHAR(32) NOT NULL, "
                        + "actor VARCHAR(64) NOT NULL, account CHAR(36), profile CHAR(36), detail TEXT)" + options);
                addModeColumn(st);
            }
            return null;
        });
    }

    /** Bases créées avant l'arrivée des modes. */
    private static void addModeColumn(Statement st) throws SQLException {
        String probe = "SELECT mode FROM novaprofil_profiles WHERE 1 = 0";
        try {
            st.executeQuery(probe).close();
        } catch (SQLException missing) {
            try {
                st.executeUpdate("ALTER TABLE novaprofil_profiles ADD COLUMN mode VARCHAR(32) NOT NULL DEFAULT ''");
            } catch (SQLException error) {
                // Un autre serveur du réseau vient peut-être de l'ajouter ; sinon cette lecture échoue aussi.
                st.executeQuery(probe).close();
            }
        }
    }

    /** Charge tous les comptes, ou un seul si {@code only} n'est pas null. */
    Map<UUID, Account> read(UUID only) throws SQLException {
        return tx(c -> read(c, only));
    }

    private static Map<UUID, Account> read(Connection c, UUID only) throws SQLException {
        Map<UUID, Account> accounts = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT id, name, legacy, active, live FROM novaprofil_accounts"
                + (only == null ? "" : " WHERE id = ?"))) {
            if (only != null)
                ps.setString(1, only.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID id = UUID.fromString(rs.getString(1));
                    accounts.put(id, new Account(id, rs.getString(2), rs.getInt(3) == 1, uuid(rs.getString(4)), uuid(rs.getString(5))));
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT account, id, name, created_at, state, deleted_at, mode FROM novaprofil_profiles"
                + (only == null ? "" : " WHERE account = ?") + " ORDER BY created_at, id")) {
            if (only != null)
                ps.setString(1, only.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Account account = accounts.get(UUID.fromString(rs.getString(1)));
                    if (account != null)
                        account.profiles.add(new Profile(UUID.fromString(rs.getString(2)), account.id, rs.getString(3),
                                rs.getLong(4), Profile.State.valueOf(rs.getString(5)), rs.getLong(6), rs.getString(7)));
                }
            }
        }
        return accounts;
    }

    /** Verrouille le compte pour ce serveur et le lit, ou renvoie null s'il est tenu par un autre serveur. */
    Account open(UUID id, String name, boolean legacy) throws SQLException {
        return tx(c -> {
            if (read(c, id).isEmpty())
                update(c, "INSERT INTO novaprofil_accounts (id, name, legacy, locked_until) VALUES (?, ?, ?, 0)", id, name, legacy ? 1 : 0);
            // shortcut: horloge locale, les serveurs d'un réseau doivent être à l'heure (NTP) à moins de lock-seconds près.
            long now = System.currentTimeMillis();
            int locked = update(c, "UPDATE novaprofil_accounts SET name = ?, locked_by = ?, locked_until = ? "
                    + "WHERE id = ? AND (locked_by IS NULL OR locked_by = ? OR locked_until < ?)", name, server, now + lockMillis, id, server, now);
            return locked == 0 ? null : read(c, id).get(id);
        });
    }

    /** Prolonge les verrous et renvoie les comptes perdus. */
    List<UUID> renew(Collection<UUID> accounts) throws SQLException {
        return tx(c -> {
            List<UUID> lost = new ArrayList<>();
            for (UUID account : accounts)
                if (!extendLock(c, account))
                    lost.add(account);
            return lost;
        });
    }

    void release(UUID account) throws SQLException {
        tx(c -> update(c, "UPDATE novaprofil_accounts SET locked_by = NULL, locked_until = 0 WHERE id = ? AND locked_by = ?", account, server));
    }

    void create(Profile profile, String actor) throws SQLException {
        tx(c -> {
            requireLock(c, profile.getAccount());
            update(c, "INSERT INTO novaprofil_profiles (account, id, name, created_at, state, deleted_at, mode) VALUES (?, ?, ?, ?, ?, 0, ?)",
                    profile.getAccount(), profile.getId(), profile.getName(), profile.getCreatedAt(), profile.getState().name(), profile.getMode());
            log(c, "CREATE", actor, profile.getAccount(), profile.getId(), profile.getName() + " [" + profile.getMode() + "]");
            return null;
        });
    }

    void setMode(Profile profile, String mode, String actor) throws SQLException {
        tx(c -> {
            requireLock(c, profile.getAccount());
            update(c, "UPDATE novaprofil_profiles SET mode = ? WHERE id = ?", mode, profile.getId());
            log(c, "MODE", actor, profile.getAccount(), profile.getId(), profile.getMode() + " -> " + mode);
            return null;
        });
    }

    /**
     * Écrit les données de l'ancien profil, sélectionne le nouveau et lit ses données, en une seule transaction.
     * Peut être rejoué sans risque si on ignore si la précédente tentative a abouti.
     */
    Map<String, String> activate(UUID account, UUID target, Map<UUID, Map<String, String>> snapshots, String actor) throws SQLException {
        return tx(c -> {
            requireLock(c, account);
            write(c, snapshots);
            update(c, "UPDATE novaprofil_accounts SET active = ? WHERE id = ?", target, account);
            log(c, "SELECT", actor, account, target, null);
            return data(c, target);
        });
    }

    Map<String, String> data(UUID profile) throws SQLException {
        return tx(c -> data(c, profile));
    }

    private static Map<String, String> data(Connection c, UUID profile) throws SQLException {
        Map<String, String> data = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT data_key, content FROM novaprofil_data WHERE profile = ?")) {
            ps.setString(1, profile.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next())
                    data.put(rs.getString(1), rs.getString(2));
            }
        }
        return data;
    }

    void setLive(UUID account, UUID profile) throws SQLException {
        tx(c -> {
            requireLock(c, account);
            return update(c, "UPDATE novaprofil_accounts SET live = ? WHERE id = ?", profile, account);
        });
    }

    void save(UUID account, Map<UUID, Map<String, String>> snapshots) throws SQLException {
        tx(c -> {
            requireLock(c, account);
            write(c, snapshots);
            return null;
        });
    }

    void delete(Profile profile, long now, Map<UUID, Map<String, String>> snapshots, String actor) throws SQLException {
        tx(c -> {
            requireLock(c, profile.getAccount());
            write(c, snapshots);
            update(c, "UPDATE novaprofil_profiles SET state = 'DELETED', deleted_at = ? WHERE id = ?", now, profile.getId());
            update(c, "UPDATE novaprofil_accounts SET active = NULL WHERE id = ? AND active = ?", profile.getAccount(), profile.getId());
            log(c, "DELETE", actor, profile.getAccount(), profile.getId(), profile.getName());
            return null;
        });
    }

    int countPurgeable(long deletedBefore) throws SQLException {
        return tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM novaprofil_profiles WHERE state = 'DELETED' AND deleted_at < ?")) {
                ps.setLong(1, deletedBefore);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    int purge(long deletedBefore, long logsBefore, String actor) throws SQLException {
        return tx(c -> {
            update(c, "DELETE FROM novaprofil_data WHERE profile IN "
                    + "(SELECT id FROM novaprofil_profiles WHERE state <> 'ACTIVE' AND deleted_at < ?)", deletedBefore);
            int purged = update(c, "UPDATE novaprofil_profiles SET state = 'PURGED', name = '' WHERE state = 'DELETED' AND deleted_at < ?", deletedBefore);
            update(c, "DELETE FROM novaprofil_logs WHERE created_at < ?", logsBefore);
            log(c, "PURGE", actor, null, null, purged + " profil(s)");
            return purged;
        });
    }

    void log(String action, String actor, UUID account, UUID profile, String detail) throws SQLException {
        tx(c -> {
            log(c, action, actor, account, profile, detail);
            return null;
        });
    }

    private void log(Connection c, String action, String actor, UUID account, UUID profile, String detail) throws SQLException {
        update(c, "INSERT INTO novaprofil_logs (id, created_at, server, action, actor, account, profile, detail) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), System.currentTimeMillis(), server, action, actor, account, profile, detail);
    }

    private static void write(Connection c, Map<UUID, Map<String, String>> snapshots) throws SQLException {
        for (Map.Entry<UUID, Map<String, String>> snapshot : snapshots.entrySet())
            for (Map.Entry<String, String> data : snapshot.getValue().entrySet())
                update(c, "REPLACE INTO novaprofil_data (profile, data_key, content) VALUES (?, ?, ?)",
                        snapshot.getKey(), data.getKey(), data.getValue());
    }

    private boolean extendLock(Connection c, UUID account) throws SQLException {
        return update(c, "UPDATE novaprofil_accounts SET locked_until = ? WHERE id = ? AND locked_by = ?",
                System.currentTimeMillis() + lockMillis, account, server) == 1;
    }

    private void requireLock(Connection c, UUID account) throws SQLException {
        if (!extendLock(c, account))
            throw new LockLostException(account);
    }

    private static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++)
                ps.setObject(i + 1, args[i] instanceof UUID ? args[i].toString() : args[i]);
            return ps.executeUpdate();
        }
    }

    private static UUID uuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private synchronized <T> T tx(Work<T> work) throws SQLException {
        if (connection == null || !connection.isValid(5)) {
            close();
            connection = DriverManager.getConnection(url, user, password);
            connection.setAutoCommit(false);
        }
        try {
            T result = work.run(connection);
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException error) {
            try {
                connection.rollback();
            } catch (SQLException rollbackError) {
                error.addSuppressed(rollbackError);
                close();
            }
            throw error;
        }
    }

    @Override
    public synchronized void close() {
        if (connection == null)
            return;
        try {
            connection.close();
        } catch (SQLException ignored) {
            // La connexion est déjà morte.
        }
        connection = null;
    }
}
