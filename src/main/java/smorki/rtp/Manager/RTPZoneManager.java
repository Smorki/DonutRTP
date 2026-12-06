package smorki.rtp.Manager;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import smorki.rtp.Hex;
import smorki.rtp.RTP;

public class RTPZoneManager implements Listener {
    private final RTP plugin;
    private final RTPManager rtpManager;
    private final Map<String, RTPZone> rtpZones = new HashMap<>();
    private final Map<String, ZoneGlobalTimer> zoneTimers = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerZone = new ConcurrentHashMap<>();
    private final Random random = new Random();
    private RTPExpansion expansion;

    public RTPZoneManager(RTP plugin, RTPManager rtpManager) {
        this.plugin = plugin;
        this.rtpManager = rtpManager;
        loadRTPZones();
        registerPlaceholderAPI();
        registerEvents();
        startAllZoneTimers();
    }

    private void registerEvents() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    private void registerPlaceholderAPI() {
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            expansion = new RTPExpansion();
            expansion.register();
        }
    }

    private void loadRTPZones() {
        rtpZones.clear();

        ConfigurationSection zonesSection = plugin.getConfig().getConfigurationSection("rtp-zones");
        if (zonesSection == null) {
            return;
        }

        for (String zoneId : zonesSection.getKeys(false)) {
            String path = "rtp-zones." + zoneId;
            if (!plugin.getConfig().getBoolean(path + ".enabled", true)) {
                continue;
            }

            String zoneRegion = plugin.getConfig().getString(path + ".zone-region");
            String zoneWorld = plugin.getConfig().getString(path + ".zone-world");
            List<String> rtpWorlds = plugin.getConfig().getStringList(path + ".rtp-worlds");
            if (zoneRegion == null || zoneWorld == null || rtpWorlds.isEmpty()) {
                continue;
            }

            int cooldownTime = plugin.getConfig().getInt(path + ".cooldown-time", 60);
            int minimumPlayers = plugin.getConfig().getInt(path + ".minimum-players", 1);
            rtpZones.put(zoneId, new RTPZone(zoneId, zoneRegion, zoneWorld, cooldownTime, minimumPlayers, rtpWorlds));
        }
    }

    private void startAllZoneTimers() {
        for (RTPZone zone : rtpZones.values()) {
            if (!zoneTimers.containsKey(zone.getId())) {
                startGlobalTimer(zone);
            }
        }
    }

    private ZoneGlobalTimer startGlobalTimer(RTPZone zone) {
        ZoneGlobalTimer timer = new ZoneGlobalTimer(zone, zone.getCooldownTime());
        zoneTimers.put(zone.getId(), timer);
        timer.task = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> tickZone(timer), 20L, 20L);
        return timer;
    }

    private void tickZone(ZoneGlobalTimer timer) {
        String zoneId = timer.zone.getId();
        if (zoneTimers.get(zoneId) != timer) {
            if (timer.task != null) {
                timer.task.cancel();
            }
            return;
        }

        if (timer.remainingSeconds > 0) {
            timer.remainingSeconds--;
            return;
        }

        timer.remainingSeconds = timer.zone.getCooldownTime();
        for (UUID playerId : timer.playersInZone) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) {
                teleportPlayerFromZone(player, timer.zone);
            }
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        updatePlayerZone(event.getPlayer());
    }

    @EventHandler
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        player.getScheduler().runDelayed(plugin, task -> updatePlayerZone(player), null, 2L);
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }

        // Sadece farklı bir bloğa geçildiğinde kontrol et (yaw/pitch ve blok içi hareketler yok sayılır).
        boolean sameBlock = from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()
                && Objects.equals(from.getWorld(), to.getWorld());
        if (sameBlock) {
            return;
        }

        updatePlayerZone(event.getPlayer());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        String zoneId = playerZone.remove(playerId);
        if (zoneId == null) {
            return;
        }

        ZoneGlobalTimer timer = zoneTimers.get(zoneId);
        if (timer != null) {
            timer.playersInZone.remove(playerId);
        }
    }

    private void updatePlayerZone(Player player) {
        UUID playerId = player.getUniqueId();
        RTPZone zone = getZoneAtLocation(player);
        String newZoneId = zone != null ? zone.getId() : null;
        String oldZoneId = playerZone.get(playerId);

        if (Objects.equals(newZoneId, oldZoneId)) {
            return;
        }

        if (oldZoneId != null) {
            ZoneGlobalTimer oldTimer = zoneTimers.get(oldZoneId);
            if (oldTimer != null) {
                oldTimer.playersInZone.remove(playerId);
            }

            RTPZone oldZone = getRTPZone(oldZoneId);
            sendZoneMessage(player, "messages.zone-leave-message", "&fYou left the &c%zone% Zone&f!",
                    oldZone != null ? oldZone.getZoneRegion() : oldZoneId);
        }

        if (newZoneId == null) {
            playerZone.remove(playerId);
            return;
        }

        playerZone.put(playerId, newZoneId);

        ZoneGlobalTimer timer = zoneTimers.get(newZoneId);
        if (timer == null) {
            timer = startGlobalTimer(zone);
        }

        timer.playersInZone.add(playerId);
        sendZoneMessage(player, "messages.zone-enter-message", "&fYou entered the &c%zone% Zone&f!",
                zone.getZoneRegion());
    }

    private void sendZoneMessage(Player player, String path, String fallback, String zoneName) {
        String message = plugin.getLangConfig().getString(path, fallback);
        if (message == null) {
            return;
        }
        player.sendMessage(Hex.translateAllColorCodes(message.replace("%zone%", zoneName)));
    }

    private void teleportPlayerFromZone(Player player, RTPZone zone) {
        List<String> worlds = zone.getRtpWorlds();
        if (worlds.isEmpty()) {
            return;
        }

        World world = Bukkit.getWorld(worlds.get(random.nextInt(worlds.size())));
        if (world == null) {
            return;
        }

        String path = "rtp-zones." + zone.getId();
        int arenaDistance = plugin.getConfig().getInt(path + ".arena-distance", 10);
        int glowingDuration = plugin.getConfig().getInt(path + ".glowing-duration", 6);

        rtpManager.findSafeLocationAsync(world).thenAccept(center -> {
            if (center != null) {
                findLocationInRadius(player, world, center, arenaDistance, glowingDuration);
            }
        });
    }

    private void findLocationInRadius(Player player, World world, Location center, int radius, int glowingDuration) {
        if (radius <= 0) {
            teleportPlayer(player, center, glowingDuration);
            return;
        }

        for (int attempt = 0; attempt < 20; attempt++) {
            int offsetX = random.nextInt(radius * 2) - radius;
            int offsetZ = random.nextInt(radius * 2) - radius;
            int x = center.getBlockX() + offsetX;
            int z = center.getBlockZ() + offsetZ;
            int y = world.getHighestBlockYAt(x, z) + 1;
            Location location = new Location(world, x + 0.5, y, z + 0.5);

            if (y <= world.getMinHeight() || y >= world.getMaxHeight() || !rtpManager.isLocationSafe(location)) {
                continue;
            }

            teleportPlayer(player, location, glowingDuration);
            return;
        }

        teleportPlayer(player, center, glowingDuration);
    }

    private void teleportPlayer(Player player, Location location, int glowingDuration) {
        player.getScheduler().run(plugin, task -> player.teleportAsync(location).thenAccept(success -> {
            if (!Boolean.TRUE.equals(success)) {
                return;
            }

            String message = plugin.getLangConfig().getString("messages.teleported-message", "&aSuccessfully teleported");
            rtpManager.playSound(player, "teleport_success");
            player.sendMessage(Hex.translateAllColorCodes(message));
            applyGlowingEffect(player, glowingDuration);
        }), null);
    }

    private void applyGlowingEffect(Player player, int glowingDuration) {
        if (glowingDuration <= 0) {
            return;
        }

        player.getScheduler().run(plugin, task -> {
            player.setGlowing(true);
            player.getScheduler().runDelayed(plugin, removeTask -> {
                if (player.isOnline()) {
                    player.setGlowing(false);
                }
            }, null, glowingDuration * 20L);
        }, null);
    }

    public int getRemainingSeconds(String zoneId) {
        ZoneGlobalTimer timer = zoneTimers.get(zoneId);
        return timer != null ? Math.max(0, timer.remainingSeconds) : 0;
    }

    public Map<String, RTPZone> getRTPZones() {
        return rtpZones;
    }

    public RTPZone getRTPZone(String zoneId) {
        return rtpZones.get(zoneId);
    }

    /**
     * WorldGuard sorgusu tek sefer yapılır ve sonuç tüm zone'lar için kullanılır.
     */
    public RTPZone getZoneAtLocation(Player player) {
        if (rtpZones.isEmpty()) {
            return null;
        }

        Location location = player.getLocation();
        World world = location.getWorld();
        if (world == null) {
            return null;
        }

        try {
            RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
            RegionManager regionManager = container.get(BukkitAdapter.adapt(world));
            if (regionManager == null) {
                return null;
            }

            BlockVector3 vector = BukkitAdapter.asBlockVector(location);
            Set<String> regionIds = new HashSet<>();
            for (ProtectedRegion region : regionManager.getApplicableRegions(vector)) {
                regionIds.add(region.getId().toLowerCase(Locale.ROOT));
            }

            if (regionIds.isEmpty()) {
                return null;
            }

            String worldName = world.getName();
            for (RTPZone zone : rtpZones.values()) {
                if (zone.getZoneWorld().equalsIgnoreCase(worldName)
                        && regionIds.contains(zone.getZoneRegion().toLowerCase(Locale.ROOT))) {
                    return zone;
                }
            }
        } catch (Exception ignored) {
            // WorldGuard hazır değilse zone tespiti yapılamaz.
        }

        return null;
    }

    public void reload() {
        for (ZoneGlobalTimer timer : zoneTimers.values()) {
            if (timer.task != null) {
                timer.task.cancel();
            }
        }
        zoneTimers.clear();
        playerZone.clear();

        loadRTPZones();
        startAllZoneTimers();

        if (expansion != null) {
            expansion.unregister();
            expansion = null;
        }
        registerPlaceholderAPI();
    }

    private class RTPExpansion extends PlaceholderExpansion {
        @NotNull
        @Override
        public String getIdentifier() {
            return "donutrtp";
        }

        @NotNull
        @Override
        public String getAuthor() {
            return "Smorki";
        }

        @NotNull
        @Override
        public String getVersion() {
            return plugin.getDescription().getVersion();
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Nullable
        @Override
        public String onPlaceholderRequest(Player player, @NotNull String identifier) {
            if (player == null) {
                return "";
            }

            if (identifier.startsWith("zone_countdown_")) {
                String zoneId = identifier.substring("zone_countdown_".length());
                return String.valueOf(getRemainingSeconds(zoneId));
            }

            if (identifier.startsWith("zone_name_")) {
                String zoneId = identifier.substring("zone_name_".length());
                RTPZone zone = getRTPZone(zoneId);
                return zone != null ? zone.getZoneRegion() : "unknown";
            }

            // WorldGuard'a gitmeden cache'lenen zone bilgisi kullanılır.
            String zoneId = playerZone.get(player.getUniqueId());
            if (identifier.equals("current_zone")) {
                return zoneId != null ? zoneId : "none";
            }

            if (identifier.equals("current_zone_cooldown")) {
                return zoneId != null ? String.valueOf(getRemainingSeconds(zoneId)) : "0";
            }

            return null;
        }
    }

    public static class RTPZone {
        private final String id;
        private final String zoneRegion;
        private final String zoneWorld;
        private final int cooldownTime;
        private final int minimumPlayers;
        private final List<String> rtpWorlds;

        public RTPZone(String id, String zoneRegion, String zoneWorld, int cooldownTime, int minimumPlayers,
                       List<String> rtpWorlds) {
            this.id = id;
            this.zoneRegion = zoneRegion;
            this.zoneWorld = zoneWorld;
            this.cooldownTime = cooldownTime;
            this.minimumPlayers = minimumPlayers;
            this.rtpWorlds = rtpWorlds;
        }

        public String getId() {
            return id;
        }

        public String getZoneRegion() {
            return zoneRegion;
        }

        public String getZoneWorld() {
            return zoneWorld;
        }

        public int getCooldownTime() {
            return cooldownTime;
        }

        public int getMinimumPlayers() {
            return minimumPlayers;
        }

        public List<String> getRtpWorlds() {
            return rtpWorlds;
        }
    }

    private static class ZoneGlobalTimer {
        private final RTPZone zone;
        private final Set<UUID> playersInZone = ConcurrentHashMap.newKeySet();
        private volatile int remainingSeconds;
        private volatile ScheduledTask task;

        ZoneGlobalTimer(RTPZone zone, int remainingSeconds) {
            this.zone = zone;
            this.remainingSeconds = remainingSeconds;
        }
    }
}
