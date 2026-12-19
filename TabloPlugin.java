package com.tablo;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.GlowItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * SkiletCraft SkillPvP 15x6 (15 genişlik x 6 yükseklik) reklam panosu plugini.
 * /tablo yazınca eline tek eşya verir; duvarın alt-sol köşesine sağ tıklayınca
 * 90 adet sabit GlowItemFrame + özel harita ile tek parça dev pano kurar.
 * Reload ve restart sonrası da kalıcıdır.
 */
public class TabloPlugin extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final int COLS = 15;
    private static final int ROWS = 6;
    private static final int TILE_SIZE = 128;

    private NamespacedKey itemKey;
    private NamespacedKey frameTagKey;
    private NamespacedKey panoIdKey;

    private BufferedImage[][] tiles;
    private File mapsFile;
    private YamlConfiguration mapsConfig;

    @Override
    public void onEnable() {
        this.itemKey = new NamespacedKey(this, "skilet_pano_item");
        this.frameTagKey = new NamespacedKey(this, "skilet_pano_frame");
        this.panoIdKey = new NamespacedKey(this, "skilet_pano_id");

        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        this.mapsFile = new File(getDataFolder(), "maps.yml");
        this.mapsConfig = mapsFile.exists()
                ? YamlConfiguration.loadConfiguration(mapsFile)
                : new YamlConfiguration();

        if (!loadImageTiles()) {
            getLogger().severe("pano.png bulunamadı veya okunamadı!");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // Reload / restart sonrası kayıtlı tüm haritalara resmi geri bağla
        restoreSavedMaps();

        PluginCommand cmd = getCommand("tablo");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("TabloPlugin (15x6 SkiletCraft) aktif! /tablo ile panoyu eline al.");
    }

    private boolean loadImageTiles() {
        try (InputStream is = getResource("pano.png")) {
            if (is == null) return false;
            BufferedImage full = ImageIO.read(is);
            if (full == null) return false;

            tiles = new BufferedImage[COLS][ROWS];
            for (int c = 0; c < COLS; c++) {
                for (int r = 0; r < ROWS; r++) {
                    tiles[c][r] = full.getSubimage(c * TILE_SIZE, r * TILE_SIZE, TILE_SIZE, TILE_SIZE);
                }
            }
            return true;
        } catch (IOException e) {
            getLogger().warning("pano.png okuma hatası: " + e.getMessage());
            return false;
        }
    }

    private void restoreSavedMaps() {
        int restored = 0;
        for (String key : mapsConfig.getKeys(false)) {
            try {
                int mapId = Integer.parseInt(key);
                int col = mapsConfig.getInt(key + ".c");
                int row = mapsConfig.getInt(key + ".r");
                if (col < 0 || col >= COLS || row < 0 || row >= ROWS) continue;
                @SuppressWarnings("deprecation")
                MapView view = Bukkit.getMap(mapId);
                if (view != null) {
                    applyRenderer(view, tiles[col][row]);
                    restored++;
                }
            } catch (Exception ignored) {
            }
        }
        if (restored > 0) {
            getLogger().info("Kayıtlı " + restored + " pano haritası geri yüklendi.");
        }
    }

    private void applyRenderer(MapView view, BufferedImage tile) {
        for (MapRenderer existing : List.copyOf(view.getRenderers())) {
            view.removeRenderer(existing);
        }
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
        view.addRenderer(new StaticTileRenderer(tile));
    }

    private static class StaticTileRenderer extends MapRenderer {
        private final BufferedImage image;
        private boolean rendered = false;

        StaticTileRenderer(BufferedImage image) {
            super(false);
            this.image = image;
        }

        @Override
        public void render(MapView map, MapCanvas canvas, Player player) {
            if (rendered) return;
            canvas.drawImage(0, 0, image);
            rendered = true;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Bu komutu sadece oyuncular kullanabilir!");
            return true;
        }
        if (!player.hasPermission("tablo.use")) {
            player.sendMessage(ChatColor.RED + "Bu komutu kullanmak için yetkin yok!");
            return true;
        }

        if (args.length > 0 && (args[0].equalsIgnoreCase("sil") || args[0].equalsIgnoreCase("kaldir") || args[0].equalsIgnoreCase("kaldır"))) {
            int removed = removeNearestPano(player.getLocation(), 20.0);
            if (removed > 0) {
                player.sendMessage(ChatColor.GREEN + "En yakın SkiletCraft panosu kaldırıldı (" + removed + " parça).");
            } else {
                player.sendMessage(ChatColor.YELLOW + "20 blok yakınında kaldırılacak pano bulunamadı.");
            }
            return true;
        }

        player.getInventory().addItem(createPanoItem());
        player.sendMessage(ChatColor.GOLD + "✦ " + ChatColor.YELLOW + "15x6 SkiletCraft panosu eline verildi!");
        player.sendMessage(ChatColor.GRAY + "Duvarın " + ChatColor.WHITE + "alt-sol köşesine" + ChatColor.GRAY + " sağ tıkla, 15x6 tam pano olarak kurulur.");
        return true;
    }

    private ItemStack createPanoItem() {
        ItemStack item = new ItemStack(Material.GLOW_ITEM_FRAME, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "" + ChatColor.BOLD + "SkiletCraft Pano (15x6)");
            meta.setLore(Arrays.asList(
                    ChatColor.YELLOW + "SkillPvP Reklam Panosu",
                    ChatColor.GRAY + "Boyut: " + ChatColor.WHITE + "15 genişlik x 6 yükseklik",
                    ChatColor.GRAY + "Duvarın " + ChatColor.AQUA + "alt-sol köşesine" + ChatColor.GRAY + " sağ tıkla!"
            ));
            meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler
    public void onPlace(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack item = event.getItem();
        if (item == null || !item.hasItemMeta()) return;
        if (!item.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE)) return;

        event.setCancelled(true);

        Block clicked = event.getClickedBlock();
        BlockFace face = event.getBlockFace();
        if (clicked == null) return;

        if (face != BlockFace.NORTH && face != BlockFace.SOUTH && face != BlockFace.EAST && face != BlockFace.WEST) {
            event.getPlayer().sendMessage(ChatColor.RED + "Lütfen düz bir duvarın yan yüzeyine (kuzey/güney/doğu/batı) sağ tıkla!");
            return;
        }

        // Bakan kişiye göre sağ yön: up(0,1,0) x face
        int rx = face.getModZ();
        int rz = -face.getModX();

        Player player = event.getPlayer();
        World world = clicked.getWorld();
        Block startFrameBlock = clicked.getRelative(face);
        String panoId = UUID.randomUUID().toString().substring(0, 8);

        int placed = 0;
        for (int c = 0; c < COLS; c++) {
            for (int r = 0; r < ROWS; r++) {
                // r=0 -> üst (dy=5), r=5 -> alt (dy=0)
                int dy = (ROWS - 1) - r;
                int fx = startFrameBlock.getX() + rx * c;
                int fy = startFrameBlock.getY() + dy;
                int fz = startFrameBlock.getZ() + rz * c;

                Location loc = new Location(world, fx, fy, fz);
                final int col = c;
                final int row = r;

                MapView view = Bukkit.createMap(world);
                applyRenderer(view, tiles[col][row]);
                view.setLocked(true);

                int mapId = view.getId();
                mapsConfig.set(mapId + ".c", col);
                mapsConfig.set(mapId + ".r", row);

                ItemStack mapItem = new ItemStack(Material.FILLED_MAP);
                MapMeta mapMeta = (MapMeta) mapItem.getItemMeta();
                if (mapMeta != null) {
                    mapMeta.setMapView(view);
                    mapItem.setItemMeta(mapMeta);
                }

                world.spawn(loc, GlowItemFrame.class, frame -> {
                    frame.setFacingDirection(face, true);
                    frame.setItem(mapItem, false);
                    frame.setFixed(true);
                    frame.setVisible(true);
                    frame.setPersistent(true);
                    PersistentDataContainer pdc = frame.getPersistentDataContainer();
                    pdc.set(frameTagKey, PersistentDataType.BYTE, (byte) 1);
                    pdc.set(panoIdKey, PersistentDataType.STRING, panoId);
                });
                placed++;
            }
        }

        try {
            mapsConfig.save(mapsFile);
        } catch (IOException e) {
            getLogger().warning("maps.yml kaydedilemedi: " + e.getMessage());
        }

        world.playSound(startFrameBlock.getLocation(), Sound.ENTITY_ITEM_FRAME_PLACE, 1.2f, 1.0f);
        player.sendMessage(ChatColor.GOLD + "✦ " + ChatColor.GREEN + "15x6 SkiletCraft panosu kuruldu! "
                + ChatColor.GRAY + "(" + placed + " parça, ID: " + panoId + ")");
    }

    private int removeNearestPano(Location loc, double maxDist) {
        World world = loc.getWorld();
        if (world == null) return 0;

        String nearestId = null;
        double best = maxDist * maxDist;
        for (Entity e : world.getNearbyEntities(loc, maxDist, maxDist, maxDist)) {
            if (!(e instanceof GlowItemFrame frame)) continue;
            PersistentDataContainer pdc = frame.getPersistentDataContainer();
            if (!pdc.has(frameTagKey, PersistentDataType.BYTE)) continue;
            double d = frame.getLocation().distanceSquared(loc);
            if (d < best) {
                best = d;
                nearestId = pdc.get(panoIdKey, PersistentDataType.STRING);
            }
        }
        if (nearestId == null) return 0;

        int removed = 0;
        for (GlowItemFrame frame : world.getEntitiesByClass(GlowItemFrame.class)) {
            if (nearestId.equals(frame.getPersistentDataContainer().get(panoIdKey, PersistentDataType.STRING))) {
                frame.remove();
                removed++;
            }
        }
        return removed;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return Arrays.asList("al", "sil");
        }
        return List.of();
    }
}
