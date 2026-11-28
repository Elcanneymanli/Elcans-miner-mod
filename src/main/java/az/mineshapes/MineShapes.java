package az.mineshapes;

import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MineShapes extends JavaPlugin implements TabExecutor {

    private NamespacedKey modeKey;
    private BreakListener listener;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        modeKey = new NamespacedKey(this, "mode");
        listener = new BreakListener(this);
        listener.reload();
        getServer().getPluginManager().registerEvents(listener, this);

        PluginCommand cmd = getCommand("mine");
        if (cmd != null) {
            cmd.setExecutor(this);
        }
    }

    public String getMode(Player p) {
        String m = p.getPersistentDataContainer().get(modeKey, PersistentDataType.STRING);
        if (m == null) {
            m = getConfig().getString("default-mode", "vein");
        }
        return m.toLowerCase(Locale.ROOT);
    }

    private void setMode(Player p, String mode) {
        p.getPersistentDataContainer().set(modeKey, PersistentDataType.STRING, mode);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("mineshapes.reload")) {
                sender.sendMessage("§cİcazən yoxdur.");
                return true;
            }
            reloadConfig();
            listener.reload();
            sender.sendMessage("§aMineShapes konfiqurasiyası yeniləndi.");
            return true;
        }

        if (!(sender instanceof Player p)) {
            sender.sendMessage("Bu komanda yalnız oyunçular üçündür.");
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("list")) {
            p.sendMessage("§eİndiki mod: §f" + getMode(p));
            p.sendMessage("§eModlar: §f" + String.join(", ", listener.allModes()));
            p.sendMessage("§7Dəyişmək üçün: /mine <mod>");
            return true;
        }

        String mode = args[0].toLowerCase(Locale.ROOT);
        if (!listener.allModes().contains(mode)) {
            p.sendMessage("§cBelə mod yoxdur. Modlar: §f" + String.join(", ", listener.allModes()));
            return true;
        }
        setMode(p, mode);
        p.sendMessage("§aMod dəyişdi: §f" + mode);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            for (String m : listener.allModes()) {
                if (m.startsWith(prefix)) out.add(m);
            }
            if (sender.hasPermission("mineshapes.reload") && "reload".startsWith(prefix)) {
                out.add("reload");
            }
        }
        return out;
    }
}
