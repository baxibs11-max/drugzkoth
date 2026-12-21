package hu.drugz.koth;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.regex.Pattern;

public final class DrugzKoth extends JavaPlugin implements CommandExecutor, Listener {

    private static final Pattern NAME_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private static final class Reward {
        final ItemStack item;
        final double chance;

        Reward(ItemStack item, double chance) {
            this.item = item;
            this.chance = chance;
        }
    }

    private NamespacedKey wandKey;

    private final Map<String, Koth> koths = new LinkedHashMap<>();
    /** KOTH-onkent (kisbetus nev) a jutalmak listaja. */
    private final Map<String, List<Reward>> rewards = new HashMap<>();
    private final Map<UUID, Location> pos1 = new HashMap<>();
    private final Map<UUID, Location> pos2 = new HashMap<>();
    private final Random random = new Random();

    private File kothFile;
    private File rewardFile;
    private File statsFile;
    private YamlConfiguration kothCfg;
    private YamlConfiguration rewardCfg;
    private YamlConfiguration statsCfg;

    // ================================================================== inditas / leallitas

    @Override
    public void onEnable() {
        wandKey = new NamespacedKey(this, "koth_wand");

        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        kothFile = new File(getDataFolder(), "koths.yml");
        rewardFile = new File(getDataFolder(), "rewards.yml");
        statsFile = new File(getDataFolder(), "stats.yml");
        kothCfg = YamlConfiguration.loadConfiguration(kothFile);
        rewardCfg = YamlConfiguration.loadConfiguration(rewardFile);
        statsCfg = YamlConfiguration.loadConfiguration(statsFile);
        loadKoths();
        loadRewards();

        getServer().getPluginManager().registerEvents(this, this);
        for (String cmd : new String[]{"kothtop", "kothcreate", "kothwand", "kothreward", "kothrewarddelete", "kothdelete"}) {
            if (getCommand(cmd) != null) {
                getCommand(cmd).setExecutor(this);
            }
        }

        // fel masodpercenkent (10 tick) ellenorzi, ki all a teruleteken
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 10L);
    }

    private void save(YamlConfiguration cfg, File file) {
        try {
            cfg.save(file);
        } catch (IOException ex) {
            getLogger().warning("Nem sikerult menteni: " + file.getName() + " - " + ex.getMessage());
        }
    }

    private void loadKoths() {
        koths.clear();
        ConfigurationSection root = kothCfg.getConfigurationSection("koths");
        if (root == null) {
            return;
        }
        for (String name : root.getKeys(false)) {
            ConfigurationSection c = root.getConfigurationSection(name);
            if (c == null) {
                continue;
            }
            koths.put(name.toLowerCase(), new Koth(name, c.getString("world", ""),
                    c.getInt("x1"), c.getInt("y1"), c.getInt("z1"),
                    c.getInt("x2"), c.getInt("y2"), c.getInt("z2"),
                    c.getInt("seconds", 60)));
        }
    }

    private void loadRewards() {
        rewards.clear();
        ConfigurationSection root = rewardCfg.getConfigurationSection("rewards");
        if (root == null) {
            return;
        }
        for (String kothKey : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(kothKey);
            if (section == null) {
                continue;
            }
            List<Reward> list = new ArrayList<>();
            for (String index : section.getKeys(false)) {
                ItemStack item = section.getItemStack(index + ".item");
                double chance = section.getDouble(index + ".chance", 0.0);
                if (item != null && !item.getType().isAir()) {
                    list.add(new Reward(item, chance));
                }
            }
            rewards.put(kothKey.toLowerCase(), list);
        }
    }

    /** Egy KOTH jutalmainak teljes ujrairasa a fajlba (torles utan a sorszamok is rendbe jonnek). */
    private void saveRewards(String kothKey) {
        rewardCfg.set("rewards." + kothKey, null);
        List<Reward> list = rewards.get(kothKey);
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                rewardCfg.set("rewards." + kothKey + "." + i + ".item", list.get(i).item);
                rewardCfg.set("rewards." + kothKey + "." + i + ".chance", list.get(i).chance);
            }
        }
        save(rewardCfg, rewardFile);
    }

    // ================================================================== foglalas (KOTH logika)

    private void tick() {
        long now = System.currentTimeMillis();
        for (Koth koth : koths.values()) {
            // Ki all most a teruleten (halott, spectator es creative jatekos nem szamit)
            List<UUID> inside = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE) {
                    continue;
                }
                if (koth.contains(p.getLocation())) {
                    inside.add(p.getUniqueId());
                }
            }

            // aki kilepett, kikerul a sorbol (a nyertes is szabad lesz ujra)
            koth.queue.removeIf(id -> !inside.contains(id));
            koth.blocked.removeIf(id -> !inside.contains(id));

            // aki beallt, a sor vegere kerul (igy az viszi, aki eloszor allt bele)
            for (UUID id : inside) {
                if (!koth.blocked.contains(id)) {
                    koth.queue.add(id);
                }
            }

            // a foglalo kilepett / meghalt / kilepett a jatekbol: elveszik a foglalas
            if (koth.capturer != null && !inside.contains(koth.capturer)) {
                Player lost = Bukkit.getPlayer(koth.capturer);
                if (lost != null) {
                    lost.sendMessage("§cElvesztetted a(z) " + koth.name + " KOTH foglalását!");
                }
                koth.capturer = null;
            }

            // uj foglalo: aki a legkorabban allt bele
            if (koth.capturer == null && !koth.queue.isEmpty()) {
                koth.capturer = koth.queue.iterator().next();
                koth.captureStart = now;
                Player p = Bukkit.getPlayer(koth.capturer);
                if (p != null) {
                    p.sendMessage("§aElkezdted foglalni a(z) " + koth.name + " KOTH-ot! (" + koth.seconds + " mp)");
                }
            }

            // megvolt az ido: nyert
            if (koth.capturer != null && now - koth.captureStart >= koth.seconds * 1000L) {
                win(koth, koth.capturer);
            }
        }
    }

    private void win(Koth koth, UUID winnerId) {
        Player winner = Bukkit.getPlayer(winnerId);
        koth.capturer = null;
        koth.queue.remove(winnerId);
        koth.blocked.add(winnerId);
        if (winner == null) {
            return;
        }

        // jutalmak: mindegyik a sajat szazalekos eselyevel
        for (Reward reward : rewards.getOrDefault(koth.name.toLowerCase(), new ArrayList<>())) {
            if (random.nextDouble() * 100.0 < reward.chance) {
                Map<Integer, ItemStack> leftover = winner.getInventory().addItem(reward.item.clone());
                for (ItemStack rest : leftover.values()) {
                    winner.getWorld().dropItemNaturally(winner.getLocation(), rest);
                }
            }
        }

        // statisztika a /kothtop-hoz
        String path = "wins." + winnerId;
        statsCfg.set(path, statsCfg.getInt(path, 0) + 1);
        statsCfg.set("names." + winnerId, winner.getName());
        save(statsCfg, statsFile);

        Bukkit.broadcastMessage("§6§l" + winner.getName() + " elfoglalta a(z) " + koth.name + " KOTH-ot!");
    }

    // ================================================================== terulet kijelolo palca

    private ItemStack createWand() {
        ItemStack wand = new ItemStack(Material.BLAZE_ROD, 1);
        ItemMeta meta = wand.getItemMeta();
        meta.setDisplayName("§6KOTH pálca");
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        wand.setItemMeta(meta);
        return wand;
    }

    private boolean isWand(ItemStack item) {
        if (item == null || item.getType() != Material.BLAZE_ROD || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    @EventHandler
    public void onWandUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) {
            return;
        }
        if (!isWand(e.getItem())) {
            return;
        }
        Player player = e.getPlayer();
        if (!player.hasPermission("drugzkoth.admin")) {
            return;
        }
        Location loc = e.getClickedBlock().getLocation();
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            e.setCancelled(true);
            pos1.put(player.getUniqueId(), loc);
            player.sendMessage("§aElső pont beállítva: " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ());
        } else if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            e.setCancelled(true);
            pos2.put(player.getUniqueId(), loc);
            player.sendMessage("§aMásodik pont beállítva: " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ());
        }
    }

    // ================================================================== parancsok

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName().toLowerCase()) {
            case "kothtop":
                return cmdTop(sender);
            case "kothwand":
                return cmdWand(sender);
            case "kothcreate":
                return cmdCreate(sender, args);
            case "kothreward":
                return cmdReward(sender, args);
            case "kothrewarddelete":
                return cmdRewardDelete(sender, args);
            case "kothdelete":
                return cmdDelete(sender, args);
            default:
                return false;
        }
    }

    private boolean cmdTop(CommandSender sender) {
        ConfigurationSection wins = statsCfg.getConfigurationSection("wins");
        if (wins == null || wins.getKeys(false).isEmpty()) {
            sender.sendMessage("§eMég nincs KOTH győztes.");
            return true;
        }
        List<Map.Entry<String, Integer>> entries = new ArrayList<>();
        for (String id : wins.getKeys(false)) {
            entries.add(Map.entry(id, wins.getInt(id)));
        }
        entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));

        sender.sendMessage("§6§lKOTH top");
        int rank = 1;
        for (Map.Entry<String, Integer> entry : entries) {
            if (rank > 10) {
                break;
            }
            String name = statsCfg.getString("names." + entry.getKey(), "ismeretlen");
            sender.sendMessage("§e#" + rank + " §f" + name + " §7- §a" + entry.getValue() + " győzelem");
            rank++;
        }
        return true;
    }

    private boolean cmdWand(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Ezt a parancsot csak jatekos hasznalhatja.");
            return true;
        }
        player.getInventory().addItem(createWand());
        player.sendMessage("§aBal klikk: első pont, jobb klikk: második pont.");
        return true;
    }

    private boolean cmdCreate(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Ezt a parancsot csak jatekos hasznalhatja.");
            return true;
        }
        if (args.length < 2) {
            player.sendMessage("§cHasználat: /kothcreate <név> <foglalási idő másodpercben>");
            return true;
        }
        String name = args[0];
        if (!NAME_PATTERN.matcher(name).matches()) {
            player.sendMessage("§cA név csak betűt, számot, _ és - jelet tartalmazhat.");
            return true;
        }
        if (koths.containsKey(name.toLowerCase())) {
            player.sendMessage("§cMár van ilyen nevű KOTH.");
            return true;
        }
        int seconds;
        try {
            seconds = Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            seconds = -1;
        }
        if (seconds < 1) {
            player.sendMessage("§cA foglalási idő egy pozitív egész szám (másodperc) legyen.");
            return true;
        }
        Location a = pos1.get(player.getUniqueId());
        Location b = pos2.get(player.getUniqueId());
        if (a == null || b == null) {
            player.sendMessage("§cElőbb jelöld ki a területet a /kothwand pálcával.");
            return true;
        }
        if (a.getWorld() == null || !a.getWorld().equals(b.getWorld())) {
            player.sendMessage("§cA két pontnak ugyanabban a világban kell lennie.");
            return true;
        }

        String base = "koths." + name;
        kothCfg.set(base + ".world", a.getWorld().getName());
        kothCfg.set(base + ".x1", a.getBlockX());
        kothCfg.set(base + ".y1", a.getBlockY());
        kothCfg.set(base + ".z1", a.getBlockZ());
        kothCfg.set(base + ".x2", b.getBlockX());
        kothCfg.set(base + ".y2", b.getBlockY());
        kothCfg.set(base + ".z2", b.getBlockZ());
        kothCfg.set(base + ".seconds", seconds);
        save(kothCfg, kothFile);

        koths.put(name.toLowerCase(), new Koth(name, a.getWorld().getName(),
                a.getBlockX(), a.getBlockY(), a.getBlockZ(),
                b.getBlockX(), b.getBlockY(), b.getBlockZ(), seconds));

        player.sendMessage("§aA(z) " + name + " KOTH létrejött (" + seconds + " mp).");
        return true;
    }

    private boolean cmdReward(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[0].equalsIgnoreCase("list")) {
            return cmdRewardList(sender, args[1]);
        }
        if (args.length < 3 || !args[0].equalsIgnoreCase("add")) {
            sender.sendMessage("§cHasználat: /kothreward add <KOTH neve> <százalék>");
            sender.sendMessage("§cVagy: /kothreward list <KOTH neve>");
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Ezt a parancsot csak jatekos hasznalhatja.");
            return true;
        }
        Koth koth = koths.get(args[1].toLowerCase());
        if (koth == null) {
            player.sendMessage("§cNincs ilyen nevű KOTH: " + args[1]);
            return true;
        }
        double chance;
        try {
            chance = Double.parseDouble(args[2].replace(',', '.').replace("%", ""));
        } catch (NumberFormatException ex) {
            chance = -1;
        }
        if (chance <= 0 || chance > 100) {
            player.sendMessage("§cA százalék 0 és 100 közötti szám legyen.");
            return true;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            player.sendMessage("§cTarts egy itemet a kezedben.");
            return true;
        }

        String key = koth.name.toLowerCase();
        List<Reward> list = rewards.computeIfAbsent(key, k -> new ArrayList<>());
        ItemStack copy = hand.clone();
        list.add(new Reward(copy, chance));
        saveRewards(key);

        player.sendMessage("§aJutalom hozzáadva a(z) " + koth.name + " KOTH-hoz: "
                + copy.getAmount() + "x " + copy.getType().name() + " (" + chance + "%)");
        return true;
    }

    private boolean cmdRewardList(CommandSender sender, String kothName) {
        Koth koth = koths.get(kothName.toLowerCase());
        if (koth == null) {
            sender.sendMessage("§cNincs ilyen nevű KOTH: " + kothName);
            return true;
        }
        List<Reward> list = rewards.get(koth.name.toLowerCase());
        if (list == null || list.isEmpty()) {
            sender.sendMessage("§eA(z) " + koth.name + " KOTH-hoz nincs jutalom megadva.");
            return true;
        }
        sender.sendMessage("§6§l" + koth.name + " jutalmai");
        for (int i = 0; i < list.size(); i++) {
            Reward r = list.get(i);
            sender.sendMessage("§e#" + (i + 1) + " §f" + r.item.getAmount() + "x " + r.item.getType().name()
                    + " §7- §a" + r.chance + "%");
        }
        return true;
    }

    private boolean cmdRewardDelete(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§cHasználat: /kothrewarddelete <KOTH neve> <sorszám>");
            return true;
        }
        Koth koth = koths.get(args[0].toLowerCase());
        if (koth == null) {
            sender.sendMessage("§cNincs ilyen nevű KOTH: " + args[0]);
            return true;
        }
        String key = koth.name.toLowerCase();
        List<Reward> list = rewards.get(key);
        int number;
        try {
            number = Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            number = -1;
        }
        if (list == null || number < 1 || number > list.size()) {
            sender.sendMessage("§cÉrvénytelen sorszám. A sorszámokat a /kothreward list " + koth.name + " mutatja.");
            return true;
        }
        Reward removed = list.remove(number - 1);
        saveRewards(key);
        sender.sendMessage("§aJutalom törölve: " + removed.item.getAmount() + "x " + removed.item.getType().name()
                + " (" + removed.chance + "%)");
        return true;
    }

    private boolean cmdDelete(CommandSender sender, String[] args) {
        if (args.length < 1) {
            sender.sendMessage("§cHasználat: /kothdelete <KOTH neve>");
            return true;
        }
        Koth koth = koths.remove(args[0].toLowerCase());
        if (koth == null) {
            sender.sendMessage("§cNincs ilyen nevű KOTH: " + args[0]);
            return true;
        }
        kothCfg.set("koths." + koth.name, null);
        save(kothCfg, kothFile);

        String key = koth.name.toLowerCase();
        rewards.remove(key);
        rewardCfg.set("rewards." + key, null);
        save(rewardCfg, rewardFile);

        sender.sendMessage("§aA(z) " + koth.name + " KOTH és a jutalmai törölve.");
        return true;
    }
}
