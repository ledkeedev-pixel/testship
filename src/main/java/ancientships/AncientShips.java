package ancientships;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.io.File;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

public final class AncientShips extends JavaPlugin implements Listener {
    private static final String[] DEFAULTS = {"egyptian_reed_boat", "viking_longship", "greek_trireme",
            "roman_corbita", "celtic_veneti_ship", "phoenician_cargo_ship", "penteconter", "bireme", "quinquereme", "liburna"};

    NamespacedKey shipKey;
    private final Map<String, ShipType> types = new LinkedHashMap<>();
    private final Map<UUID, Ship> ships = new HashMap<>();
    private final Map<UUID, Integer> previousViewDistances = new HashMap<>();
    private final Map<UUID, Double> previousCameraDistances = new HashMap<>();
    private YamlConfiguration data;

    /** Marks our menus so clicks in them can be blocked. */
    private static final class Menu implements InventoryHolder {
        Inventory inventory;
        final List<String> ids = new ArrayList<>();
        @Override public Inventory getInventory() { return inventory; }
    }

    @Override public void onEnable() {
        NativeDeck.checkAvailable();
        shipKey = new NamespacedKey(this, "ship");
        loadTypes();
        loadShips();
        save(); // persist the one-time legacy barrier cleanup
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1, 1);
        getServer().getScheduler().runTaskTimer(this, this::save, 1200, 1200);
    }

    @Override public void onDisable() {
        if (data != null) save();
        restoreViewDistances();
        ships.values().forEach(Ship::despawn);
    }

    private void extendViewDistance(Player player, Ship ship) {
        int current = player.getViewDistance();
        int target = Math.min(16, (int) Math.ceil((ship.type.bow + ship.type.stern) / 2));
        if (target > current) {
            previousViewDistances.putIfAbsent(player.getUniqueId(), current);
            player.setViewDistance(target);
        }
        AttributeInstance camera = player.getAttribute(Attribute.CAMERA_DISTANCE);
        if (camera != null) {
            double currentCamera = camera.getBaseValue();
            double targetCamera = Math.max(6, Math.min(16, (ship.type.bow + ship.type.stern) / 2));
            if (targetCamera > currentCamera) {
                previousCameraDistances.putIfAbsent(player.getUniqueId(), currentCamera);
                camera.setBaseValue(targetCamera);
            }
        }
    }

    private void restoreViewDistance(Player player) {
        Integer previous = previousViewDistances.remove(player.getUniqueId());
        if (previous != null) player.setViewDistance(previous);
        Double previousCamera = previousCameraDistances.remove(player.getUniqueId());
        if (previousCamera != null) {
            AttributeInstance camera = player.getAttribute(Attribute.CAMERA_DISTANCE);
            if (camera != null) camera.setBaseValue(previousCamera);
        }
    }

    private void restoreViewDistances() {
        for (Player player : getServer().getOnlinePlayers()) restoreViewDistance(player);
        previousViewDistances.clear();
    }

    private void loadTypes() {
        // Install newly added stock ships on upgrades, preserving installed custom models/configuration.
        for(String id:DEFAULTS)for(String f:new String[]{"ship.yml","model.json","texture.png"}) {
            String path="ships/"+id+"/"+f;
            if(!new File(getDataFolder(),path).isFile())saveResource(path,false);
        }
        types.keySet().forEach(id -> getServer().removeRecipe(new NamespacedKey(this, id)));
        types.clear();
        File[] folders = new File(getDataFolder(), "ships").listFiles(File::isDirectory);
        if (folders == null) return;
        Arrays.sort(folders);
        for (File folder : folders) {
            try {
                if (!new File(folder, "ship.yml").isFile() || !new File(folder, "model.json").isFile()
                        || !new File(folder, "texture.png").isFile())
                    throw new IllegalStateException("needs ship.yml, model.json and texture.png");
                ShipType t = new ShipType(folder);
                ShapedRecipe recipe = new ShapedRecipe(new NamespacedKey(this, t.id), item(t));
                recipe.shape(t.shape);
                t.ingredients.forEach((key, material) -> recipe.setIngredient(key.charValue(), material));
                getServer().addRecipe(recipe);
                types.put(t.id, t);
            } catch (Exception e) {
                getLogger().warning("Skipped ship '" + folder.getName() + "': " + e.getMessage());
            }
        }
        try {
            PackBuilder.build(types.values(), new File(getDataFolder(), "AncientShips_resource_pack.zip"));
        } catch (Exception e) {
            getLogger().warning("Could not build the resource pack: " + e.getMessage());
        }
        getServer().getOnlinePlayers().forEach(this::discover);
    }

    ItemStack item(ShipType t) {
        ItemStack stack = new ItemStack(Material.STICK);
        ItemMeta meta = stack.getItemMeta();
        meta.itemName(Component.text(t.name));
        meta.setItemModel(new NamespacedKey("ancientships", t.id));
        meta.setMaxStackSize(1);
        meta.getPersistentDataContainer().set(shipKey, PersistentDataType.STRING, t.id);
        stack.setItemMeta(meta);
        return stack;
    }

    private String shipId(ItemStack s) {
        if (s == null || !s.hasItemMeta()) return null;
        return s.getItemMeta().getPersistentDataContainer().get(shipKey, PersistentDataType.STRING);
    }

    // ---------------- saving ----------------

    private void loadShips() {
        data = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "data.yml"));
        ConfigurationSection all = data.getConfigurationSection("ships");
        if (all == null) return;
        for (String key : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(key);
            World savedWorld = Bukkit.getWorld(UUID.fromString(s.getString("world")));
            if (savedWorld != null && s.contains("deck")) {
                Ship.restoreSavedDeck(savedWorld, s.getMapList("deck"));
                data.set("ships." + key + ".deck", null);
            }
            ShipType t = types.get(s.getString("type"));
            if (t == null) continue; // left in the file until its folder works again
            Ship ship = new Ship(UUID.fromString(key), UUID.fromString(s.getString("owner")),
                    savedWorld == null ? UUID.fromString(s.getString("world")) : savedWorld.getUID(),
                    t, s.getDouble("x"), s.getDouble("y"),
                    s.getDouble("z"), (float) s.getDouble("yaw"));
            if (ship.cargo != null) {
                List<?> items = s.getList("cargo", List.of());
                for (int i = 0; i < Math.min(items.size(), ship.cargo.getSize()); i++)
                    ship.cargo.setItem(i, (ItemStack) items.get(i));
            }
            ships.put(ship.id, ship);
        }
    }

    private boolean save() {
        for (Ship ship : ships.values()) {
            String path = "ships." + ship.id + ".";
            data.set(path + "type", ship.type.id);
            data.set(path + "owner", ship.owner.toString());
            data.set(path + "world", ship.world.toString());
            data.set(path + "x", ship.x);
            data.set(path + "y", ship.surface);
            data.set(path + "z", ship.z);
            data.set(path + "yaw", ship.yaw);
            if (ship.cargo != null) data.set(path + "cargo", Arrays.asList(ship.cargo.getContents()));
        }
        try {
            data.save(new File(getDataFolder(), "data.yml"));
            return true;
        } catch (Exception e) {
            getLogger().severe("Could not save ships: " + e.getMessage());
            return false;
        }
    }

    private void tick() {
        for (Ship ship : ships.values()) {
            World w = getServer().getWorld(ship.world);
            if (w == null || !ship.loaded(w)) {
                if (ship.hasEntities()) ship.despawn();
                continue;
            }
            if (!ship.spawned()) ship.spawn(this);
            else ship.tick(ships.values());
        }
    }

    // ---------------- launching, boarding, packing up ----------------

    @EventHandler public void onLaunch(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        boolean offHand = e.getHand() == EquipmentSlot.OFF_HAND;
        ItemStack held = offHand ? p.getInventory().getItemInOffHand() : p.getInventory().getItemInMainHand();
        String id = shipId(held);
        if (id == null) return;
        e.setCancelled(true);
        ShipType t = types.get(id);
        Block water = p.getTargetBlockExact(8, FluidCollisionMode.SOURCE_ONLY);
        if (t == null || water == null || water.getType() != Material.WATER) {
            p.sendMessage("Aim at open water to launch a ship.");
            return;
        }
        // centre the ship far enough out that the stern doesn't hit the player
        double r = Math.toRadians(p.getYaw());
        double sternReach = Math.max(0,-t.hullRegions.stream().mapToDouble(DeckLayout.Region::minForward).min().orElse(-t.stern));
        double x = water.getX() + 0.5 - Math.sin(r) * (sternReach+0.4), z = water.getZ() + 0.5 + Math.cos(r) * (sternReach+0.4);
        Ship ship = new Ship(UUID.randomUUID(), p.getUniqueId(), water.getWorld().getUID(), t,
                x, water.getY() + 0.9, z, p.getYaw());
        if (!ship.fits(water.getWorld(), x, z, p.getYaw(), ships.values())) {
            p.sendMessage("Not enough open water: this ship needs about " + (int) Math.ceil(t.bow + t.stern)
                    + " by " + (int) Math.ceil(t.halfWidth * 2) + " blocks ahead of you.");
            return;
        }
        ships.put(ship.id, ship);
        ship.spawn(this);
        ItemStack remaining = held.getAmount() > 1 ? held.clone() : new ItemStack(Material.AIR);
        if (held.getAmount() > 1) remaining.setAmount(held.getAmount() - 1);
        if (offHand) p.getInventory().setItemInOffHand(remaining);
        else p.getInventory().setItemInMainHand(remaining);
        save();
    }

    private Ship shipOf(Entity e) {
        String tag = e.getPersistentDataContainer().get(shipKey, PersistentDataType.STRING);
        return tag == null ? null : ships.get(UUID.fromString(tag.split(":")[0]));
    }

    private boolean mayManage(Player p, Ship s) {
        return s.owner.equals(p.getUniqueId()) || p.hasPermission("ancientships.admin");
    }

    /** Right-click a seat or the side of the hull to sit; sneak and right-click to open cargo. */
    @EventHandler public void onUse(PlayerInteractEntityEvent e) {
        Entity button = e.getRightClicked();
        if (e.getHand() != EquipmentSlot.HAND) {
            if (button instanceof HappyGhast && shipOf(button) != null) e.setCancelled(true);
            return;
        }
        if (!(button instanceof Interaction) && !(button instanceof HappyGhast)) return;
        Ship ship = shipOf(button);
        if (ship == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (p.isSneaking()) {
            if (ship.cargo != null && mayManage(p, ship)) p.openInventory(ship.cargo);
            return;
        }
        int seat = Integer.parseInt(button.getPersistentDataContainer()
                .get(shipKey, PersistentDataType.STRING).split(":")[1]);
        if(seat<=-4 && ship.startClimb(p,-4-seat))return;
        if (seat < 0) {
            if(p.getVehicle()!=null)return;
            if(ship.hasWalker(p)) {
                // A collider can intercept the invisible seat click target.
                // Pick a nearby real bench, never an arbitrary seat across the deck.
                seat=ship.closestFreeSeat(p,3.25);
                if(seat<0)return;
            } else {
                int ladder=ship.nearbyLadder(p,1.8);
                if(ladder>=0&&ship.startClimb(p,ladder))return;
                for (seat = 0; seat < ship.seats.size() && ship.rider(seat) != null; seat++) { }
            }
        }
        board(p,ship,seat);
    }

    private boolean board(Player p,Ship ship,int seat) {
        if(seat<0||seat>=ship.seats.size()||ship.rider(seat)!=null)return false;
        if(p.getVehicle()!=null && !p.leaveVehicle())return false;
        extendViewDistance(p, ship);
        if (!ship.seats.get(seat).addPassenger(p)) {
            restoreViewDistance(p);
            return false;
        }
        p.sendActionBar(Component.text(seat == 0 ? "Helm: W/S throttle, A/D turn, Sprint boost, Space brake" : "Passenger seat — sneak to stand up"));
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        restoreViewDistance(p);
        if (!isEnabled()) return;
        for (Ship ship : ships.values()) {
            int seat = ship.seatIndex(e.getDismounted());
            if (seat < 0) continue;
            Location old = p.getLocation();
            getServer().getScheduler().runTask(this, () -> {
                if (!p.isOnline() || p.isDead() || p.getVehicle() != null || !ship.spawned()
                        || ships.get(ship.id) != ship || p.getWorld() != old.getWorld()
                        || p.getLocation().distanceSquared(old) > 16 || ship.hasWalker(p)) return;
                Location safe = ship.dismountLocation(p.getWorld(), seat,p);
                if(safe==null)return;
                safe.setYaw(p.getYaw());
                safe.setPitch(p.getPitch());
                Location current = p.getLocation();
                if (!p.wouldCollideUsing(p.getBoundingBox().clone().shift(
                        safe.getX() - current.getX(), safe.getY() - current.getY(), safe.getZ() - current.getZ())))
                    p.teleport(safe);
            });
            break;
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onColliderDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof HappyGhast && shipOf(e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onColliderMount(EntityMountEvent e) {
        if (e.getMount() instanceof HappyGhast && shipOf(e.getMount()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onColliderLeash(PlayerLeashEntityEvent e) {
        if (e.getEntity() instanceof HappyGhast && shipOf(e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent e) {
        if (data == null) return;
        ConfigurationSection all = data.getConfigurationSection("ships");
        if (all == null) return;
        for (String key : all.getKeys(false)) {
            ConfigurationSection section = all.getConfigurationSection(key);
            if (section != null && e.getWorld().getUID().toString().equals(section.getString("world"))
                    && section.contains("deck")) {
                Ship.restoreSavedDeck(e.getWorld(), section.getMapList("deck"));
                section.set("deck", null);
            }
        }
        save();
    }

    /** The owner left-clicks an empty ship to pack it up. */
    @EventHandler public void onHit(PrePlayerAttackEntityEvent e) {
        Ship ship = shipOf(e.getAttacked());
        if (ship == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!mayManage(p, ship)) {
            p.sendActionBar(Component.text("Only the ship owner or an admin can pack it up."));
            return;
        }
        if (ship.occupied()) {
            p.sendActionBar(Component.text("Everyone must leave the ship before it can be packed up."));
            return;
        }
        if (ship.cargo != null && Arrays.stream(ship.cargo.getContents()).anyMatch(s -> s != null && !s.getType().isAir())) {
            p.sendActionBar(Component.text("Empty the ship's cargo before packing it up."));
            return;
        }
        if (ship.hasWalkersOnDeck() || ship.hasClimbers()) {
            p.sendActionBar(Component.text("Step off the deck before packing up the ship."));
            return;
        }
        Location at = p.getLocation();
        if (ship.cargo != null) {
            new ArrayList<>(ship.cargo.getViewers()).forEach(HumanEntity::closeInventory);
            ship.cargo.clear();
        }
        ships.remove(ship.id);
        ship.despawn();
        data.set("ships." + ship.id, null);
        p.getInventory().addItem(item(ship.type)).values().forEach(s -> at.getWorld().dropItemNaturally(at, s));
        save();
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        restoreViewDistance(e.getPlayer());
        if (e.getPlayer().getVehicle() != null) e.getPlayer().leaveVehicle();
    }

    // ---------------- recipes ----------------

    private void discover(Player p) {
        types.keySet().forEach(id -> p.discoverRecipe(new NamespacedKey(this, id)));
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) { discover(e.getPlayer()); }

    /** Ship items are sticks underneath, so stop them being used up in other recipes. */
    @EventHandler public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack s : e.getInventory().getMatrix())
            if (shipId(s) != null) { e.getInventory().setResult(null); return; }
    }

    private void openList(Player p) {
        Menu menu = new Menu();
        menu.inventory = getServer().createInventory(menu, 54, Component.text("Ships: click for recipe"));
        for (ShipType t : types.values()) {
            if (menu.ids.size() == 54) break;
            menu.inventory.setItem(menu.ids.size(), item(t));
            menu.ids.add(t.id);
        }
        p.openInventory(menu.inventory);
    }

    private void openRecipe(Player p, ShipType t) {
        Menu menu = new Menu();
        menu.inventory = getServer().createInventory(menu, 27, Component.text(t.name));
        for (int row = 0; row < t.shape.length; row++)
            for (int col = 0; col < t.shape[row].length(); col++) {
                Material m = t.ingredients.get(t.shape[row].charAt(col));
                if (m != null) menu.inventory.setItem(row * 9 + col + 2, new ItemStack(m));
            }
        menu.inventory.setItem(15, item(t));
        p.openInventory(menu.inventory);
    }

    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);
        int slot = e.getRawSlot();
        if (slot >= 0 && slot < menu.ids.size()) {
            ShipType t = types.get(menu.ids.get(slot));
            if (t != null) getServer().getScheduler().runTask(this, () -> openRecipe((Player) e.getWhoClicked(), t));
        }
    }

    @EventHandler public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player p) openList(p);
            return true;
        }
        if(args[0].equalsIgnoreCase("helm") && sender instanceof Player p) {
            for(Ship ship:ships.values()) {
                if(!ship.world.equals(p.getWorld().getUID())||!ship.spawned())continue;
                if(ship.seatIndex(p.getVehicle())<0&&!ship.hasWalker(p))continue;
                if(ship.rider(0)==p){p.sendMessage("You are already at the helm.");return true;}
                if(!board(p,ship,0))p.sendMessage("The helm is occupied.");
                return true;
            }
            p.sendMessage("Stand on or sit aboard a ship to take the helm.");
            return true;
        }
        if(sender instanceof Player p && (args[0].equalsIgnoreCase("board")||args[0].equalsIgnoreCase("climb"))) {
            Ship closest=null;int ladder=-1;
            for(Ship ship:ships.values()) {
                if(!ship.spawned()||!ship.world.equals(p.getWorld().getUID()))continue;
                if(args[0].equalsIgnoreCase("board")&&ship.hasWalker(p)) {
                    int seat=ship.closestFreeSeat(p,4);
                    if(seat>=0&&board(p,ship,seat))return true;
                }
                int n=ship.nearbyLadder(p,2.4);
                if(n>=0){closest=ship;ladder=n;break;}
            }
            if(closest==null||!(args[0].equalsIgnoreCase("board")?closest.boardFromLadder(p,ladder):closest.startClimb(p,ladder)))
                p.sendMessage("Swim next to an unobstructed ship side ladder to climb aboard.");
            return true;
        }
        if(sender instanceof Player p && args[0].equalsIgnoreCase("steer")) {
            if(args.length==2)for(Ship ship:ships.values())
                if(ship.steer(p,args[1].toLowerCase(Locale.ROOT))) {
                    p.sendActionBar(Component.text("Helm: "+args[1]+" (10 seconds; /ships steer stop to brake)"));return true;
                }
            p.sendMessage("While at the helm: /ships steer <forward|reverse|left|right|straight|boost|stop>");
            return true;
        }
        if (!sender.hasPermission("ancientships.admin")) return false;
        if (args[0].equalsIgnoreCase("reload")) {
            restoreViewDistances();
            ships.values().forEach(Ship::despawn);
            save();
            ships.clear();
            loadTypes();
            loadShips();
            save();
            sender.sendMessage("Loaded " + types.size() + " ships. Send players the new resource pack.");
            return true;
        }
        if (args[0].equalsIgnoreCase("give") && args.length == 2 && sender instanceof Player p && types.containsKey(args[1])) {
            p.getInventory().addItem(item(types.get(args[1])));
            return true;
        }
        return false;
    }
}
