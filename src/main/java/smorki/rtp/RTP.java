package smorki.rtp;

import java.io.File;
import java.util.List;
import java.util.Locale;
import org.bstats.bukkit.Metrics;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import smorki.rtp.Manager.RTPManager;
import smorki.rtp.gui.QueueGUI;
import smorki.rtp.gui.RTPGui;

public class RTP extends JavaPlugin implements TabCompleter {
    private static final int BSTATS_PLUGIN_ID = 34491;
    private static final String LANG_FILE_NAME = "lang.yml";

    private RTPManager rtpManager;
    private RTPGui rtpGui;
    private QueueGUI queueGUI;
    private FileConfiguration langConfig;

    @Override
    public void onEnable() {
        createDataFolders();
        printBanner();
        saveDefaultConfig();
        saveDefaultLangConfig();

        rtpManager = new RTPManager(this);
        rtpGui = new RTPGui(this, rtpManager);
        queueGUI = new QueueGUI(this);

        getServer().getPluginManager().registerEvents(rtpGui, this);
        getServer().getPluginManager().registerEvents(queueGUI, this);

        PluginCommand rtpCommand = getCommand("rtp");
        if (rtpCommand != null) {
            rtpCommand.setExecutor(this);
            rtpCommand.setTabCompleter(this);
        }
        registerQueueCommand();

        new Metrics(this, BSTATS_PLUGIN_ID);
    }

    private void createDataFolders() {
        createFolder(getDataFolder());
        createFolder(new File(getDataFolder(), "gui"));
    }

    private void createFolder(File folder) {
        if (!folder.exists() && !folder.mkdirs()) {
            getLogger().warning("Could not create folder: " + folder.getPath());
        }
    }

    private void printBanner() {
        getLogger().info("");
        getLogger().info("  ╔══════════════════════════════════════════════════╗");
        getLogger().info("  ║                                                  ║");
        getLogger().info("  ║        D O N U T     R T P     v" + getDescription().getVersion() + "              ║");
        getLogger().info("  ║             engineered by smorki                 ║");
        getLogger().info("  ║                                                  ║");
        getLogger().info("  ╚══════════════════════════════════════════════════╝");
        getLogger().info("");
    }

    private void registerQueueCommand() {
        PluginCommand queueCommand = getCommand("rtpqueue");
        if (queueCommand == null) {
            return;
        }

        queueCommand.setExecutor((sender, command, label, args) -> {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(rtpManager.getMessage("player-only"));
                return true;
            }
            if (!player.hasPermission("rtp.use")) {
                player.sendMessage(rtpManager.getMessage("no-permission"));
                return true;
            }
            queueGUI.openQueueGUI(player);
            return true;
        });
    }

    private void saveDefaultLangConfig() {
        File langFile = new File(getDataFolder(), LANG_FILE_NAME);
        if (!langFile.exists()) {
            saveResource(LANG_FILE_NAME, false);
        }
        reloadLangConfig();
    }

    public void reloadLangConfig() {
        File langFile = new File(getDataFolder(), LANG_FILE_NAME);
        langConfig = YamlConfiguration.loadConfiguration(langFile);
    }

    public FileConfiguration getLangConfig() {
        return langConfig;
    }

    public void runAtPlayer(Player player, Runnable task) {
        player.getScheduler().run(this, scheduledTask -> task.run(), null);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("rtp")) {
            return false;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("rtp.admin")) {
                sender.sendMessage(rtpManager.getMessage("no-permission"));
                return true;
            }

            reloadConfig();
            reloadLangConfig();
            rtpGui.reloadGuiConfig();
            queueGUI.reloadQueueConfig();
            rtpManager.reloadConfig();

            if (sender instanceof Player player) {
                rtpManager.playSound(player, "reload");
            }
            sender.sendMessage(rtpManager.getActionBar("reload"));
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(rtpManager.getMessage("player-only"));
            return true;
        }
        if (!player.hasPermission("rtp.use")) {
            player.sendMessage(rtpManager.getMessage("no-permission"));
            return true;
        }

        rtpGui.openRTPGui(player);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("rtp")
                && args.length == 1
                && sender.hasPermission("rtp.admin")
                && "reload".startsWith(args[0].toLowerCase(Locale.ROOT))) {
            return List.of("reload");
        }
        return List.of();
    }

    @Override
    public void onDisable() {
        if (queueGUI == null) {
            return;
        }

        for (Player player : getServer().getOnlinePlayers()) {
            queueGUI.playerQuit(player);
        }
    }

    public RTPManager getRtpManager() {
        return rtpManager;
    }

    public RTPGui getRtpGui() {
        return rtpGui;
    }

    public QueueGUI getQueueGUI() {
        return queueGUI;
    }
}
