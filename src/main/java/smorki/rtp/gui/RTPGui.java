package smorki.rtp.gui;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import smorki.rtp.Hex;
import smorki.rtp.Manager.RTPManager;
import smorki.rtp.RTP;

public class RTPGui implements Listener {
    private final RTP plugin;
    private final RTPManager rtpManager;
    private final Set<UUID> teleportingPlayers = ConcurrentHashMap.newKeySet();
    private FileConfiguration guiConfig;

    public RTPGui(RTP plugin, RTPManager rtpManager) {
        this.plugin = plugin;
        this.rtpManager = rtpManager;
        loadGuiConfig();
    }

    private void loadGuiConfig() {
        File guiFolder = new File(plugin.getDataFolder(), "gui");
        if (!guiFolder.exists() && !guiFolder.mkdirs()) {
            plugin.getLogger().warning("Could not create GUI folder: " + guiFolder.getPath());
        }

        File guiFile = new File(guiFolder, "rtp.yml");
        if (!guiFile.exists()) {
            createDefaultGuiConfig(guiFile);
        }
        guiConfig = YamlConfiguration.loadConfiguration(guiFile);
    }

    private void createDefaultGuiConfig(File guiFile) {
        YamlConfiguration config = new YamlConfiguration();
        config.set("title", "&8ʀᴀɴᴅᴏᴍ ᴛᴇʟᴇᴘᴏʀᴛ");
        config.set("rows", 3);

        config.set("worlds.overworld.slot", 11);
        config.set("worlds.overworld.world", "world");
        config.set("worlds.overworld.material", "GRASS_BLOCK");
        config.set("worlds.overworld.name", "&#00FF89ᴏᴠᴇʀᴡᴏʀʟᴅ");
        config.set("worlds.overworld.lore", List.of("&fClick to random teleport", "", "&7Player (&#00A0FC%players%&7)"));
        config.set("worlds.overworld.permission", "");

        config.set("worlds.nether.slot", 13);
        config.set("worlds.nether.world", "world_nether");
        config.set("worlds.nether.material", "NETHERRACK");
        config.set("worlds.nether.name", "&#00FF89ɴᴇᴛʜᴇʀ");
        config.set("worlds.nether.lore", List.of("&fClick to random teleport", "", "&7Player (&#00A0FC%players%&7)"));
        config.set("worlds.nether.permission", "");

        config.set("worlds.end.slot", 15);
        config.set("worlds.end.world", "world_the_end");
        config.set("worlds.end.material", "END_STONE");
        config.set("worlds.end.name", "&#00FF89ᴇɴᴅ");
        config.set("worlds.end.lore", List.of("&fClick to random teleport", "", "&7Player (&#00A0FC%players%&7)"));
        config.set("worlds.end.permission", "");

        try {
            config.save(guiFile);
        } catch (Exception exception) {
            plugin.getLogger().warning("Could not save default RTP GUI config: " + exception.getMessage());
        }
    }

    public void openRTPGui(Player player) {
        if (teleportingPlayers.contains(player.getUniqueId())) {
            player.sendMessage(rtpManager.getMessage("rtp-teleport-in-progress-message"));
            return;
        }

        String title = Hex.translateAllColorCodes(guiConfig.getString("title", ""));
        int rows = Math.max(1, guiConfig.getInt("rows", 3));
        Inventory gui = Bukkit.createInventory(null, rows * 9, title);

        ConfigurationSection worlds = guiConfig.getConfigurationSection("worlds");
        if (worlds != null) {
            for (String worldKey : worlds.getKeys(false)) {
                setupGuiItem(gui, player, worldKey);
            }
        }

        player.openInventory(gui);
    }

    private void setupGuiItem(Inventory gui, Player player, String worldKey) {
        String path = "worlds." + worldKey;
        String permission = guiConfig.getString(path + ".permission", "");
        if (permission != null && !permission.isEmpty() && !player.hasPermission(permission)) {
            return;
        }

        String worldName = guiConfig.getString(path + ".world");
        World world = worldName != null ? Bukkit.getWorld(worldName) : null;
        if (world == null) {
            return;
        }

        int slot = guiConfig.getInt(path + ".slot", -1);
        if (slot < 0 || slot >= gui.getSize()) {
            return;
        }

        Material material = Material.matchMaterial(guiConfig.getString(path + ".material", "GRASS_BLOCK"));
        String name = Hex.translateAllColorCodes(guiConfig.getString(path + ".name", ""));
        gui.setItem(slot, createWorldItem(material, name, worldKey, world.getPlayers().size()));
    }

    private ItemStack createWorldItem(Material material, String name, String worldKey, int playerCount) {
        ItemStack item = new ItemStack(material != null ? material : Material.GRASS_BLOCK);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }

        meta.setDisplayName(name);
        List<String> lore = new ArrayList<>();
        for (String line : guiConfig.getStringList("worlds." + worldKey + ".lore")) {
            lore.add(Hex.translateAllColorCodes(line.replace("%players%", String.valueOf(playerCount))));
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    public void reloadGuiConfig() {
        loadGuiConfig();
    }

    private String getWorldKeyFromSlot(int slot) {
        ConfigurationSection worlds = guiConfig.getConfigurationSection("worlds");
        if (worlds == null) {
            return null;
        }

        for (String worldKey : worlds.getKeys(false)) {
            if (guiConfig.getInt("worlds." + worldKey + ".slot") == slot) {
                return worldKey;
            }
        }
        return null;
    }

    private boolean hasPermissionForWorld(Player player, String worldKey) {
        String permission = guiConfig.getString("worlds." + worldKey + ".permission", "");
        return permission == null || permission.isEmpty() || player.hasPermission(permission);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        String title = ChatColor.stripColor(event.getView().getTitle());
        String expectedTitle = ChatColor.stripColor(Hex.translateAllColorCodes(guiConfig.getString("title", "")));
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
            handleWorldClick(player, worldKey);
        }
    }

    private void handleWorldClick(Player player, String worldKey) {
        if (teleportingPlayers.contains(player.getUniqueId())) {
            player.sendMessage(rtpManager.getMessage("rtp-teleport-in-progress-message"));
            player.closeInventory();
            return;
        }

        String worldName = guiConfig.getString("worlds." + worldKey + ".world");
        if (worldName == null) {
            return;
        }

        rtpManager.playSound(player, "button_click");

        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            player.sendMessage(rtpManager.getMessage("no-world-permission-message"));
            player.closeInventory();
            return;
        }

        if (!hasPermissionForWorld(player, worldKey) || !rtpManager.isWorldEnabled(worldName)) {
            player.sendMessage(rtpManager.getMessage("no-world-permission-message"));
            player.closeInventory();
            return;
        }

        if (!rtpManager.canUseRTP(player, world)) {
            long seconds = Math.max(1L, rtpManager.getRemainingCooldown(player, world) / 1000L);
            player.sendMessage(rtpManager.getMessage("teleport-on-cooldown-message", "%wait_time%", String.valueOf(seconds)));
            player.closeInventory();
            return;
        }

        player.closeInventory();
        startTeleport(player, world);
    }

    private void startTeleport(Player player, World world) {
        rtpManager.playSound(player, "teleporting");
        new TeleportCountdown(player, world).start();
    }

    private void performTeleport(Player player, World world, UUID playerId) {
        rtpManager.findSafeLocationAsync(world).thenAccept(location ->
                player.getScheduler().run(plugin, task -> {
                    if (location == null) {
                        failTeleport(player);
                        teleportingPlayers.remove(playerId);
                        return;
                    }

                    player.teleportAsync(location).thenAccept(success ->
                            player.getScheduler().run(plugin,
                                    done -> finishTeleport(player, world, playerId, success),
                                    () -> teleportingPlayers.remove(playerId)));
                }, () -> teleportingPlayers.remove(playerId)));
    }

    private void finishTeleport(Player player, World world, UUID playerId, Boolean success) {
        if (Boolean.TRUE.equals(success)) {
            rtpManager.playSound(player, "teleport_success");
            rtpManager.setCooldown(player, world);
            player.sendActionBar(rtpManager.getActionBar("teleported-message"));
            player.sendMessage(rtpManager.getMessage("teleported-message"));
            rtpManager.applyTeleportEffects(player);
        } else {
            failTeleport(player);
        }
        teleportingPlayers.remove(playerId);
    }

    private void failTeleport(Player player) {
        rtpManager.playSound(player, "teleport_fail");
        player.sendActionBar(rtpManager.getActionBar("fail-message"));
        player.sendMessage(rtpManager.getMessage("fail-message"));
    }

    private final class TeleportCountdown {
        private final Player player;
        private final World world;
        private final UUID playerId;
        private final double maxDistanceSquared;
        private Location lastValidLocation;
        private String lastWorldName;
        private int secondsLeft;
        private boolean firstRun = true;
        private boolean cancelled;
        private ScheduledTask task;

        private TeleportCountdown(Player player, World world) {
            this.player = player;
            this.world = world;
            this.playerId = player.getUniqueId();
            this.secondsLeft = rtpManager.getWaitTime(player);
            this.lastValidLocation = player.getLocation().clone();
            this.lastWorldName = lastValidLocation.getWorld().getName();

            double maxDistance = plugin.getConfig().getDouble("teleport-distance", 0.3);
            this.maxDistanceSquared = maxDistance * maxDistance;
        }

        private void start() {
            teleportingPlayers.add(playerId);
            task = player.getScheduler().runAtFixedRate(plugin, scheduledTask -> tick(), null, 1L, 20L);
        }

        private void tick() {
            if (cancelled) {
                return;
            }

            if (firstRun) {
                firstRun = false;
                if (secondsLeft > 0) {
                    rtpManager.sendCooldownMessage(player, secondsLeft);
                }
                return;
            }

            if (!teleportingPlayers.contains(playerId) || !player.isOnline()) {
                cancel();
                return;
            }

            Location current = player.getLocation();
            String currentWorldName = current.getWorld().getName();
            if (!currentWorldName.equals(lastWorldName)) {
                lastWorldName = currentWorldName;
                lastValidLocation = current.clone();
            } else if (current.distanceSquared(lastValidLocation) > maxDistanceSquared) {
                rtpManager.playSound(player, "teleport_fail");
                player.sendActionBar(rtpManager.getActionBar("teleporting-cancel-message"));
                player.sendMessage(rtpManager.getMessage("teleporting-cancel-message"));
                cancel();
                return;
            } else {
                lastValidLocation = current.clone();
            }

            secondsLeft--;
            if (secondsLeft <= 0) {
                performTeleport(player, world, playerId);
                cancel();
                return;
            }

            rtpManager.sendCooldownMessage(player, secondsLeft);
            rtpManager.playSound(player, "teleporting");
        }

        private void cancel() {
            if (cancelled) {
                return;
            }
            cancelled = true;
            if (task != null) {
                task.cancel();
            }
            teleportingPlayers.remove(playerId);
        }
    }
}
