package pl.deathbackup;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class DeathBackup extends JavaPlugin implements Listener, TabExecutor {

    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");
    private static final int PAGE_SIZE = 45;

    enum Type { LIST, PREVIEW }

    static final class Holder implements InventoryHolder {
        final Type type;
        final UUID target;
        final String name;
        final int page;
        final long deathId;
        final List<Long> ids;
        Inventory inv;

        Holder(Type type, UUID target, String name, int page, long deathId, List<Long> ids) {
            this.type = type;
            this.target = target;
            this.name = name;
            this.page = page;
            this.deathId = deathId;
            this.ids = ids;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    @Override
    public void onEnable() {
        new File(getDataFolder(), "data").mkdirs();
        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("backup").setExecutor(this);
    }

    // ------------------------------------------------------------ dane

    private File fileOf(UUID id) {
        return new File(new File(getDataFolder(), "data"), id + ".yml");
    }

    private List<Long> deathIds(YamlConfiguration cfg) {
        List<Long> list = new ArrayList<>();
        ConfigurationSection sec = cfg.getConfigurationSection("deaths");
        if (sec == null) return list;
        for (String key : sec.getKeys(false)) {
            try {
                list.add(Long.parseLong(key.substring(1)));
            } catch (NumberFormatException ignored) {
            }
        }
        list.sort(Comparator.reverseOrder());
        return list;
    }

    /** Zwraca 41 slotow: 0-35 ekwipunek, 36-39 zbroja (buty..helm), 40 druga reka. */
    private ItemStack[] readItems(UUID target, long deathId) {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(fileOf(target));
        List<?> raw = cfg.getList("deaths.d" + deathId + ".items");
        ItemStack[] items = new ItemStack[41];
        if (raw == null) return items;
        for (int i = 0; i < Math.min(41, raw.size()); i++) {
            if (raw.get(i) instanceof ItemStack s) items[i] = s;
        }
        return items;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        File f = fileOf(p.getUniqueId());
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(f);
        long now = System.currentTimeMillis();
        String base = "deaths.d" + now;

        cfg.set("name", p.getName());
        cfg.set(base + ".items", Arrays.asList(p.getInventory().getContents()));

        Component msg = e.deathMessage();
        cfg.set(base + ".cause", msg == null ? "nieznana" : PlainTextComponentSerializer.plainText().serialize(msg));

        Location l = p.getLocation();
        cfg.set(base + ".location", l.getWorld().getName() + " " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ());

        try {
            cfg.save(f);
        } catch (IOException ex) {
            getLogger().warning("Nie udalo sie zapisac smierci gracza " + p.getName() + ": " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------ komenda

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player admin)) {
            sender.sendMessage("Ta komenda dziala tylko w grze.");
            return true;
        }
        if (!admin.hasPermission("deathbackup.use")) {
            admin.sendMessage(Component.text("Brak uprawnien.", NamedTextColor.RED));
            return true;
        }
        if (args.length < 1) {
            admin.sendMessage(Component.text("Uzycie: /backup <nick>", NamedTextColor.RED));
            return true;
        }
        OfflinePlayer t = Bukkit.getOfflinePlayer(args[0]);
        if (!fileOf(t.getUniqueId()).exists()) {
            admin.sendMessage(Component.text("Brak zapisanych smierci dla gracza " + args[0] + ".", NamedTextColor.RED));
            return true;
        }
        openList(admin, t.getUniqueId(), t.getName() != null ? t.getName() : args[0], 0);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            String pref = args[0].toLowerCase(Locale.ROOT);
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(pref)) out.add(p.getName());
            }
        }
        return out;
    }

    // ------------------------------------------------------------ GUI

    private Component line(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private ItemStack named(Material m, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(m);
        it.editMeta(meta -> {
            meta.displayName(name);
            if (lore != null) meta.lore(lore);
        });
        return it;
    }

    private ItemStack filler() {
        return named(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), null);
    }

    private void openList(Player admin, UUID target, String name, int page) {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(fileOf(target));
        List<Long> all = deathIds(cfg);
        int maxPage = Math.max(0, (all.size() - 1) / PAGE_SIZE);
        int pg = Math.max(0, Math.min(page, maxPage));
        int from = pg * PAGE_SIZE;
        int to = Math.min(all.size(), from + PAGE_SIZE);
        List<Long> ids = new ArrayList<>(all.subList(from, to));

        Holder h = new Holder(Type.LIST, target, name, pg, 0L, ids);
        Inventory inv = Bukkit.createInventory(h, 54, Component.text("Smierci: " + name + " (" + all.size() + ")"));
        h.inv = inv;

        for (int i = 0; i < ids.size(); i++) {
            long id = ids.get(i);
            String base = "deaths.d" + id;
            inv.setItem(i, named(Material.SKELETON_SKULL,
                    line(FMT.format(Instant.ofEpochMilli(id).atZone(ZONE)), NamedTextColor.RED),
                    List.of(
                            line(cfg.getString(base + ".cause", "nieznana"), NamedTextColor.GRAY),
                            line(cfg.getString(base + ".location", "?"), NamedTextColor.DARK_GRAY),
                            Component.empty(),
                            line("PPM - podglad ekwipunku", NamedTextColor.YELLOW))));
        }
        for (int i = 45; i < 54; i++) inv.setItem(i, filler());
        if (pg > 0) inv.setItem(45, named(Material.ARROW, line("Poprzednia strona", NamedTextColor.WHITE), null));
        if (pg < maxPage) inv.setItem(53, named(Material.ARROW, line("Nastepna strona", NamedTextColor.WHITE), null));
        inv.setItem(49, named(Material.BOOK, line("Strona " + (pg + 1) + "/" + (maxPage + 1), NamedTextColor.WHITE), null));

        admin.openInventory(inv);
    }

    private void openPreview(Player admin, Holder from, long deathId) {
        ItemStack[] items = readItems(from.target, deathId);
        Holder h = new Holder(Type.PREVIEW, from.target, from.name, from.page, deathId, null);
        Inventory inv = Bukkit.createInventory(h, 54,
                Component.text("Ekwipunek: " + FMT.format(Instant.ofEpochMilli(deathId).atZone(ZONE))));
        h.inv = inv;

        for (int i = 9; i <= 35; i++) inv.setItem(i - 9, items[i]);   // glowny ekwipunek
        for (int i = 0; i <= 8; i++) inv.setItem(27 + i, items[i]);    // pasek szybkiego dostepu
        for (int i = 36; i < 54; i++) inv.setItem(i, filler());
        inv.setItem(36, items[39]); // helm
        inv.setItem(37, items[38]); // napiersnik
        inv.setItem(38, items[37]); // spodnie
        inv.setItem(39, items[36]); // buty
        inv.setItem(40, items[40]); // druga reka

        inv.setItem(45, named(Material.ARROW, line("Wroc do listy", NamedTextColor.WHITE), null));
        inv.setItem(49, named(Material.LIME_DYE, line("Przywroc przedmioty graczowi " + from.name, NamedTextColor.GREEN),
                List.of(line("Kliknij, aby oddac te przedmioty", NamedTextColor.GRAY))));

        admin.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getInventory()) return;
        if (!(e.getWhoClicked() instanceof Player admin)) return;
        if (!admin.hasPermission("deathbackup.use")) return;

        int slot = e.getRawSlot();

        if (h.type == Type.LIST) {
            if (slot >= 0 && slot < h.ids.size() && e.getClick().isRightClick()) {
                openPreview(admin, h, h.ids.get(slot));
            } else if (slot == 45 && h.page > 0) {
                openList(admin, h.target, h.name, h.page - 1);
            } else if (slot == 53 && e.getCurrentItem() != null && e.getCurrentItem().getType() == Material.ARROW) {
                openList(admin, h.target, h.name, h.page + 1);
            }
        } else {
            if (slot == 45) {
                openList(admin, h.target, h.name, h.page);
            } else if (slot == 49) {
                restore(admin, h);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    // ------------------------------------------------------------ przywracanie

    private static boolean empty(ItemStack s) {
        return s == null || s.getType().isAir();
    }

    private void give(Player t, ItemStack s) {
        if (empty(s)) return;
        for (ItemStack left : t.getInventory().addItem(s.clone()).values()) {
            t.getWorld().dropItemNaturally(t.getLocation(), left);
        }
    }

    private void restore(Player admin, Holder h) {
        Player t = Bukkit.getPlayer(h.target);
        if (t == null) {
            admin.sendMessage(Component.text("Gracz " + h.name + " musi byc online, zeby dostac przedmioty.", NamedTextColor.RED));
            return;
        }
        ItemStack[] items = readItems(h.target, h.deathId);
        PlayerInventory pi = t.getInventory();

        if (!empty(items[39]) && empty(pi.getHelmet())) pi.setHelmet(items[39].clone()); else give(t, items[39]);
        if (!empty(items[38]) && empty(pi.getChestplate())) pi.setChestplate(items[38].clone()); else give(t, items[38]);
        if (!empty(items[37]) && empty(pi.getLeggings())) pi.setLeggings(items[37].clone()); else give(t, items[37]);
        if (!empty(items[36]) && empty(pi.getBoots())) pi.setBoots(items[36].clone()); else give(t, items[36]);
        if (!empty(items[40]) && empty(pi.getItemInOffHand())) pi.setItemInOffHand(items[40].clone()); else give(t, items[40]);
        for (int i = 0; i <= 35; i++) give(t, items[i]);

        admin.closeInventory();
        admin.sendMessage(Component.text("Przywrocono przedmioty graczowi " + h.name + ".", NamedTextColor.GREEN));
        t.sendMessage(Component.text("Admin przywrocil Ci ekwipunek sprzed smierci.", NamedTextColor.GREEN));
    }
}
