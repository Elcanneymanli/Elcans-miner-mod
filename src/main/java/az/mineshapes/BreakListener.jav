package az.mineshapes;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class BreakListener implements Listener {

    private static class Group {
        final Set<Material> materials = new HashSet<>();
        List<String> tools = new ArrayList<>();
    }

    private final MineShapes plugin;
    private final Set<UUID> busy = new HashSet<>();
    private final Map<String, int[]> shapes = new LinkedHashMap<>();
    private final List<Group> groups = new ArrayList<>();

    private int maxChain;
    private int maxVolume;
    private boolean veinSneak;
    private boolean shapeSneakSingle;
    private boolean onlyCorrectTool;
    private boolean stopBeforeBreak;

    public BreakListener(MineShapes plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        FileConfiguration c = plugin.getConfig();
        maxChain = c.getInt("vein.max-chain", 100);
        maxVolume = c.getInt("max-volume", 200);
        veinSneak = c.getBoolean("vein.require-sneak", true);
        shapeSneakSingle = c.getBoolean("shapes-sneak-breaks-single", true);
        onlyCorrectTool = c.getBoolean("only-correct-tool", true);
        stopBeforeBreak = c.getBoolean("stop-before-tool-breaks", true);

        shapes.clear();
        ConfigurationSection sec = c.getConfigurationSection("shapes");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                int w = Math.max(1, sec.getInt(k + ".width", 1));
                int h = Math.max(1, sec.getInt(k + ".height", 1));
                int d = Math.max(1, sec.getInt(k + ".depth", 1));
                if (w * h * d > maxVolume) {
                    plugin.getLogger().warning("Shape '" + k + "' is larger than max-volume (" + maxVolume + "), ignored.");
                    continue;
                }
                shapes.put(k.toLowerCase(), new int[]{w, h, d});
            }
        }

        groups.clear();
        ConfigurationSection gs = c.getConfigurationSection("vein.groups");
        if (gs != null) {
            for (String k : gs.getKeys(false)) {
                if (!gs.getBoolean(k + ".enabled", true)) continue;
                Group g = new Group();
                g.tools = gs.getStringList(k + ".tools");
                for (String t : gs.getStringList(k + ".tags")) {
                    NamespacedKey key = NamespacedKey.fromString(t);
                    Tag<Material> tag = key == null ? null
                            : Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
                    if (tag == null) {
                        plugin.getLogger().warning("Unknown block tag: " + t);
                    } else {
                        g.materials.addAll(tag.getValues());
                    }
                }
                for (String m : gs.getStringList(k + ".materials")) {
                    Material mat = Material.matchMaterial(m);
                    if (mat == null) {
                        plugin.getLogger().warning("Unknown material: " + m);
                    } else {
                        g.materials.add(mat);
                    }
                }
                groups.add(g);
            }
        }
    }

    public Set<String> allModes() {
        Set<String> s = new LinkedHashSet<>();
        s.add("off");
        s.add("vein");
        s.addAll(shapes.keySet());
        return s;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (busy.contains(p.getUniqueId())) return;
        if (p.getGameMode() != GameMode.SURVIVAL) return;

        String mode = plugin.getMode(p);
        if (mode.equals("off")) return;

        ItemStack tool = p.getInventory().getItemInMainHand();
        Block origin = e.getBlock();
        List<Block> targets;

        if (mode.equals("vein")) {
            if (veinSneak && !p.isSneaking()) return;
            targets = findVein(origin, tool);
        } else {
            int[] s = shapes.get(mode);
            if (s == null) return;
            if (shapeSneakSingle && p.isSneaking()) return;
            targets = findShape(p, origin, s, tool);
        }
        if (targets.isEmpty()) return;

        busy.add(p.getUniqueId());
        try {
            for (Block b : targets) {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) break;
                if (stopBeforeBreak && nearBreak(hand)) break;
                if (b.getType().isAir()) continue;
                p.breakBlock(b);
            }
        } finally {
            busy.remove(p.getUniqueId());
        }
    }

    // ---------- VEIN ----------

    private Group groupFor(Material type, ItemStack tool) {
        for (Group g : groups) {
            if (!g.materials.contains(type)) continue;
            String toolName = tool.getType().name();
            for (String suffix : g.tools) {
                if (toolName.endsWith(suffix)) return g;
            }
        }
        return null;
    }

    private static String norm(Material m) {
        String n = m.name();
        if (n.startsWith("DEEPSLATE_")) n = n.substring("DEEPSLATE_".length());
        return n;
    }

    private List<Block> findVein(Block origin, ItemStack tool) {
        Group g = groupFor(origin.getType(), tool);
        if (g == null) return List.of();
        String key = norm(origin.getType());

        List<Block> result = new ArrayList<>();
        Set<Block> seen = new HashSet<>();
        Deque<Block> queue = new ArrayDeque<>();
        queue.add(origin);
        seen.add(origin);

        while (!queue.isEmpty() && result.size() < maxChain) {
            Block cur = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Block n = cur.getRelative(dx, dy, dz);
                        if (!seen.add(n)) continue;
                        if (g.materials.contains(n.getType()) && norm(n.getType()).equals(key)) {
                            result.add(n);
                            queue.add(n);
                            if (result.size() >= maxChain) return result;
                        }
                    }
                }
            }
        }
        return result;
    }

    // ---------- SHAPES ----------

    private static int[] forward(Player p) {
        int idx = Math.round(p.getLocation().getYaw() / 90f) & 3;
        return switch (idx) {
            case 0 -> new int[]{0, 0, 1};   // south
            case 1 -> new int[]{-1, 0, 0};  // west
            case 2 -> new int[]{0, 0, -1};  // north
            default -> new int[]{1, 0, 0};  // east
        };
    }

    private List<Block> findShape(Player p, Block origin, int[] s, ItemStack tool) {
        int w = s[0], h = s[1], d = s[2];

        RayTraceResult r = p.rayTraceBlocks(8);
        if (r == null || r.getHitBlockFace() == null) return List.of();
        BlockFace face = r.getHitBlockFace();

        int[] dep = {-face.getModX(), -face.getModY(), -face.getModZ()};
        int[] wid;
        int[] hei;
        int h0;

        if (face == BlockFace.UP || face == BlockFace.DOWN) {
            int[] fwd = forward(p);
            hei = fwd;
            wid = new int[]{-fwd[2], 0, fwd[0]};
            h0 = -((h - 1) / 2);
        } else {
            hei = new int[]{0, 1, 0};
            wid = new int[]{-dep[2], 0, dep[0]};
            int feetY = p.getLocation().getBlockY();
            int baseY;
            if (origin.getY() >= feetY && origin.getY() <= feetY + h - 1) {
                baseY = feetY;
            } else {
                baseY = origin.getY() - ((h - 1) / 2);
            }
            h0 = baseY - origin.getY();
        }
        int w0 = -((w - 1) / 2);

        List<Block> result = new ArrayList<>();
        for (int i = 0; i < w; i++) {
            int wo = w0 + i;
            for (int j = 0; j < h; j++) {
                int ho = h0 + j;
                for (int k = 0; k < d; k++) {
                    int x = wid[0] * wo + hei[0] * ho + dep[0] * k;
                    int y = wid[1] * wo + hei[1] * ho + dep[1] * k;
                    int z = wid[2] * wo + hei[2] * ho + dep[2] * k;
                    if (x == 0 && y == 0 && z == 0) continue;
                    Block b = origin.getRelative(x, y, z);
                    if (breakable(b, tool)) result.add(b);
                }
            }
        }
        return result;
    }

    private boolean breakable(Block b, ItemStack tool) {
        Material t = b.getType();
        if (t.isAir()) return false;
        if (b.isLiquid()) return false;
        if (t.getHardness() < 0) return false;          // bedrock, barrier, ...
        if (b.getState(false) instanceof TileState) return false; // chests, spawners, signs...
        if (onlyCorrectTool && !b.isPreferredTool(tool)) return false;
        return true;
    }

    private boolean nearBreak(ItemStack it) {
        int max = it.getType().getMaxDurability();
        if (max <= 0) return false;
        if (it.getItemMeta() instanceof Damageable dmg) {
            return max - dmg.getDamage() <= 2;
        }
        return false;
    }
}
