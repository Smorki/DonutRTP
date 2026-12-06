package smorki.rtp.Manager;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import smorki.rtp.Hex;
import smorki.rtp.RTP;

public class RTPManager {
    private final RTP plugin;
    private final Random random = new Random();
    private final Map<String, Map<UUID, Long>> cooldowns = new ConcurrentHashMap<>();
    private final Map<String, String> worldRegionCache = new HashMap<>();
    private final RTPZoneManager zoneManager;

    public RTPManager(RTP plugin) {
        this.plugin = plugin;
        zoneManager = new RTPZoneManager(plugin, this);
        loadWorldRegionCache();
    }

    private void loadWorldRegionCache() {
        worldRegionCache.clear();

        ConfigurationSection section = plugin.getConfig().getConfigurationSection("world-settings");
        if (section == null) {
            return;
        }

        for (String regionKey : section.getKeys(false)) {
            String worldName = plugin.getConfig().getString("world-settings." + regionKey + ".world");
            if (worldName != null && !worldName.isEmpty()) {
                worldRegionCache.put(worldName, regionKey);
            }
        }
    }

    public RTPZoneManager getZoneManager() {
        return zoneManager;
    }

    private boolean hasBypass(Player player) {
        return player.isOp() || player.hasPermission("rtp.bypass");
    }

    public boolean canUseRTP(Player player, World world) {
        if (world == null) {
            return false;
        }
        if (hasBypass(player)) {
            return true;
        }

        RTPZoneManager.RTPZone zone = zoneManager.getZoneAtLocation(player);
        if (zone != null) {
            return canUseRTPInZone(player, zone);
        }

        Map<UUID, Long> worldCooldowns = cooldowns.get(world.getName());
        if (worldCooldowns == null) {
            return true;
        }

        Long lastUsed = worldCooldowns.get(player.getUniqueId());
        if (lastUsed == null) {
            return true;
        }

        long elapsed = System.currentTimeMillis() - lastUsed;
        long cooldownTime = plugin.getConfig().getInt("default-cooldown-seconds", 60) * 1000L;
        return elapsed >= cooldownTime;
    }

    public boolean canUseRTPInZone(Player player, RTPZoneManager.RTPZone zone) {
        if (zone == null) {
            return false;
        }
        if (hasBypass(player)) {
            return true;
        }
        return zoneManager.getRemainingSeconds(zone.getId()) <= 0;
    }

    public long getRemainingCooldownInZone(Player player, RTPZoneManager.RTPZone zone) {
        if (zone == null || hasBypass(player)) {
            return 0L;
        }
        return zoneManager.getRemainingSeconds(zone.getId()) * 1000L;
    }

    public long getRemainingCooldown(Player player, World world) {
        if (world == null || hasBypass(player)) {
            return 0L;
        }

        RTPZoneManager.RTPZone zone = zoneManager.getZoneAtLocation(player);
        if (zone != null) {
            return getRemainingCooldownInZone(player, zone);
        }

        Map<UUID, Long> worldCooldowns = cooldowns.get(world.getName());
        if (worldCooldowns == null) {
            return 0L;
        }

        Long lastUsed = worldCooldowns.get(player.getUniqueId());
        if (lastUsed == null) {
            return 0L;
        }

        long cooldownTime = getCooldownTime(player) * 1000L;
        long elapsed = System.currentTimeMillis() - lastUsed;
        return Math.max(0L, cooldownTime - elapsed);
    }

    public void setCooldown(Player player, World world) {
        if (world == null || hasBypass(player)) {
            return;
        }

        cooldowns.computeIfAbsent(world.getName(), key -> new ConcurrentHashMap<>())
                .put(player.getUniqueId(), System.currentTimeMillis());
    }

    public int getCooldownTime(Player player) {
        if (hasBypass(player)) {
            return 0;
        }

        RTPZoneManager.RTPZone zone = zoneManager.getZoneAtLocation(player);
        if (zone != null) {
            return zone.getCooldownTime();
        }
        return plugin.getConfig().getInt("default-cooldown-seconds", 60);
    }

    public int getWaitTime(Player player) {
        return hasBypass(player) ? 0 : plugin.getConfig().getInt("wait-time-seconds", 5);
    }

    public void applyTeleportEffects(Player player) {
        if (player == null) {
            return;
        }

        ConfigurationSection effects = plugin.getConfig().getConfigurationSection("effects-on-random-teleport");
        if (effects == null) {
            return;
        }

        for (String key : effects.getKeys(false)) {
            String path = "effects-on-random-teleport." + key;
            String typeName = plugin.getConfig().getString(path + ".type");
            if (typeName == null || typeName.isEmpty()) {
                continue;
            }

            PotionEffectType effectType = PotionEffectType.getByName(typeName);
            if (effectType == null) {
                plugin.getLogger().warning("Unknown potion effect type: " + typeName);
                continue;
            }

            int level = Math.max(0, plugin.getConfig().getInt(path + ".level", 1) - 1);
            int seconds = plugin.getConfig().getInt(path + ".seconds", 5);
            player.addPotionEffect(new PotionEffect(effectType, seconds * 20, level, true, false, true));
        }
    }

    public CompletableFuture<Location> findSafeLocationAsync(World world) {
        if (world == null) {
            return CompletableFuture.completedFuture(null);
        }

        String regionKey = getRegionKeyForWorld(world.getName());
        if (regionKey == null) {
            return CompletableFuture.completedFuture(null);
        }

        CompletableFuture<Location> future = new CompletableFuture<>();
        findSafeLocationRecursive(
                world,
                getWorldMinX(regionKey),
                getWorldMaxX(regionKey),
                getWorldMinZ(regionKey),
                getWorldMaxZ(regionKey),
                getPregenerateLocationAmount(),
                0,
                future
        );
        return future;
    }

    private void findSafeLocationRecursive(World world, int minX, int maxX, int minZ, int maxZ,
                                           int maxAttempts, int attempt, CompletableFuture<Location> future) {
        if (attempt >= maxAttempts) {
            future.complete(null);
            return;
        }

        int x = minX + random.nextInt(Math.max(1, maxX - minX));
        int z = minZ + random.nextInt(Math.max(1, maxZ - minZ));
        Location reference = new Location(world, x, 0.0, z);

        Bukkit.getRegionScheduler().run(plugin, reference, task -> {
            int y = world.getEnvironment() == World.Environment.NETHER
                    ? findSafeNetherY(world, x, z)
                    : world.getHighestBlockYAt(x, z) + 1;

            if (y != -1) {
                Location location = new Location(world, x + 0.5, y, z + 0.5);
                if (isLocationSafe(location)) {
                    future.complete(location);
                    return;
                }
            }

            findSafeLocationRecursive(world, minX, maxX, minZ, maxZ, maxAttempts, attempt + 1, future);
        });
    }

    private int findSafeNetherY(World world, int x, int z) {
        for (int y = 100; y > 30; y--) {
            if (isNetherLocationSafe(world, x, y, z)) {
                return y;
            }
        }
        return -1;
    }

    private boolean isNetherLocationSafe(World world, int x, int y, int z) {
        Material feet = world.getBlockAt(x, y, z).getType();
        Material head = world.getBlockAt(x, y + 1, z).getType();
        Material below = world.getBlockAt(x, y - 1, z).getType();

        return !feet.isSolid()
                && !head.isSolid()
                && below.isSolid()
                && below != Material.BEDROCK
                && below != Material.LAVA
                && feet != Material.LAVA
                && head != Material.LAVA;
    }

    public boolean isLocationSafe(Location location) {
        World world = location.getWorld();
        if (world == null) {
            return false;
        }

        int x = location.getBlockX();
        int y = location.getBlockY();
        int z = location.getBlockZ();

        Material below = world.getBlockAt(x, y - 1, z).getType();
        Material feet = world.getBlockAt(x, y, z).getType();
        Material head = world.getBlockAt(x, y + 1, z).getType();

        if (feet.isSolid() || head.isSolid() || !below.isSolid() || below == Material.BEDROCK) {
            return false;
        }

        return !isDangerousBlock(feet)
                && !isDangerousBlock(head)
                && !isDangerousBlock(below)
                && !isBlacklistedBlock(feet)
                && !isBlacklistedBlock(head)
                && !isBlacklistedBlock(below);
    }

    private boolean isDangerousBlock(Material material) {
        return material == Material.LAVA || material == Material.FIRE;
    }

    private boolean isBlacklistedBlock(Material material) {
        List<String> blacklistedBlocks = plugin.getConfig().getStringList("blacklisted-blocks");
        return blacklistedBlocks.contains(material.name());
    }

    private String getRegionKeyForWorld(String worldName) {
        return worldRegionCache.get(worldName);
    }

    public int getPregenerateLocationAmount() {
        return plugin.getConfig().getInt("pregenerate-location-amount", 10);
    }

    public int getWorldMinX(String regionKey) {
        return plugin.getConfig().getInt("world-settings." + regionKey + ".min-x", -50000);
    }

    public int getWorldMaxX(String regionKey) {
        return plugin.getConfig().getInt("world-settings." + regionKey + ".max-x", 50000);
    }

    public int getWorldMinZ(String regionKey) {
        return plugin.getConfig().getInt("world-settings." + regionKey + ".min-z", -50000);
    }

    public int getWorldMaxZ(String regionKey) {
        return plugin.getConfig().getInt("world-settings." + regionKey + ".max-z", 50000);
    }

    public boolean isWorldEnabled(String worldName) {
        return worldName != null && worldRegionCache.containsKey(worldName);
    }

    public void reloadConfig() {
        plugin.reloadConfig();
        loadWorldRegionCache();
        zoneManager.reload();
    }

    public String getMessage(String path) {
        String message = plugin.getLangConfig().getString("messages." + path, "&c" + path);
        return Hex.translateAllColorCodes(message);
    }

    public String getMessage(String path, String placeholder, String replacement) {
        return getMessage(path).replace(placeholder, replacement);
    }

    public String getActionBar(String path) {
        String fallback = plugin.getLangConfig().getString("messages." + path, "&c" + path);
        String message = plugin.getLangConfig().getString("action-bars." + path, fallback);
        return Hex.translateAllColorCodes(message);
    }

    public String getActionBar(String path, String placeholder, String replacement) {
        return getActionBar(path).replace(placeholder, replacement);
    }

    public boolean sendCooldownMessage(Player player, long seconds) {
        if (player == null) {
            return false;
        }

        boolean sent = false;
        String time = String.valueOf(seconds);

        if (plugin.getLangConfig().getBoolean("cooldown.module.chat.enabled", true)) {
            for (String line : plugin.getLangConfig().getStringList("cooldown.module.chat.message")) {
                player.sendMessage(Hex.translateAllColorCodes(line.replace("%time%", time)));
            }
            sent = true;
        }

        if (plugin.getLangConfig().getBoolean("cooldown.module.actionbar.enabled", true)) {
            for (String line : plugin.getLangConfig().getStringList("cooldown.module.actionbar.message")) {
                player.sendActionBar(Hex.translateAllColorCodes(line.replace("%time%", time)));
            }
            sent = true;
        }

        if (plugin.getLangConfig().getBoolean("cooldown.module.title.enabled", false)) {
            List<String> titles = plugin.getLangConfig().getStringList("cooldown.module.title.message");
            List<String> subtitles = plugin.getLangConfig().getStringList("cooldown.module.subtitle.message");
            String title = titles.isEmpty() ? "" : Hex.translateAllColorCodes(titles.get(0).replace("%time%", time));
            String subtitle = subtitles.isEmpty() ? "" : Hex.translateAllColorCodes(subtitles.get(0).replace("%time%", time));

            if (!title.isEmpty() || !subtitle.isEmpty()) {
                player.sendTitle(title, subtitle, 10, 40, 10);
                sent = true;
            }
        }

        return sent;
    }

    public void playSound(Player player, String soundType) {
        if (player == null || soundType == null) {
            return;
        }

        String soundPath = "sound." + soundType;
        String soundName = plugin.getConfig().getString(soundPath);
        if (soundName == null || soundName.isEmpty() || soundName.equalsIgnoreCase("none")) {
            return;
        }

        try {
            player.playSound(player.getLocation(), soundName, 1.0f, 1.0f);
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Invalid sound configured at " + soundPath + ": " + soundName);
        }
    }
}
