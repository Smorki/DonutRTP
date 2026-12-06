package smorki.rtp.gui;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import smorki.rtp.Hex;
import smorki.rtp.RTP;

public class QueueGUI implements Listener {
    private final RTP plugin;
    private final Random random = new Random();
    private final Map<String, List<UUID>> queues = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerQueue = new ConcurrentHashMap<>();
    private final Map<String, ScheduledTask> activeTasks = new ConcurrentHashMap<>();
    private final Map<String, Integer> countdowns = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> glowingTasks = new ConcurrentHashMap<>();
    private final Map<UUID, QueueStatus> playerStatus = new ConcurrentHashMap<>();
    private final Map<UUID, String> pendingTeleports = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> cooldownTasks = new ConcurrentHashMap<>();
    private FileConfiguration queueConfig;

    public QueueGUI(RTP plugin) {
        this.plugin = plugin;
        loadQueueConfig();
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> cleanupEmptyQueues(), 600L, 600L);
    }

    private void loadQueueConfig() {
        File guiFolder = new File(plugin.getDataFolder(), "gui");
        if (!guiFolder.exists() && !guiFolder.mkdirs()) {
            plugin.getLogger().warning("Could not create GUI folder: " + guiFolder.getPath());
        }

        File queueFile = new File(guiFolder, "queue.yml");
        if (!queueFile.exists()) {
            createDefaultQueueConfig(queueFile);
        }
        queueConfig = YamlConfiguration.loadConfiguration(queueFile);
        initializeQueues();
    }

    private void createDefaultQueueConfig(File queueFile) {
        YamlConfiguration config = new YamlConfiguration();
        config.set("title", "&8ʀᴛᴘǫᴜᴇᴜᴇ");
        config.set("rows", 3);

        List<String> lore = List.of(
                "",
                "&bInformation:",
                "&fPlay 1v1s against other players",
                "&fIn different &#00FF89worlds.",
                "",
                "&#00FF89&l⏺ &fPlayers in queue: &#00FF89%queue-amount%/%players-per-match%",
                "",
                "&#E0E319&l➟ &#E0E319&l&nCLICK&#E0E319 to queue"
        );

        config.set("worlds.overworld.slot", 11);
        config.set("worlds.overworld.world", "world");
        config.set("worlds.overworld.material", "GRASS_BLOCK");
        config.set("worlds.overworld.name", "&#00FF89ᴏᴠᴇʀᴡᴏʀʟᴅ");
        config.set("worlds.overworld.lore", lore);

        config.set("worlds.nether.slot", 13);
        config.set("worlds.nether.world", "world_nether");
        config.set("worlds.nether.material", "NETHERRACK");
        config.set("worlds.nether.name", "&#00FF89ɴᴇᴛʜᴇʀ");
        config.set("worlds.nether.lore", lore);

        config.set("worlds.end.slot", 15);
        config.set("worlds.end.world", "world_the_end");
        config.set("worlds.end.material", "END_STONE");
        config.set("worlds.end.name", "&#00FF89ᴇɴᴅ");
        config.set("worlds.end.lore", lore);

        config.set("queue-settings.players-per-match", 2);
        config.set("queue-settings.countdown-seconds", 10);
        config.set("queue-settings.max-wait-time-seconds", 120);
        config.set("queue-settings.arena-distance", 10);
        config.set("queue-settings.glowing-duration", 6);
        config.set("queue-settings.post-match-cooldown", 5);

        try {
            config.save(queueFile);
        } catch (Exception exception) {
            plugin.getLogger().warning("Could not save default queue config: " + exception.getMessage());
        }
    }

    private void initializeQueues() {
        for (ScheduledTask task : activeTasks.values()) {
            task.cancel();
        }
        activeTasks.clear();
        queues.clear();
        countdowns.clear();
        playerQueue.clear();
        pendingTeleports.clear();

        ConfigurationSection worlds = queueConfig.getConfigurationSection("worlds");
        if (worlds == null) {
            return;
        }

        int countdownSeconds = queueConfig.getInt("queue-settings.countdown-seconds", 10);
        for (String worldKey : worlds.getKeys(false)) {
            String worldName = queueConfig.getString("worlds." + worldKey + ".world");
            if (worldName != null) {
                queues.put(worldName, new CopyOnWriteArrayList<>());
                countdowns.put(worldName, countdownSeconds);
            }
        }
    }

    public void openQueueGUI(Player player) {
        QueueStatus status = getPlayerStatus(player.getUniqueId());
        if (status == QueueStatus.COOLDOWN) {
            player.sendMessage(getMessage("rtp-cooldown-message"));
            return;
        }
        if (status == QueueStatus.IN_MATCH) {
            player.sendMessage(getMessage("rtp-already-in-match"));
            return;
        }

        String title = Hex.translateAllColorCodes(queueConfig.getString("title", ""));
        int rows = Math.max(1, queueConfig.getInt("rows", 3));
        Inventory gui = Bukkit.createInventory(null, rows * 9, title);

        ConfigurationSection worlds = queueConfig.getConfigurationSection("worlds");
        if (worlds != null) {
            for (String worldKey : worlds.getKeys(false)) {
                setupQueueItem(gui, worldKey);
            }
        }

        player.openInventory(gui);
    }

    private void setupQueueItem(Inventory gui, String worldKey) {
        String path = "worlds." + worldKey;
        String worldName = queueConfig.getString(path + ".world");
        if (worldName == null) {
            return;
        }

        int slot = queueConfig.getInt(path + ".slot", -1);
        if (slot < 0 || slot >= gui.getSize()) {
            return;
        }

        Material material = Material.matchMaterial(queueConfig.getString(path + ".material", "GRASS_BLOCK"));
        ItemStack item = new ItemStack(material != null ? material : Material.GRASS_BLOCK);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }

        meta.setDisplayName(Hex.translateAllColorCodes(queueConfig.getString(path + ".name", "")));
        int requiredPlayers = getPlayersPerMatch();
        List<String> lore = new ArrayList<>();
        for (String line : queueConfig.getStringList(path + ".lore")) {
            String processed = line
                    .replace("%queue-amount%", String.valueOf(getQueueSize(worldName)))
                    .replace("%players-per-match%", String.valueOf(requiredPlayers))
                    .replace("/2", "/" + requiredPlayers);
            lore.add(Hex.translateAllColorCodes(processed));
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        gui.setItem(slot, item);
    }

    private int getQueueSize(String worldName) {
        List<UUID> queue = queues.get(worldName);
        return queue != null ? queue.size() : 0;
    }

    private int getPlayersPerMatch() {
        return Math.max(1, queueConfig.getInt("queue-settings.players-per-match", 2));
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        String title = ChatColor.stripColor(event.getView().getTitle());
        String expectedTitle = ChatColor.stripColor(Hex.translateAllColorCodes(queueConfig.getString("title", "")));
        if (!title.equals(expectedTitle)) {
            return;
        }

        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getInventory().getSize()) {
            return;
        }

        String worldKey = getWorldKeyFromSlot(slot);
        if (worldKey != null) {
            handleQueueClick(player, worldKey);
        }
    }

    private String getWorldKeyFromSlot(int slot) {
        ConfigurationSection worlds = queueConfig.getConfigurationSection("worlds");
        if (worlds == null) {
            return null;
        }

        for (String worldKey : worlds.getKeys(false)) {
            if (queueConfig.getInt("worlds." + worldKey + ".slot") == slot) {
                return worldKey;
            }
        }
        return null;
    }

    private void handleQueueClick(Player player, String worldKey) {
        String worldName = queueConfig.getString("worlds." + worldKey + ".world");
        if (worldName == null) {
            return;
        }

        UUID playerId = player.getUniqueId();
        QueueStatus status = getPlayerStatus(playerId);
        if (status == QueueStatus.MATCH_FOUND || status == QueueStatus.TELEPORTING) {
            player.sendMessage(getMessage("rtp-cannot-leave-match-found"));
            player.closeInventory();
            return;
        }
        if (status == QueueStatus.COOLDOWN) {
            player.sendMessage(getMessage("rtp-cooldown-message"));
            player.closeInventory();
            return;
        }

        String currentWorld = playerQueue.get(playerId);
        if (currentWorld != null) {
            if (currentWorld.equals(worldName)) {
                leaveQueue(player, worldName);
                player.closeInventory();
                return;
            }
            leaveQueue(player, currentWorld);
        }

        joinQueue(player, worldName);
        player.closeInventory();
    }

    private void joinQueue(Player player, String worldName) {
        UUID playerId = player.getUniqueId();
        QueueStatus status = getPlayerStatus(playerId);
        if (status == QueueStatus.COOLDOWN) {
            player.sendMessage(getMessage("rtp-cooldown-message"));
            return;
        }
        if (status == QueueStatus.IN_MATCH) {
            player.sendMessage(getMessage("rtp-already-in-match"));
            return;
        }

        String oldWorld = playerQueue.get(playerId);
        if (oldWorld != null) {
            leaveQueue(player, oldWorld);
        }

        List<UUID> queue = queues.computeIfAbsent(worldName, key -> new CopyOnWriteArrayList<>());
        if (queue.contains(playerId)) {
            return;
        }

        queue.add(playerId);
        playerQueue.put(playerId, worldName);
        playerStatus.put(playerId, QueueStatus.IN_QUEUE);
        sendJoinMessages(player, queue.size());
        if (queue.size() == 1) {
            broadcastFirstPlayerJoin(player);
        }
        checkAndStartMatchmaking(worldName);
    }

    private void sendJoinMessages(Player player, int queueSize) {
        int playersNeeded = Math.max(0, getPlayersPerMatch() - queueSize);
        player.sendActionBar(getActionBar("rtp-queue-action-bar").replace("%players%", String.valueOf(playersNeeded)));
        player.sendTitle(getMessage("rtp-join-queue-title"), getMessage("rtp-join-queue-sub-title"), 10, 40, 10);
        player.sendMessage(getMessage("rtp-join-queue-message"));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.5f);
    }

    private void broadcastFirstPlayerJoin(Player player) {
        for (String message : plugin.getLangConfig().getStringList("messages.rtp-first-join-queue-broadcast")) {
            Bukkit.broadcastMessage(Hex.translateAllColorCodes(message.replace("%player%", player.getName())));
        }
    }

    private void leaveQueue(Player player, String worldName) {
        UUID playerId = player.getUniqueId();
        QueueStatus status = getPlayerStatus(playerId);
        if (status == QueueStatus.MATCH_FOUND || status == QueueStatus.TELEPORTING) {
            player.sendMessage(getMessage("rtp-cannot-leave-match-found"));
            return;
        }
        if (status == QueueStatus.IN_MATCH) {
            player.sendMessage(getMessage("rtp-cannot-leave-in-match"));
            return;
        }

        removeFromQueue(playerId, worldName);
        playerQueue.remove(playerId);
        playerStatus.remove(playerId);
        sendQuitMessages(player);
    }

    private void sendQuitMessages(Player player) {
        player.sendActionBar(getActionBar("rtp-quit-queue-action-bar"));
        player.sendTitle(getMessage("rtp-quit-queue-title"), getMessage("rtp-quit-queue-sub-title"), 10, 40, 10);
        player.sendMessage(getMessage("rtp-quit-queue-message"));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1.0f, 0.5f);
    }

    private void checkAndStartMatchmaking(String worldName) {
        List<UUID> queue = queues.get(worldName);
        if (queue != null && queue.size() >= getPlayersPerMatch() && !activeTasks.containsKey(worldName)) {
            startCountdown(worldName);
        }
    }

    private void startCountdown(String worldName) {
        int initialCountdown = queueConfig.getInt("queue-settings.countdown-seconds", 10);
        countdowns.put(worldName, initialCountdown);
        ScheduledTask task = Bukkit.getGlobalRegionScheduler().runAtFixedRate(
                plugin,
                scheduledTask -> tickCountdown(worldName, initialCountdown),
                1L,
                20L
        );
        activeTasks.put(worldName, task);
    }

    private void tickCountdown(String worldName, int initialCountdown) {
        List<UUID> queue = queues.get(worldName);
        if (queue == null || queue.size() < getPlayersPerMatch()) {
            stopCountdown(worldName);
            return;
        }

        int remaining = countdowns.getOrDefault(worldName, initialCountdown);
        if (remaining <= 0) {
            for (UUID playerId : queue) {
                playerStatus.put(playerId, QueueStatus.MATCH_FOUND);
                pendingTeleports.put(playerId, worldName);
            }
            Bukkit.getGlobalRegionScheduler().execute(plugin, () -> findArenaAndStartMatch(worldName));
            stopCountdown(worldName);
            return;
        }

        for (UUID playerId : queue) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) {
                continue;
            }

            String seconds = String.valueOf(remaining);
            player.sendMessage(getMessage("rtp-queue-countdown-message").replace("%seconds%", seconds));
            player.sendActionBar(getActionBar("rtp-queue-countdown-action-bar").replace("%seconds%", seconds));

            if (remaining <= 3) {
                player.sendTitle(getMessage("rtp-queue-countdown-title"),
                        getMessage("rtp-queue-countdown-sub-title").replace("%seconds%", seconds), 0, 20, 0);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.0f);
            }
        }

        countdowns.put(worldName, remaining - 1);
    }

    private void stopCountdown(String worldName) {
        ScheduledTask task = activeTasks.remove(worldName);
        if (task != null) {
            task.cancel();
        }
        countdowns.remove(worldName);
    }

    private void findArenaAndStartMatch(String worldName) {
        List<UUID> queue = queues.get(worldName);
        if (queue == null || queue.size() < getPlayersPerMatch()) {
            return;
        }

        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            clearPendingPlayers(queue);
            return;
        }

        plugin.getRtpManager().findSafeLocationAsync(world).thenAccept(firstLocation -> {
            if (firstLocation == null) {
                clearPendingPlayers(queue);
                return;
            }

            int arenaDistance = queueConfig.getInt("queue-settings.arena-distance", 10);
            Location secondLocation = findSafeLocationNearby(world, firstLocation, arenaDistance);
            if (secondLocation == null) {
                clearPendingPlayers(queue);
                return;
            }

            List<Player> matchPlayers = new ArrayList<>();
            for (UUID playerId : queue) {
                if (matchPlayers.size() >= 2) {
                    break;
                }
                Player player = Bukkit.getPlayer(playerId);
                if (player != null && player.isOnline()) {
                    matchPlayers.add(player);
                }
            }

            if (matchPlayers.size() < 2) {
                clearPendingPlayers(queue);
                return;
            }

            Player first = matchPlayers.get(0);
            first.getScheduler().run(plugin,
                    task -> teleportPlayersToArena(matchPlayers, firstLocation, secondLocation, worldName),
                    null);
        });
    }

    private void clearPendingPlayers(Iterable<UUID> players) {
        for (UUID playerId : players) {
            playerStatus.remove(playerId);
            pendingTeleports.remove(playerId);
        }
    }

    private Location findSafeLocationNearby(World world, Location center, int distance) {
        if (distance <= 0) {
            return center.clone();
        }

        for (int attempt = 0; attempt < 10; attempt++) {
            int offsetX = random.nextInt(distance * 2) - distance;
            int offsetZ = random.nextInt(distance * 2) - distance;
            int x = center.getBlockX() + offsetX;
            int z = center.getBlockZ() + offsetZ;
            int y = world.getHighestBlockYAt(x, z) + 1;
            Location location = new Location(world, x + 0.5, y, z + 0.5);

            if (y <= world.getMinHeight() || y >= world.getMaxHeight() || !isLocationSafe(location)) {
                continue;
            }
            return location;
        }
        return null;
    }

    private boolean isLocationSafe(Location location) {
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

        return below.isSolid()
                && !feet.isSolid()
                && !head.isSolid()
                && below != Material.LAVA
                && below != Material.WATER
                && feet != Material.LAVA
                && feet != Material.WATER
                && head != Material.LAVA
                && head != Material.WATER;
    }

    private void teleportPlayersToArena(List<Player> players, Location firstLocation, Location secondLocation,
                                        String worldName) {
        Player first = players.get(0);
        Player second = players.get(1);

        for (Player player : players) {
            playerStatus.put(player.getUniqueId(), QueueStatus.TELEPORTING);
            pendingTeleports.put(player.getUniqueId(), worldName);
        }

        firstLocation.setDirection(secondLocation.toVector().subtract(firstLocation.toVector()));
        secondLocation.setDirection(firstLocation.toVector().subtract(secondLocation.toVector()));

        first.teleportAsync(firstLocation);
        second.teleportAsync(secondLocation);

        first.getScheduler().runDelayed(plugin, task -> {
            for (Player player : players) {
                playerStatus.put(player.getUniqueId(), QueueStatus.IN_MATCH);
                leaveQueueInternal(player, worldName);
                startPostMatchCooldown(player);
            }

            applyGlowingEffect(first);
            applyGlowingEffect(second);

            for (Player player : players) {
                player.sendTitle(getMessage("rtp-queue-teleporting-title"), getMessage("rtp-queue-teleporting-sub-title"), 10, 40, 10);
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
            }
        }, null, 2L);
    }

    private void leaveQueueInternal(Player player, String worldName) {
        UUID playerId = player.getUniqueId();
        removeFromQueue(playerId, worldName);
        playerQueue.remove(playerId);
        pendingTeleports.remove(playerId);
    }

    private void removeFromQueue(UUID playerId, String worldName) {
        List<UUID> queue = queues.get(worldName);
        if (queue == null) {
            return;
        }

        queue.remove(playerId);
        if (queue.isEmpty() && activeTasks.containsKey(worldName)) {
            stopCountdown(worldName);
        }
    }

    private void startPostMatchCooldown(Player player) {
        UUID playerId = player.getUniqueId();
        int cooldownSeconds = queueConfig.getInt("queue-settings.post-match-cooldown", 5);
        if (cooldownSeconds <= 0) {
            playerStatus.remove(playerId);
            return;
        }

        playerStatus.put(playerId, QueueStatus.COOLDOWN);
        ScheduledTask task = player.getScheduler().runDelayed(plugin, scheduledTask -> {
            playerStatus.remove(playerId);
            cooldownTasks.remove(playerId);
        }, null, cooldownSeconds * 20L);
        cooldownTasks.put(playerId, task);
    }

    private void applyGlowingEffect(Player player) {
        UUID playerId = player.getUniqueId();
        int glowingDuration = queueConfig.getInt("queue-settings.glowing-duration", 6);

        cancelTask(glowingTasks, playerId);
        if (glowingDuration <= 0) {
            if (player.isOnline()) {
                player.setGlowing(false);
            }
            return;
        }

        player.getScheduler().run(plugin, task -> {
            player.setGlowing(true);
            ScheduledTask removalTask = player.getScheduler().runDelayed(plugin, scheduledTask -> {
                glowingTasks.remove(playerId);
                if (player.isOnline()) {
                    player.setGlowing(false);
                }
            }, () -> glowingTasks.remove(playerId), glowingDuration * 20L);
            glowingTasks.put(playerId, removalTask);
        }, null);
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        cancelTask(glowingTasks, player.getUniqueId());
        if (player.isOnline()) {
            player.setGlowing(false);
        }
    }

    private void cleanupEmptyQueues() {
        for (Map.Entry<String, List<UUID>> entry : queues.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                continue;
            }

            stopCountdown(entry.getKey());
            queues.remove(entry.getKey(), entry.getValue());
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        playerQuit(event.getPlayer());
    }

    public void playerQuit(Player player) {
        UUID playerId = player.getUniqueId();

        String pendingWorld = pendingTeleports.get(playerId);
        if (pendingWorld != null) {
            notifyOpponents(pendingWorld, playerId);
        }

        String queuedWorld = playerQueue.get(playerId);
        if (queuedWorld != null) {
            leaveQueueInternal(player, queuedWorld);
        }

        playerStatus.remove(playerId);
        pendingTeleports.remove(playerId);
        cancelTask(cooldownTasks, playerId);
        cancelTask(glowingTasks, playerId);

        if (player.isOnline()) {
            player.setGlowing(false);
        }
    }

    private void notifyOpponents(String worldName, UUID playerId) {
        List<UUID> queue = queues.get(worldName);
        if (queue == null) {
            return;
        }

        for (UUID otherId : queue) {
            if (otherId.equals(playerId)) {
                continue;
            }
            Player other = Bukkit.getPlayer(otherId);
            if (other != null) {
                other.sendMessage(getMessage("rtp-opponent-left"));
            }
        }
    }

    public void endMatchForPlayer(Player player) {
        UUID playerId = player.getUniqueId();
        playerStatus.remove(playerId);
        pendingTeleports.remove(playerId);
        cancelTask(cooldownTasks, playerId);
        startPostMatchCooldown(player);
    }

    private void cancelTask(Map<?, ScheduledTask> tasks, Object key) {
        ScheduledTask task = tasks.remove(key);
        if (task != null) {
            task.cancel();
        }
    }

    private String getMessage(String path) {
        String message = plugin.getLangConfig().getString("messages." + path, "&c" + path);
        return Hex.translateAllColorCodes(message);
    }

    private String getActionBar(String path) {
        String fallback = plugin.getLangConfig().getString("messages." + path, "&c" + path);
        String message = plugin.getLangConfig().getString("action-bars." + path, fallback);
        return Hex.translateAllColorCodes(message);
    }

    public void reloadQueueConfig() {
        loadQueueConfig();
    }

    public QueueStatus getPlayerStatus(UUID playerId) {
        return playerStatus.getOrDefault(playerId, QueueStatus.IN_QUEUE);
    }

    public boolean isPlayerInMatch(UUID playerId) {
        QueueStatus status = playerStatus.get(playerId);
        return status == QueueStatus.IN_MATCH
                || status == QueueStatus.MATCH_FOUND
                || status == QueueStatus.TELEPORTING;
    }

    public enum QueueStatus {
        IN_QUEUE,
        MATCH_FOUND,
        TELEPORTING,
        IN_MATCH,
        COOLDOWN
    }
}
