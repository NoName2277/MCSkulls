package me.noname.mcskulls;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.sql.*;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SkullApi {

    private static final String TABLE = "mcskulls_players";

    private final Main plugin;
    private final boolean mysql;
    private final String url;
    private final String login;
    private final String password;

    private Connection connection;

    private final Map<UUID, Boolean> skullCache = new ConcurrentHashMap<>();

    public SkullApi(String path, Main plugin) throws SQLException {
        this.plugin = plugin;

        this.mysql = plugin.getConfig().getBoolean("Mysql", false);
        this.login = plugin.getConfig().getString("User");
        this.password = plugin.getConfig().getString("Password");
        String database = plugin.getConfig().getString("Database");
        String host = plugin.getConfig().getString("Host");


        if (mysql) {
            this.url = "jdbc:mysql://" + host + ":3306/" + database;
        } else {
            this.url = "jdbc:sqlite:" + path;
        }

        connect();

        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " (" +
                    "uuid VARCHAR(36) PRIMARY KEY, " +
                    "username VARCHAR(16) NOT NULL, " +
                    "skull BOOLEAN NOT NULL DEFAULT FALSE, " +
                    "dead BOOLEAN NOT NULL DEFAULT FALSE)");
        }
    }

    private void connect() throws SQLException {
        if (mysql) {
            connection = DriverManager.getConnection(url, login, password);
        } else {
            connection = DriverManager.getConnection(url);
        }
    }

    /** Zwraca zywe polaczenie, w razie potrzeby laczy sie ponownie (np. po wait_timeout w MySQL). */
    private Connection con() throws SQLException {
        if (connection == null || connection.isClosed() || !connection.isValid(2)) {
            connect();
        }
        return connection;
    }

    public void closeCon() throws SQLException {
        skullCache.clear();
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }

    public boolean playerExists(OfflinePlayer player) throws SQLException {
        try (PreparedStatement ps = con().prepareStatement("SELECT 1 FROM " + TABLE + " WHERE uuid = ?")) {
            ps.setString(1, player.getUniqueId().toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public void addPlayer(OfflinePlayer player) throws SQLException {
        try (PreparedStatement ps = con().prepareStatement("INSERT INTO " + TABLE + " (uuid, username) VALUES (?, ?)")) {
            ps.setString(1, player.getUniqueId().toString());
            ps.setString(2, player.getName() == null ? "unknown" : player.getName());
            ps.executeUpdate();
        }
    }

    private void ensurePlayer(OfflinePlayer player) throws SQLException {
        if (!playerExists(player)) {
            addPlayer(player);
        }
    }

    public boolean isPlayerDead(OfflinePlayer player) throws SQLException {
        try (PreparedStatement ps = con().prepareStatement("SELECT dead FROM " + TABLE + " WHERE uuid = ?")) {
            ps.setString(1, player.getUniqueId().toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean("dead");
            }
        }
    }

    public void markPlayerDead(OfflinePlayer player) throws SQLException {
        setDead(player, true);
    }

    public void unmarkPlayerDead(OfflinePlayer player) throws SQLException {
        if (!playerExists(player)) {
            return;
        }
        setDead(player, false);
    }

    private void setDead(OfflinePlayer player, boolean dead) throws SQLException {
        ensurePlayer(player);
        try (PreparedStatement ps = con().prepareStatement("UPDATE " + TABLE + " SET dead = ? WHERE uuid = ?")) {
            ps.setBoolean(1, dead);
            ps.setString(2, player.getUniqueId().toString());
            ps.executeUpdate();
        }
    }

    public void setPlayerSkull(OfflinePlayer player, boolean skull) throws SQLException {
        ensurePlayer(player);
        try (PreparedStatement ps = con().prepareStatement("UPDATE " + TABLE + " SET skull = ? WHERE uuid = ?")) {
            ps.setBoolean(1, skull);
            ps.setString(2, player.getUniqueId().toString());
            ps.executeUpdate();
        }
        skullCache.put(player.getUniqueId(), skull);
    }

    public boolean getPlayerSkull(OfflinePlayer player) throws SQLException {
        try (PreparedStatement ps = con().prepareStatement("SELECT skull FROM " + TABLE + " WHERE uuid = ?")) {
            ps.setString(1, player.getUniqueId().toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean("skull");
            }
        }
    }

    /** Korzysta z cache, wiec jest bezpieczne do wolania z placeholdera. */
    public boolean hasSkull(OfflinePlayer player) {
        Boolean cached = skullCache.get(player.getUniqueId());
        if (cached != null) {
            return cached;
        }
        try {
            boolean value = getPlayerSkull(player);
            skullCache.put(player.getUniqueId(), value);
            return value;
        } catch (SQLException e) {
            plugin.getLogger().severe("Blad SQL (hasSkull): " + e.getMessage());
            return false;
        }
    }

    public String tab(OfflinePlayer player) {
        return hasSkull(player) ? "§f☠" : " ";
    }

    public void giveSkull(OfflinePlayer player) throws SQLException {
        setPlayerSkull(player, true);
        if (player.isOnline()) {
            updateTabList(player.getPlayer());
        }
    }

    public void removeSkull(OfflinePlayer player) throws SQLException {
        setPlayerSkull(player, false);
        if (player.isOnline()) {
            updateTabList(player.getPlayer());
        }
    }

    public void updateTabList(Player player) {
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();

        Team current = scoreboard.getEntryTeam(player.getName());
        if (current != null && !current.getName().startsWith("mcs_")) {
            return;
        }

        Team skullTeam = getOrCreateTeam(scoreboard, "mcs_skull", " §f☠");
        Team plainTeam = getOrCreateTeam(scoreboard, "mcs_plain", "");

        (hasSkull(player) ? skullTeam : plainTeam).addEntry(player.getName());
    }

    private Team getOrCreateTeam(Scoreboard scoreboard, String name, String suffix) {
        Team team = scoreboard.getTeam(name);
        if (team == null) {
            team = scoreboard.registerNewTeam(name);
            team.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.ALWAYS);
            team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
            team.setOption(Team.Option.DEATH_MESSAGE_VISIBILITY, Team.OptionStatus.NEVER);
        }
        team.setSuffix(suffix);
        return team;
    }
}