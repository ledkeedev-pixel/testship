package ancientships;

import java.util.*;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.*;
import org.bukkit.block.Block;


import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.BoundingBox;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A launched ship. Its entities are temporary; its position and cargo are saved. */
final class Ship {
    final UUID id, owner, world;
    final ShipType type;
    double x, surface, z, speed;
    float yaw;
    Inventory cargo;

    private ItemDisplay model;
    final List<ArmorStand> seats = new ArrayList<>();
    private final List<HappyGhast> deck = new ArrayList<>();
    private Map<DeckLayout.Tile,HappyGhast> deckByTile = new LinkedHashMap<>();
    private List<DeckLayout.Tile> activeTiles = List.of();
    private AncientShips plugin;
    private int collisionRefresh, helmFeedback;
    /** Invisible click boxes: one per seat, plus a row along each side for boarding from the water. */
    private final List<Interaction> buttons = new ArrayList<>();
    private final List<double[]> buttonPoints = new ArrayList<>();
    private record Walker(Player player, double side, double forward) {}
    private record Offset(double x,double z) {}
    private final Map<UUID,Offset> deferredCarry=new HashMap<>();
    private final Map<UUID,Integer> climbers=new HashMap<>();
    private UUID commandHelm;
    private int commandDrive,commandTurn,commandTicks;
    private boolean commandBoost,commandBrake;

    Ship(UUID id, UUID owner, UUID world, ShipType type, double x, double surface, double z, float yaw) {
        this.id = id; this.owner = owner; this.world = world; this.type = type;
        this.x = x; this.surface = surface; this.z = z; this.yaw = yaw;
        if (type.storage > 0) cargo = Bukkit.createInventory(null, type.storage, net.kyori.adventure.text.Component.text(type.name));
    }

    boolean spawned() {
        return model != null && model.isValid()
            && seats.stream().allMatch(Entity::isValid) && buttons.stream().allMatch(Entity::isValid)
            && !deck.isEmpty() && deck.size() == activeTiles.size() && deck.stream().allMatch(Entity::isValid);
    }

    boolean hasEntities() { return model != null || !deck.isEmpty(); }

    /** True when every chunk under the ship is loaded. */
    boolean loaded(World w) {
        return loaded(w, x, z);
    }

    private boolean loaded(World w, double cx, double cz) {
        int reach = (int) Math.ceil(type.reach);
        for (int i = (int) Math.floor(cx - reach) >> 4; i <= (int) Math.floor(cx + reach) >> 4; i++)
            for (int j = (int) Math.floor(cz - reach) >> 4; j <= (int) Math.floor(cz + reach) >> 4; j++)
                if (!w.isChunkLoaded(i, j)) return false;
        return true;
    }

    /** Location of a point given as side, height, forward from the ship's centre. */
    private Location at(World w, double[] p, float facing) {
        double r = Math.toRadians(yaw), sin = Math.sin(r), cos = Math.cos(r);
        return new Location(w, x - cos * p[0] - sin * p[2], surface - type.draft + p[1],
                            z - sin * p[0] + cos * p[2], facing, 0);
    }

    void spawn(AncientShips plugin) {
        despawn();
        this.plugin = plugin;
        World w = Bukkit.getWorld(world);
        model = w.spawn(at(w, new double[] {0, 0, 0}, yaw + type.yawOffset), ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(plugin.item(type));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBillboard(Display.Billboard.FIXED);
            d.getPersistentDataContainer().set(plugin.shipKey, PersistentDataType.STRING, id + ":-2");
            // Vanilla ItemDisplayRenderer applies its own pi rotation AFTER the display transformation.
            // Cancel it in model space, before nonuniform scale, so the geometry/seat/ladder
            // coordinate system remains identical to the collision layout at every heading.
            d.setTransformation(new Transformation(new Vector3f(0, type.scaleY * 0.5f, 0), new Quaternionf(),
                    new Vector3f(type.scaleX, type.scaleY, type.scaleZ), new Quaternionf().rotationY((float)Math.PI)));
            d.setTeleportDuration(1);
            d.setViewRange(4);
        });
        for (int i = 0; i < type.seats.size(); i++) {
            double[] p = type.seats.get(i);
            seats.add(w.spawn(at(w, p, yaw), ArmorStand.class, d -> {
                d.setPersistent(false);
                d.setMarker(true);
                d.setVisible(false);
                d.setGravity(false);
                d.setInvulnerable(true);
                d.setCollidable(false);
                d.setSilent(true);
            }));
            double[] clickPoint = p.clone();
            if (type.visibleSeats) clickPoint[1] -= 0.6;
            addButton(plugin, w, clickPoint, 1.08f, 1.15f, i);
        }
        spawnDeck(plugin, w);
        double minF = type.hullRegions.stream().mapToDouble(DeckLayout.Region::minForward).min().orElse(-type.stern);
        double maxF = type.hullRegions.stream().mapToDouble(DeckLayout.Region::maxForward).max().orElse(type.bow);
        for (double f = minF+0.6; f <= maxF-0.6; f += 2.4) {
            double minS=Double.POSITIVE_INFINITY, maxS=-minS, top=type.draft+1;
            for (DeckLayout.Region region:type.hullRegions) if(f>=region.minForward()&&f<=region.maxForward()) {
                minS=Math.min(minS,region.minSide()); maxS=Math.max(maxS,region.maxSide()); top=Math.max(top,region.height());
            }
            if(minS>maxS)continue;
            double bottom=type.draft-0.6;
            for(double side:new double[]{minS,maxS})
                addButton(plugin,w,new double[]{side,bottom,f},1.35f,(float)Math.max(1.8,top-bottom+0.65),-1);
        }
        for(int i=0;i<type.ladders.size();i++) {
            ShipType.Ladder l=type.ladders.get(i);
            addButton(plugin,w,new double[]{l.side(),l.bottom(),l.forward()},(float)Math.max(0.75,l.width()+0.15),
                    (float)(l.top()-l.bottom()+0.4),-4-i);
        }
    }

    private void addButton(AncientShips plugin, World w, double[] point, float width, float height, int seat) {
        String tag = id + ":" + seat;
        buttonPoints.add(point);
        buttons.add(w.spawn(at(w, point, yaw), Interaction.class, b -> {
            b.setPersistent(false);
            b.setInteractionWidth(width);
            b.setInteractionHeight(height);
            b.getPersistentDataContainer().set(plugin.shipKey, PersistentDataType.STRING, tag);
        }));
    }

    void despawn() {
        deck.forEach(Entity::remove);
        deck.clear();
        deckByTile.clear();
        activeTiles=List.of();
        if (model != null) model.remove();
        seats.forEach(Entity::remove);
        buttons.forEach(Entity::remove);
        seats.clear();
        buttons.clear();
        buttonPoints.clear();
        model = null;
        deferredCarry.clear(); climbers.clear(); commandHelm=null; commandTicks=0;
    }

    Player rider(int seat) {
        if (seat >= seats.size()) return null;
        for (Entity e : seats.get(seat).getPassengers()) if (e instanceof Player p) return p;
        return null;
    }

    boolean occupied() {
        for (int i = 0; i < seats.size(); i++) if (rider(i) != null) return true;
        return false;
    }

    /** Called every tick. Only the rider of seat 0 can steer. */
    void tick(Collection<Ship> fleet) {
        Player helm = rider(0);
        Input in=helm==null?null:helm.getCurrentInput();
        ShipControls.Keys keys=in==null?new ShipControls.Keys(false,false,false,false,false,false,false,yaw)
                :new ShipControls.Keys(in.isForward(),in.isBackward(),in.isLeft(),in.isRight(),
                        in.isSprint(),in.isJump(),true,helm.getYaw());
        if(helm==null||!helm.getUniqueId().equals(commandHelm))commandTicks=0;
        if(commandTicks>0) {
            commandTicks--;
            if(in!=null&&(in.isForward()||in.isBackward()||in.isLeft()||in.isRight()||in.isJump()))commandTicks=0;
            else keys=new ShipControls.Keys(commandDrive>0,commandDrive<0,commandTurn<0,commandTurn>0,
                    commandBoost,commandBrake,true,helm.getYaw());
        }
        ShipControls.Step input=ShipControls.step(type,speed,yaw,keys);
        World w = Bukkit.getWorld(world);
        if (++collisionRefresh >= 5) {
            collisionRefresh = 0;
            deck.forEach(NativeDeck::keepSolid);
        }
        if (speed==0 && input.speed()==0 && input.turn()==0) {
            if(!deferredCarry.isEmpty())flushCarry(w,walkers(w)); tickClimbers(w);
            showHelm(helm,false); return;
        }
        List<Walker> walkers = walkers(w);
        speed=input.speed();
        if(!walkers.isEmpty()||!climbers.isEmpty())speed=Math.max(-type.walkingSpeed,Math.min(type.walkingSpeed,speed));

        boolean moved = false;
        boolean blocked=false;
        double turning=input.turn();
        if(!walkers.isEmpty()||!climbers.isEmpty())turning=Math.max(-type.walkingTurn/20,Math.min(type.walkingTurn/20,turning));
        if(Math.abs(turning)>1e-5) {
            // A tight docking turn can be partially legal even when the full
            // intended arc would clip a pier or the neighbouring ship.
            boolean turned=false;
            for(int attempt=0;attempt<4;attempt++) {
                float next=ShipControls.wrapDegrees(yaw+turning);
                if(fits(w,x,z,next,fleet)) {yaw=next; moved=true; turned=true; break;}
                turning*=0.5;
            }
            blocked=!turned;
        }
        // Swept short steps; allow a blocked diagonal movement to glide along
        // the clear axis instead of stopping at every shoreline corner.
        double distance = speed / 20;
        int parts = (int) Math.ceil(Math.abs(distance) / 0.30);
        for (int i = 0; i < parts; i++) {
            double r = Math.toRadians(yaw);
            double dx=-Math.sin(r)*distance/parts,dz=Math.cos(r)*distance/parts;
            if(fits(w,x+dx,z+dz,yaw,fleet)) {x+=dx; z+=dz; moved=true; continue;}
            blocked=true;
            boolean slide=false;
            if(Math.abs(dx)>=Math.abs(dz)) {
                if(Math.abs(dx)>0.02&&fits(w,x+dx,z,yaw,fleet)) {x+=dx;slide=true;}
                else if(Math.abs(dz)>0.02&&fits(w,x,z+dz,yaw,fleet)) {z+=dz;slide=true;}
            } else {
                if(Math.abs(dz)>0.02&&fits(w,x,z+dz,yaw,fleet)) {z+=dz;slide=true;}
                else if(Math.abs(dx)>0.02&&fits(w,x+dx,z,yaw,fleet)) {x+=dx;slide=true;}
            }
            if(!slide) {speed=0;break;}
            moved=true;
        }
        if(blocked && speed!=0) speed*=0.87;
        if (moved) move(w, walkers);
        else flushCarry(w,walkers);
        tickClimbers(w);
        showHelm(helm,blocked);
    }

    private void showHelm(Player helm,boolean blocked) {
        if(helm==null || ++helmFeedback%10!=0)return;
        String direction=speed<0?"Reverse ":"";
        String status=blocked?"  |  Obstruction nearby":"";
        helm.sendActionBar(net.kyori.adventure.text.Component.text(String.format(java.util.Locale.ROOT,
                "%s%.1f b/s  |  W/S throttle  •  A/D turn  •  Sprint boost  •  Space brake%s",
                direction,Math.abs(speed),status)));
    }

    private Location tileLocation(World w, DeckLayout.Tile tile) {
        return new Location(w,x+tile.x(),surface-type.draft+tile.height()-tile.size(),z+tile.z(),0,0);
    }

    private void spawnDeck(AncientShips plugin, World w) {
        collisionRefresh = 0;
        updateDeck(w);
    }

    private HappyGhast newCollider(World w, DeckLayout.Tile tile) {
        HappyGhast ghast=w.spawn(tileLocation(w,tile),HappyGhast.class,g->{
                g.setAdult();
                g.setAgeLock(true);
                g.setAI(false);
                g.setGravity(false);
                g.setSilent(true);
                g.setInvulnerable(true);
                g.setInvisible(true);
                g.setPersistent(false);
                g.setRemoveWhenFarAway(false);
                // Disable mob pushing/cramming; native Happy Ghast hard collision
                // is controlled independently by its still flag.
                g.setCollidable(false);
                AttributeInstance scale = g.getAttribute(Attribute.SCALE);
                if (scale == null) throw new IllegalStateException("Happy Ghast has no scale attribute");
                scale.setBaseValue(tile.size() / 4.0);
                g.getPersistentDataContainer().set(plugin.shipKey, PersistentDataType.STRING, id + ":-3");
        });
        NativeDeck.refreshDimensions(ghast);
        NativeDeck.moveEntity(ghast,tileLocation(w,tile),true);
        NativeDeck.keepSolid(ghast);
        return ghast;
    }

    /** Reuse entities across headings; only changed boundary tiles need remeshing. */
    private void updateDeck(World w) {
        List<DeckLayout.Tile> next=type.layout(yaw).tiles();
        if(next!=activeTiles) {
            Map<DeckLayout.Tile,HappyGhast> old=new LinkedHashMap<>(deckByTile);
            Map<DeckLayout.Tile,HappyGhast> replacement=new LinkedHashMap<>();
            for(DeckLayout.Tile tile:next) {
                HappyGhast g=old.remove(tile);
                if(g!=null && g.isValid()) replacement.put(tile,g);
            }
            // Prefer equal-size entities so an ordinary turn seldom sends
            // scale changes or spawns fresh colliders to the clients.
            Map<Double,ArrayDeque<HappyGhast>> pools=new HashMap<>();
            for(HappyGhast g:old.values()) if(g.isValid())
                pools.computeIfAbsent(g.getAttribute(Attribute.SCALE).getBaseValue()*4,k->new ArrayDeque<>()).add(g);
            for(DeckLayout.Tile tile:next) {
                if(replacement.containsKey(tile))continue;
                ArrayDeque<HappyGhast> match=pools.get(tile.size());
                HappyGhast g=match==null?null:match.pollFirst();
                if(g==null) for(ArrayDeque<HappyGhast> pool:pools.values()) if(!pool.isEmpty()){g=pool.pollFirst();break;}
                if(g==null)g=newCollider(w,tile);
                else {
                    AttributeInstance scale=g.getAttribute(Attribute.SCALE);
                    if(Math.abs(scale.getBaseValue()-tile.size()/4)>1e-7) {
                        scale.setBaseValue(tile.size()/4);
                        NativeDeck.refreshDimensions(g);
                    }
                }
                replacement.put(tile,g);
            }
            for(ArrayDeque<HappyGhast> pool:pools.values()) for(HappyGhast g:pool)g.remove();
            deckByTile=replacement;
            activeTiles=next;
            deck.clear();
            deck.addAll(replacement.values());
        }
        for(Map.Entry<DeckLayout.Tile,HappyGhast> entry:deckByTile.entrySet()) {
            HappyGhast ghast=entry.getValue();
            Location destination=tileLocation(w,entry.getKey());
            if(ghast.getLocation().distanceSquared(destination)>1e-10) {
                NativeDeck.moveEntity(ghast,destination,true);
            }
        }
    }

    private List<Walker> walkers(World w) {
        List<Walker> result = new ArrayList<>();
        if (deck.isEmpty()) return result;
        double reach = type.reach + 1;
        double base=surface-type.draft;
        double minY=base+activeTiles.stream().mapToDouble(DeckLayout.Tile::height).min().orElse(0);
        double maxY=base+activeTiles.stream().mapToDouble(DeckLayout.Tile::height).max().orElse(0);
        double r = Math.toRadians(yaw), sin = Math.sin(r), cos = Math.cos(r);
        for (Player p : w.getNearbyPlayers(new Location(w, x, (minY + maxY) / 2, z),
                reach, (maxY - minY) / 2 + 2, reach)) {
            if (p.getVehicle() != null || p.isFlying()
                    || p.isGliding() || p.isSwimming() || p.getGameMode() == GameMode.SPECTATOR || p.isDead()) continue;
            Offset pending=deferredCarry.getOrDefault(p.getUniqueId(),new Offset(0,0));
            BoundingBox feet = p.getBoundingBox().clone().shift(pending.x(),0,pending.z());
            boolean supported = false;
            for (DeckLayout.Tile tile:activeTiles) {
                double tx=x+tile.x(),tz=z+tile.z(),half=tile.size()/2;
                double gap=feet.getMinY()-(base+tile.height());
                if(gap>=-.06&&gap<=.24&&feet.getMaxX()>tx-half&&feet.getMinX()<tx+half
                        &&feet.getMaxZ()>tz-half&&feet.getMinZ()<tz+half) {
                    supported = true;
                    break;
                }
            }
            if (!supported) continue;
            Location pos = p.getLocation();
            double dx = pos.getX() + pending.x() - x, dz = pos.getZ() + pending.z() - z;
            result.add(new Walker(p, -cos * dx - sin * dz, -sin * dx + cos * dz));
        }
        return result;
    }

    boolean hasWalkersOnDeck() {
        World w = Bukkit.getWorld(world);
        return w != null && !walkers(w).isEmpty();
    }

    boolean hasWalker(Player player) {
        return player.getWorld().getUID().equals(world) && walkers(player.getWorld()).stream()
                .anyMatch(walker -> walker.player().equals(player));
    }

    int seatIndex(Entity entity) {
        return seats.indexOf(entity);
    }

    int closestFreeSeat(Player player,double maxDistance) {
        int best=-1; double distance=maxDistance*maxDistance;
        for(int i=0;i<seats.size();i++) if(rider(i)==null) {
            double d=seats.get(i).getLocation().distanceSquared(player.getLocation());
            if(d<distance){distance=d;best=i;}
        }
        return best;
    }

    Location dismountLocation(World w,int seat,Player player) {
        double[] point=type.seats.get(seat);
        Location mount=at(w,point,yaw), from=player.getLocation();
        double floor=type.visibleSeats?type.seatModels.get(seat).floor():point[1];
        List<DeckLayout.Tile> candidates=new ArrayList<>(activeTiles);
        candidates.sort(Comparator.comparingDouble(t->Math.hypot(x+t.x()-mount.getX(),z+t.z()-mount.getZ())
                +3*Math.abs(t.height()-floor)));
        for(DeckLayout.Tile tile:candidates) {
            Location at=new Location(w,x+tile.x(),surface-type.draft+tile.height()+0.04,z+tile.z(),player.getYaw(),player.getPitch());
            if(at.distanceSquared(mount)>16)continue;
            BoundingBox destination=player.getBoundingBox().clone().shift(at.getX()-from.getX(),at.getY()-from.getY(),at.getZ()-from.getZ());
            if(!player.wouldCollideUsing(destination))return at;
        }
        return null;
    }

    /** One-time cleanup of barrier blocks saved by the previous version. */
    static void restoreSavedDeck(World world, List<Map<?, ?>> saved) {
        for (Map<?, ?> entry : saved) {
            int x = ((Number) entry.get("x")).intValue();
            int y = ((Number) entry.get("y")).intValue();
            int z = ((Number) entry.get("z")).intValue();
            if (!world.isChunkLoaded(x >> 4, z >> 4)) world.getChunkAt(x >> 4, z >> 4);
            Block block = world.getBlockAt(x, y, z);
            if (block.getType() == Material.BARRIER)
                block.setBlockData(Bukkit.createBlockData((String) entry.get("data")), false);
        }
    }

    // Paper keeps passengers on teleport by default
    private void move(World w, List<Walker> walkers) {
        NativeDeck.moveEntity(model,at(w,new double[]{0,0,0},yaw+type.yawOffset),false);
        for(int i=0;i<seats.size();i++)NativeDeck.moveEntity(seats.get(i),at(w,type.seats.get(i),yaw),true);
        for(int i=0;i<buttons.size();i++)NativeDeck.moveEntity(buttons.get(i),at(w,buttonPoints.get(i),yaw),false);
        updateDeck(w);
        // Apply the ship's translation and rotation, not a fixed world-space offset.
        // A walker's own movement and camera are not overridden.
        for (Walker walker : walkers) {
            Player player = walker.player();
            if (!player.isOnline() || player.isDead() || player.getVehicle() != null || player.getWorld() != w)
                continue;
            Location from = player.getLocation();
            Location to = at(w, new double[]{walker.side(), 0, walker.forward()}, from.getYaw());
            double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
            if(Math.hypot(dx,dz)>3.0) {deferredCarry.remove(player.getUniqueId());continue;}
            deferredCarry.put(player.getUniqueId(),new Offset(dx,dz));
        }
        flushCarry(w,walkers);
    }

    // Only one in-flight correction per walker. Accumulate relative deck motion
    // while waiting for the client, preserving their movement rather than spamming
    // teleport acknowledgements (particularly costly through a protocol bridge).
    private void flushCarry(World w,List<Walker> walkers) {
        if(deferredCarry.isEmpty())return;
        Set<UUID> supported=new HashSet<>();
        for(Walker walker:walkers) {
            Player p=walker.player();
            UUID id=p.getUniqueId();
            supported.add(id);
            Offset offset=deferredCarry.get(id);
            if(offset==null||!p.isOnline()||p.getVehicle()!=null||p.getWorld()!=w||!NativeDeck.ready(p))continue;
            if(p.wouldCollideUsing(p.getBoundingBox().clone().shift(offset.x(),0.065,offset.z()))) {
                deferredCarry.remove(id);continue;
            }
            NativeDeck.carry(p,offset.x(),offset.z());
            deferredCarry.remove(id);
        }
        deferredCarry.keySet().retainAll(supported);
    }

    boolean steer(Player p,String action) {
        if(rider(0)!=p)return false;
        if(!p.getUniqueId().equals(commandHelm)||commandTicks==0) {
            commandDrive=commandTurn=0;commandBoost=commandBrake=false;
        }
        switch(action) {
            case "forward" -> {commandDrive=1;commandBrake=false;}
            case "reverse" -> {commandDrive=-1;commandBrake=false;}
            case "left" -> commandTurn=-1;
            case "right" -> commandTurn=1;
            case "straight" -> commandTurn=0;
            case "boost" -> {commandDrive=1;commandBoost=true;commandBrake=false;}
            case "stop" -> {commandDrive=commandTurn=0;commandBoost=false;commandBrake=true;}
            default -> {return false;}
        }
        commandHelm=p.getUniqueId();
        commandTicks=200;
        return true;
    }

    private double ladderDistance(Player p,int index) {
        ShipType.Ladder l=type.ladders.get(index);
        Location pos=p.getLocation(),base=at(p.getWorld(),new double[]{l.side(),l.bottom(),l.forward()},yaw);
        double dy=Math.max(0,Math.max(base.getY()-pos.getY(),pos.getY()-(base.getY()+l.top()-l.bottom())));
        return Math.sqrt(Math.pow(pos.getX()-base.getX(),2)+Math.pow(pos.getZ()-base.getZ(),2)+dy*dy);
    }

    int nearbyLadder(Player p,double range) {
        if(!p.getWorld().getUID().equals(world)||p.getVehicle()!=null)return -1;
        int index=-1;
        for(int i=0;i<type.ladders.size();i++){double d=ladderDistance(p,i);if(d<range){range=d;index=i;}}
        return index;
    }

    boolean startClimb(Player p,int index) {
        if(index<0||index>=type.ladders.size()||p.getVehicle()!=null||p.isDead()||p.isFlying()||p.getGameMode()==GameMode.SPECTATOR||
                !p.getWorld().getUID().equals(world)||ladderDistance(p,index)>2.4)return false;
        climbers.put(p.getUniqueId(),index);
        p.sendActionBar(net.kyori.adventure.text.Component.text("Climbing aboard - sneak to let go"));
        return true;
    }

    boolean hasClimbers() {return !climbers.isEmpty();}

    // Command fallback for protocol bridges: safe deck boarding without needing
    // a Bedrock client to raycast a Java Interaction or handle ladder velocity.
    boolean boardFromLadder(Player p,int index) {
        if(index<0||index>=type.ladders.size()||p.getVehicle()!=null||p.isDead()||
                p.getGameMode()==GameMode.SPECTATOR||!p.getWorld().getUID().equals(world)||
                ladderDistance(p,index)>2.4)return false;
        Location safe=safeLadderExit(p,type.ladders.get(index));
        if(safe==null||!p.teleport(safe))return false;
        climbers.remove(p.getUniqueId());
        p.setFallDistance(0);
        return true;
    }

    private Location safeLadderExit(Player p,ShipType.Ladder ladder) {
        World w=p.getWorld();
        Location from=p.getLocation();
        Location preferred=at(w,new double[]{ladder.exitSide(),ladder.floor()+.075,ladder.forward()},p.getYaw());
        preferred.setPitch(p.getPitch());
        List<Location> candidates=new ArrayList<>();
        for(DeckLayout.Tile tile:activeTiles) {
            Location t=new Location(w,x+tile.x(),surface-type.draft+tile.height()+.075,z+tile.z(),p.getYaw(),p.getPitch());
            if(t.distanceSquared(preferred)<=9 && Math.abs(t.getY()-preferred.getY())<=.8)candidates.add(t);
        }
        candidates.sort(Comparator.comparingDouble(l->l.distanceSquared(preferred)));
        for(Location candidate:candidates) {
            if(!p.wouldCollideUsing(new BoundingBox(candidate.getX()-.3,candidate.getY(),candidate.getZ()-.3,
                    candidate.getX()+.3,candidate.getY()+1.8,candidate.getZ()+.3)))
                return candidate;
        }
        return null;
    }

    private void tickClimbers(World w) {
        if(type.ladders.isEmpty())return;
        // Swimming to a rung and holding jump also starts a climb.
        for(Player p:w.getNearbyPlayers(new Location(w,x,surface,z),type.reach)) {
            if(climbers.containsKey(p.getUniqueId())||p.getVehicle()!=null||p.isSneaking()||p.isFlying()
                    ||p.isGliding()||p.isDead()||p.getGameMode()==GameMode.SPECTATOR)continue;
            if(!p.getCurrentInput().isJump()||hasWalker(p))continue;
            int ladder=nearbyLadder(p,0.85);
            if(ladder>=0)climbers.put(p.getUniqueId(),ladder);
        }
        for(var iterator=climbers.entrySet().iterator();iterator.hasNext();) {
            var entry=iterator.next(); Player p=Bukkit.getPlayer(entry.getKey());
            int index=entry.getValue();
            if(p==null||!p.isOnline()||p.isDead()||p.getWorld()!=w||p.getVehicle()!=null||
                    p.isSneaking()||ladderDistance(p,index)>3.0) {iterator.remove();continue;}
            ShipType.Ladder l=type.ladders.get(index);
            Location from=p.getLocation();
            Location top=at(w,new double[]{l.side(),l.top(),l.forward()},yaw);
            Location outside=at(w,new double[]{l.side()+Math.copySign(.33,l.side()),l.bottom(),l.forward()},yaw);
            if(from.getY()>=top.getY()-.12) {
                Location safe=safeLadderExit(p,l);
                if(safe!=null&&p.teleport(safe))p.setFallDistance(0);
                else p.sendActionBar(net.kyori.adventure.text.Component.text("Deck exit blocked - try the other ladder"));
                iterator.remove();continue;
            }
            // Incremental physical climb; no per-tick teleport. Match the moving
            // rung and steer slightly outside the native collision tile boundary.
            double dx=outside.getX()-from.getX(),dz=outside.getZ()-from.getZ();
            double h=Math.max(1,Math.hypot(dx,dz)/0.48);
            p.setVelocity(new org.bukkit.util.Vector(dx/h,0.24,dz/h));
            p.setFallDistance(0);
        }
    }

    /** Sample the actual stepped hull footprint, not a tapered bounding rectangle. */
    boolean fits(World w, double cx, double cz, float facing) {
        double r = Math.toRadians(facing), sin = Math.sin(r), cos = Math.cos(r);
        int waterY = (int) Math.floor(surface - 0.2);
        if(!isWater(w.getBlockAt((int)Math.floor(cx),waterY,(int)Math.floor(cz))))return false;
        // Cache identical block-column checks within the candidate pose.
        Long2IntOpenHashMap columns=new Long2IntOpenHashMap(type.hullSamples.size());
        columns.defaultReturnValue(Integer.MIN_VALUE);
        for(DeckLayout.HullSample sample:type.hullSamples) {
            int bx=(int)Math.floor(cx-cos*sample.side()-sin*sample.forward());
            int bz=(int)Math.floor(cz-sin*sample.side()+cos*sample.forward());
            int top=Math.max(waterY+1,(int)Math.ceil(surface-type.draft+sample.height())-1);
            long key=((long)bx<<32)|(bz&0xffffffffL);
            if(top>columns.get(key))columns.put(key,top);
        }
        int wet=0;
        for(var column:columns.long2IntEntrySet()) {
            long key=column.getLongKey();
            int bx=(int)(key>>32),bz=(int)key;
            if(!w.isChunkLoaded(bx>>4,bz>>4))return false;
            Block water=w.getBlockAt(bx,waterY,bz);
            if(isWater(water))wet++;
            else if(!water.isPassable()||water.isLiquid())return false;
            for(int y=waterY+1;y<=column.getIntValue();y++) {
                if(y>=w.getMaxHeight())return false;
                Block above=w.getBlockAt(bx,y,bz);
                if(!above.isPassable()||above.isLiquid())return false;
            }
        }
        // Modest non-solid overhang is okay at a landing, but solid land is
        // never accepted. The centre and at least 90% of hull columns need water.
        return wet>=Math.ceil(columns.size()*0.90);
    }

    boolean fits(World w, double cx, double cz, float facing, Collection<Ship> fleet) {
        if (!loaded(w, cx, cz) || !fits(w, cx, cz, facing)) return false;
        for (Ship other : fleet)
            if (other != this && world.equals(other.world) && overlaps(other, cx, cz, facing)) return false;
        return true;
    }

    private boolean overlaps(Ship other, double cx, double cz, float facing) {
        if(Math.hypot(cx-other.x,cz-other.z)>type.reach+other.type.reach)return false;
        double bottom1=surface-type.draft,bottom2=other.surface-other.type.draft;
        double r1=Math.toRadians(facing),r2=Math.toRadians(other.yaw);
        double sx1=-Math.cos(r1),sz1=-Math.sin(r1),fx1=-Math.sin(r1),fz1=Math.cos(r1);
        double sx2=-Math.cos(r2),sz2=-Math.sin(r2),fx2=-Math.sin(r2),fz2=Math.cos(r2);
        double[] axes={sx1,sz1,fx1,fz1,sx2,sz2,fx2,fz2};
        for(DeckLayout.Region a:type.hullRegions)for(DeckLayout.Region b:other.type.hullRegions) {
            if(bottom1+a.height()<=bottom2 || bottom2+b.height()<=bottom1)continue;
            double as=(a.minSide()+a.maxSide())/2,af=(a.minForward()+a.maxForward())/2;
            double bs=(b.minSide()+b.maxSide())/2,bf=(b.minForward()+b.maxForward())/2;
            double dx=other.x+sx2*bs+fx2*bf-cx-sx1*as-fx1*af;
            double dz=other.z+sz2*bs+fz2*bf-cz-sz1*as-fz1*af;
            boolean separated=false;
            for(int i=0;i<axes.length;i+=2) {
                double ax=axes[i],az=axes[i+1];
                double radius1=a.width()/2*Math.abs(sx1*ax+sz1*az)+a.length()/2*Math.abs(fx1*ax+fz1*az);
                double radius2=b.width()/2*Math.abs(sx2*ax+sz2*az)+b.length()/2*Math.abs(fx2*ax+fz2*az);
                if(Math.abs(dx*ax+dz*az)>radius1+radius2+0.12){separated=true;break;}
            }
            if(!separated)return true;
        }
        return false;
    }

    private static boolean isWater(Block b) {
        Material m = b.getType();
        return m == Material.WATER || m == Material.KELP || m == Material.KELP_PLANT
            || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS || m == Material.BUBBLE_COLUMN
            || (b.getBlockData() instanceof Waterlogged wl && wl.isWaterlogged() && b.isPassable());
    }
}

