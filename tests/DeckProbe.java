package ancientships.test;

import com.google.gson.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.craftbukkit.entity.CraftEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class DeckProbe extends JavaPlugin {
    Object ship;
    Method despawn;
    private static Field field(Class<?> c,String name)throws Exception {
        Field f=c.getDeclaredField(name);f.setAccessible(true);return f;
    }
    private static Method method(Class<?> c,String name,Class<?>... sig)throws Exception {
        Method m=c.getDeclaredMethod(name,sig);m.setAccessible(true);return m;
    }
    private static void check(boolean pass,String message){if(!pass)throw new AssertionError(message);}
    private static double number(Object o,String name)throws Exception{return ((Number)method(o.getClass(),name).invoke(o)).doubleValue();}
    @Override public void onEnable() {
        Bukkit.getScheduler().runTaskLater(this,()->{
            try{test();}
            catch(Throwable e){getLogger().severe("DECK_TEST_FAILED: "+e);e.printStackTrace();}
            finally{
                if(ship!=null&&despawn!=null)try{despawn.invoke(ship);}catch(Exception ignored){}
                Bukkit.shutdown();
            }
        },20L);
    }
    record Region(double s0,double s1,double f0,double f1,double h) {}
    record Tile(double x,double z,double size,double h) {}

    private void test()throws Exception {
        JavaPlugin plugin=(JavaPlugin)Bukkit.getPluginManager().getPlugin("AncientShips");
        check(plugin!=null&&plugin.isEnabled(),"plugin failed to enable");
        Class<?> pluginClass=plugin.getClass(), shipClass=Class.forName("ancientships.Ship",true,pluginClass.getClassLoader());
        Class<?> typeClass=Class.forName("ancientships.ShipType",true,pluginClass.getClassLoader());
        Map<?,?> types=(Map<?,?>)field(pluginClass,"types").get(plugin);
        check(types.size()==10,"expected ten ship configurations: "+types.keySet());
        check(field(typeClass,"name").get(types.get("greek_trireme")).equals("Trireme"),"Trireme migration failed");
        Constructor<?> ctor=shipClass.getDeclaredConstructor(UUID.class,UUID.class,UUID.class,typeClass,
                double.class,double.class,double.class,float.class);ctor.setAccessible(true);
        Method spawn=method(shipClass,"spawn",pluginClass),move=method(shipClass,"move",World.class,List.class),
                spawned=method(shipClass,"spawned"),fits=method(shipClass,"fits",World.class,double.class,double.class,float.class);
        despawn=method(shipClass,"despawn");
        World w=Bukkit.getWorlds().getFirst();
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)w.getChunkAt(x,z);
        // Isolated test basin; no production worlds are used.
        for(int x=-26;x<=42;x++)for(int z=-26;z<=42;z++) w.getBlockAt(x,100,z).setType(Material.WATER,false);
        for(var entry:types.entrySet()) {
            String id=entry.getKey().toString();Object type=entry.getValue();
            check(field(typeClass,"yawOffset").getFloat(type)==0,"stock model orientation not corrected");
            double quality=checkLayout(id,type);
            checkControls(type,pluginClass.getClassLoader());
            checkSeatModel(plugin,type,id);
            ship=ctor.newInstance(UUID.randomUUID(),UUID.randomUUID(),w.getUID(),type,8.0,100.9,8.0,0f);
            // Check model-footprint navigation in open water, and a solid obstruction.
            check((boolean)fits.invoke(ship,w,8.0,8.0,0f),"open water rejected: "+id);
            check((boolean)fits.invoke(ship,w,8.0,8.0,45f),"open water diagonal rejected: "+id);
            w.getBlockAt(8,100,8).setType(Material.STONE,false);
            check(!(boolean)fits.invoke(ship,w,8.0,8.0,0f),"solid obstacle accepted: "+id);
            w.getBlockAt(8,100,8).setType(Material.WATER,false);
            spawn.invoke(ship,plugin);
            check((boolean)spawned.invoke(ship),"ship incomplete "+id);
            checkSeats(ship,type,shipClass,typeClass);
            checkRenderedGeometry(plugin,ship,type,shipClass,id);
            List<?> seatEntities=(List<?>)field(shipClass,"seats").get(ship);
            ArmorStand mount=(ArmorStand)seatEntities.getFirst();
            ArmorStand passenger=w.spawn(mount.getLocation(),ArmorStand.class,a->{a.setMarker(true);a.setGravity(false);a.setVisible(false);a.setPersistent(false);});
            check(mount.addPassenger(passenger),"vanilla seat cannot accept a passenger "+id);
            @SuppressWarnings("unchecked")
            List<HappyGhast> ghasts=(List<HappyGhast>)field(shipClass,"deck").get(ship);
            int initial=ghasts.size();
            testColliderSet(ghasts);
            Set<UUID> previous=new HashSet<>();
            ghasts.forEach(g->previous.add(g.getUniqueId()));
            field(shipClass,"x").setDouble(ship,9.5);
            field(shipClass,"z").setDouble(ship,7.0);
            field(shipClass,"yaw").setFloat(ship,45f);
            move.invoke(ship,w,List.of());
            check((boolean)spawned.invoke(ship),"remesh incomplete");
            check(ghasts.stream().anyMatch(g->previous.contains(g.getUniqueId())),"colliders not reused");
            testColliderSet(ghasts);
            checkSeats(ship,type,shipClass,typeClass);
            checkRenderedGeometry(plugin,ship,type,shipClass,id);
            check(passenger.getVehicle()==mount,"moving seat lost native passenger "+id);
            var handle=((CraftEntity)mount).getHandle();
            var passengerHandle=((CraftEntity)passenger).getHandle();
            var riding=handle.getPassengerRidingPosition(passengerHandle);
            check(Math.abs(riding.x-mount.getX())<.001&&Math.abs(riding.y-mount.getY())<.001&&Math.abs(riding.z-mount.getZ())<.001,
                    "native marker seat attachment differs from model "+id+" "+riding);
            check(passengerHandle.position().distanceTo(riding)<.001,"native passenger not moved with seat "+id);
            passenger.remove();
            int diagonal=ghasts.size();
            for(float heading:new float[]{90,180,270}) {
                field(shipClass,"yaw").setFloat(ship,heading);
                move.invoke(ship,w,List.of());
                check((boolean)spawned.invoke(ship),"remesh incomplete at "+heading);
                checkRenderedGeometry(plugin,ship,type,shipClass,id);
                checkSeats(ship,type,shipClass,typeClass);
            }
            getLogger().info("RENDER_TEST_PASS "+id+" 0/45/90/180/270; old flip detected; hull/deck, seats and ladder targets aligned");
            getLogger().info("DECK_TEST_PASS "+id+" tiles="+initial+"->"+diagonal
                    +" resolution="+field(typeClass,"collisionResolution").getDouble(type)
                    +" area-match="+String.format(Locale.ROOT,"%.1f%%",quality*100)
                    +" model seats, controls, open-water/obstacle, native collision at 0 and 45 degrees");
            List<HappyGhast> old=new ArrayList<>(ghasts);
            despawn.invoke(ship);
            check(old.stream().noneMatch(Entity::isValid),"collider leak");
            ship=null;
        }
        getLogger().info("DECK_TEST_ALL_PASS");
    }

    private double checkLayout(String id,Object type)throws Exception {
        Class<?> c=type.getClass();
        List<?> raw=(List<?>)field(c,"deckRegions").get(type);
        List<Region> regions=new ArrayList<>();
        for(Object r:raw)regions.add(new Region(number(r,"minSide"),number(r,"maxSide"),
                number(r,"minForward"),number(r,"maxForward"),number(r,"height")));
        Method layout=method(c,"layout",float.class);
        double worst=1;
        for(float yaw:new float[]{0,15,30,45,60,75,90,135,179.5f,269.5f}) {
            Object l=layout.invoke(type,yaw);
            List<?> rawTiles=(List<?>)method(l.getClass(),"tiles").invoke(l);
            check(rawTiles.size()>0&&rawTiles.size()<=256,"tile budget exceeded");
            List<Tile> tiles=new ArrayList<>();
            for(Object t:rawTiles)tiles.add(new Tile(number(t,"x"),number(t,"z"),number(t,"size"),number(t,"height")));
            double rad=Math.toRadians(yaw),cos=Math.cos(rad),sin=Math.sin(rad);
            double radius=regions.stream().mapToDouble(r->Math.hypot(Math.max(Math.abs(r.s0),Math.abs(r.s1)),
                    Math.max(Math.abs(r.f0),Math.abs(r.f1)))).max().orElse(0)+1;
            int total=0,matching=0,inside=0,covered=0;
            for(double x=-radius;x<=radius;x+=0.19)for(double z=-radius;z<=radius;z+=0.19) {
                double s=-cos*x-sin*z,f=-sin*x+cos*z;
                double expected=Double.NEGATIVE_INFINITY,actual=expected;
                for(Region r:regions)if(s>=r.s0&&s<=r.s1&&f>=r.f0&&f<=r.f1)expected=Math.max(expected,r.h);
                for(Tile t:tiles)if(Math.abs(x-t.x)<=t.size/2&&Math.abs(z-t.z)<=t.size/2)actual=Math.max(actual,t.h);
                if(expected==Double.NEGATIVE_INFINITY&&actual==expected)continue;
                total++;
                if(expected!=Double.NEGATIVE_INFINITY){inside++;if(actual!=Double.NEGATIVE_INFINITY)covered++;}
                if(expected==actual || Math.abs(expected-actual)<1e-5)matching++;
            }
            double coverage=(double)covered/inside;
            double match=(double)matching/total;
            check(coverage>0.89,"poor deck coverage "+id+" yaw="+yaw+" "+coverage);
            check(match>0.70,"poor surface match "+id+" yaw="+yaw+" "+match);
            worst=Math.min(worst,match);
        }
        return worst;
    }

    private void checkControls(Object type,ClassLoader loader)throws Exception {
        Class<?> c=type.getClass(),controls=Class.forName("ancientships.ShipControls",true,loader),
                keysClass=Class.forName("ancientships.ShipControls$Keys",true,loader);
        Constructor<?> keys=keysClass.getDeclaredConstructor(boolean.class,boolean.class,boolean.class,boolean.class,
                boolean.class,boolean.class,boolean.class,double.class);keys.setAccessible(true);
        Method step=method(controls,"step",c,double.class,float.class,keysClass);
        Object forward=keys.newInstance(true,false,false,false,false,false,true,0d),
                sprint=keys.newInstance(true,false,false,false,true,false,true,0d),
                backward=keys.newInstance(false,true,false,false,false,false,true,0d),
                brake=keys.newInstance(false,false,false,false,false,true,true,0d),
                left=keys.newInstance(false,false,true,false,false,false,true,0d);
        double max=field(c,"speed").getDouble(type),cruise=field(c,"cruiseFraction").getDouble(type),speed=0;
        for(int i=0;i<200;i++)speed=number(step.invoke(null,type,speed,0f,forward),"speed");
        check(Math.abs(speed-max*cruise)<1e-5,"cruise target");
        for(int i=0;i<200;i++)speed=number(step.invoke(null,type,speed,0f,sprint),"speed");
        check(Math.abs(speed-max)<1e-5,"sprint target");
        double next=number(step.invoke(null,type,speed,0f,backward),"speed");
        check(next<speed&&next>=0,"reverse must brake first");
        for(int i=0;i<100;i++)speed=number(step.invoke(null,type,speed,0f,brake),"speed");
        check(speed==0,"brake must stop");
        for(int i=0;i<200;i++)speed=number(step.invoke(null,type,speed,0f,backward),"speed");
        check(speed<0,"reverse failed");
        check(number(step.invoke(null,type,0d,0f,left),"turn")<0,"left steering failed");
    }

    private void checkSeatModel(JavaPlugin plugin,Object type,String id)throws Exception {
        Class<?> c=type.getClass();
        List<?> models=(List<?>)field(c,"seatModels").get(type);
        List<?> positions=(List<?>)field(c,"seats").get(type);
        check(models.size()==positions.size()&&models.size()>0,"seat geometry missing");
        try(ZipFile zip=new ZipFile(new File(plugin.getDataFolder(),"AncientShips_resource_pack.zip"))) {
            var entry=zip.getEntry("assets/ancientships/models/item/"+id+".json");
            try(var reader=new InputStreamReader(zip.getInputStream(entry))) {
                JsonArray elements=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("elements");
                File folder=(File)field(c,"folder").get(type);
                JsonArray source=JsonParser.parseString(Files.readString(new File(folder,"model.json").toPath())).getAsJsonObject().getAsJsonArray("elements");
                int original=0;
                for(JsonElement element:source)if(!element.getAsJsonObject().has("ancientships_seat")&&!element.getAsJsonObject().has("ancientships_ladder"))original++;
                List<?> ladders=(List<?>)field(c,"ladders").get(type);
                check(ladders.size()==2,"expected two boarding ladders");
                int ladderParts=0;
                for(Object ladder:ladders) {
                    ladderParts+=2;
                    for(double y=number(ladder,"bottom")+.12;y<number(ladder,"top")-.05;y+=.28)ladderParts++;
                }
                check(elements.size()==original+models.size()*3+ladderParts,"resource pack seat/ladder geometry count mismatch "+id);
                for(JsonElement element:elements) {
                    JsonObject e=element.getAsJsonObject();
                    check(!e.has("ancientships_seat")&&!e.has("ancientships_ladder"),"private model marker leaked");
                    for(String key:new String[]{"from","to"})for(JsonElement n:e.getAsJsonArray(key))check(n.getAsDouble()>=-16.001&&n.getAsDouble()<=32.001,"model element out of range "+id+" "+e);
                }
                Method point=method(c,"modelPoint",double.class,double.class,double.class);
                int base=elements.size()-models.size()*3;
                for(int i=0;i<models.size();i++) {
                    double[] p=(double[])positions.get(i);
                    double[] expected=(double[])point.invoke(type,p[0],p[1],p[2]);
                    JsonObject bench=elements.get(base+i*3).getAsJsonObject();
                    JsonArray from=bench.getAsJsonArray("from"),to=bench.getAsJsonArray("to");
                    check(Math.abs((from.get(0).getAsDouble()+to.get(0).getAsDouble())/2-expected[0])<1e-5
                            &&Math.abs(to.get(1).getAsDouble()-expected[1])<1e-5
                            &&Math.abs((from.get(2).getAsDouble()+to.get(2).getAsDouble())/2-expected[2])<1e-5,
                            "bench not aligned with seat "+id+"/"+i);
                    check(Math.abs(number(models.get(i),"top")-number(models.get(i),"floor")-0.6)<1e-6,
                            "seat attachment height mismatch");
                }
            }
        }
        if(Boolean.getBoolean("ancientships.exportSeatModels")) {
            File folder=(File)field(c,"folder").get(type);
            JsonObject model=JsonParser.parseString(Files.readString(new File(folder,"model.json").toPath())).getAsJsonObject();
            Class<?> ladderGenerator=Class.forName("ancientships.LadderModel",true,c.getClassLoader());
            method(ladderGenerator,"decorate",JsonObject.class,c,boolean.class).invoke(null,model,type,true);
            Class<?> generator=Class.forName("ancientships.SeatModel",true,c.getClassLoader());
            method(generator,"decorate",JsonObject.class,c,boolean.class).invoke(null,model,type,true);
            Path out=Path.of("seat-source-models",id,"model.json");
            Files.createDirectories(out.getParent());Files.writeString(out,new GsonBuilder().setPrettyPrinting().create().toJson(model));
        }
    }

    private void checkSeats(Object ship,Object type,Class<?> shipClass,Class<?> typeClass)throws Exception {
        List<?> positions=(List<?>)field(typeClass,"seats").get(type);
        List<?> seatEntities=(List<?>)field(shipClass,"seats").get(ship);
        for(Object e:seatEntities)check(e instanceof ArmorStand a&&a.isMarker()&&!a.isVisible()&&!a.isCollidable(),"seat is not a non-solid vanilla mount");
        List<?> regions=(List<?>)field(typeClass,"deckRegions").get(type);
        for(Object seat:(List<?>)field(typeClass,"seatModels").get(type))check(!regions.contains(method(seat.getClass(),"region").invoke(seat)),"seat collision leaked into deck");
        double x=field(shipClass,"x").getDouble(ship),z=field(shipClass,"z").getDouble(ship),
                bottom=field(shipClass,"surface").getDouble(ship)-field(typeClass,"draft").getDouble(type);
        double r=Math.toRadians(field(shipClass,"yaw").getFloat(ship));
        for(int i=0;i<positions.size();i++) {
            double[] p=(double[])positions.get(i);
            Location location=((Entity)seatEntities.get(i)).getLocation();
            check(Math.abs(location.getX()-(x-Math.cos(r)*p[0]-Math.sin(r)*p[2]))<0.001
                    &&Math.abs(location.getZ()-(z-Math.sin(r)*p[0]+Math.cos(r)*p[2]))<0.001
                    &&Math.abs(location.getY()-(bottom+p[1]))<0.001,"seat entity not aligned");
        }
    }

    // Independent client-renderer reconstruction. In 26.4 FIXED uses
    // rotationY(-entityYRot); ItemDisplayRenderer.submitInner then rotates
    // around +Y by PI *after* the display transformation. NONE adds no
    // item-context rotation. Model cuboid coordinates are divided by 16
    // and centred about (8,8,8).
    private Vector3f renderPoint(Matrix4f matrix,double[] point) {
        return matrix.transformPosition(new Vector3f((float)(point[0]/16-.5),
                (float)(point[1]/16-.5),(float)(point[2]/16-.5)));
    }
    private Vector3f localWorld(double side,double h,double forward,double x,double bottom,double z,double yaw) {
        return new Vector3f((float)(x-Math.cos(yaw)*side-Math.sin(yaw)*forward),
                (float)(bottom+h),(float)(z-Math.sin(yaw)*side+Math.cos(yaw)*forward));
    }
    private double[] centerAt(JsonObject e,String height) {
        JsonArray a=e.getAsJsonArray("from"), b=e.getAsJsonArray("to");
        return new double[]{(a.get(0).getAsDouble()+b.get(0).getAsDouble())/2,
                e.getAsJsonArray(height).get(1).getAsDouble(),(a.get(2).getAsDouble()+b.get(2).getAsDouble())/2};
    }
    private void close(Vector3f actual,Vector3f expected,String message) {
        check(actual.distance(expected)<.0015,message+" got "+actual+" expected "+expected);
    }
    private void checkRenderedGeometry(JavaPlugin plugin,Object ship,Object type,Class<?> shipClass,String id)throws Exception {
        Class<?> c=type.getClass();
        ItemDisplay display=(ItemDisplay)field(shipClass,"model").get(ship);
        check(display.getBillboard()==Display.Billboard.FIXED&&display.getItemDisplayTransform()==ItemDisplay.ItemDisplayTransform.NONE,
                "unexpected item display rendering mode");
        var t=display.getTransformation();
        Location origin=display.getLocation();
        double x=field(shipClass,"x").getDouble(ship),z=field(shipClass,"z").getDouble(ship),
                bottom=field(shipClass,"surface").getDouble(ship)-field(c,"draft").getDouble(type);
        double yaw=Math.toRadians(field(shipClass,"yaw").getFloat(ship));
        Matrix4f base=new Matrix4f().translation((float)origin.getX(),(float)origin.getY(),(float)origin.getZ())
                .rotateY((float)-Math.toRadians(origin.getYaw()));
        Matrix4f rendered=new Matrix4f(base).translate(t.getTranslation()).rotate(t.getLeftRotation())
                .scale(t.getScale()).rotate(t.getRightRotation()).rotateY((float)Math.PI);
        Method point=method(c,"modelPoint",double.class,double.class,double.class);
        // Reproduce 0.1.3 without the model-space compensation. A bow/end
        // landmark must be reversed on *each* ship or this is not the regression.
        Matrix4f old=new Matrix4f(base).translate(0,field(c,"scaleY").getFloat(type)/2,0)
                .scale(field(c,"scaleX").getFloat(type),field(c,"scaleY").getFloat(type),field(c,"scaleZ").getFloat(type))
                .rotateY((float)Math.PI);
        boolean oldWrong=false;
        for(String category:new String[]{"deckRegions","hullRegions"}) {
            List<?> regions=(List<?>)field(c,category).get(type);
            for(Object r:regions)for(double side:new double[]{number(r,"minSide"),number(r,"maxSide")})
                for(double f:new double[]{number(r,"minForward"),number(r,"maxForward")}) {
                    double h=number(r,"height");
                    double[] p=(double[])point.invoke(type,side,h,f);
                    Vector3f expected=localWorld(side,h,f,x,bottom,z,yaw);
                    close(renderPoint(rendered,p),expected,"rendered "+category+" reversed or misaligned "+id);
                    if(Math.hypot(side,f)>1 && renderPoint(old,p).distance(expected)>1)oldWrong=true;
                }
        }
        check(oldWrong,"legacy renderer regression did not reproduce "+id);
        List<?> seats=(List<?>)field(shipClass,"seats").get(ship);
        List<?> ladders=(List<?>)field(c,"ladders").get(type);
        List<?> buttons=(List<?>)field(shipClass,"buttons").get(ship);
        try(ZipFile zip=new ZipFile(new File(plugin.getDataFolder(),"AncientShips_resource_pack.zip"));
                var reader=new InputStreamReader(zip.getInputStream(zip.getEntry("assets/ancientships/models/item/"+id+".json")))) {
            JsonArray elements=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("elements");
            int baseIndex=elements.size()-seats.size()*3;
            for(int i=0;i<seats.size();i++) {
                double[] p=centerAt(elements.get(baseIndex+i*3).getAsJsonObject(),"to");
                Location mount=((Entity)seats.get(i)).getLocation();
                close(renderPoint(rendered,p),new Vector3f((float)mount.getX(),(float)mount.getY(),(float)mount.getZ()),"rendered bench not at actual seat "+id+"/"+i);
            }
            int ladderParts=0;
            for(Object l:ladders) {
                ladderParts+=2;
                for(double r=number(l,"bottom")+.12;r<number(l,"top")-.05;r+=.28)ladderParts++;
            }
            int index=baseIndex-ladderParts;
            for(int i=0;i<ladders.size();i++) {
                Object l=ladders.get(i);
                JsonObject railA=elements.get(index).getAsJsonObject(),railB=elements.get(index+1).getAsJsonObject();
                Location target=((Entity)buttons.get(buttons.size()-ladders.size()+i)).getLocation();
                for(String height:new String[]{"from","to"}) {
                    Vector3f a=renderPoint(rendered,centerAt(railA,height));
                    Vector3f b=renderPoint(rendered,centerAt(railB,height));
                    Vector3f mid=a.add(b).mul(.5f);
                    Vector3f expected=new Vector3f((float)target.getX(),(float)(target.getY()+
                            (height.equals("to")?number(l,"top")-number(l,"bottom"):0)),(float)target.getZ());
                    close(mid,expected,"rendered ladder not at click/climb target "+id+"/"+i);
                }
                index+=2;
                for(double r=number(l,"bottom")+.12;r<number(l,"top")-.05;r+=.28)index++;
            }
        }
    }

    private void testColliderSet(List<HappyGhast> ghasts) {
        for(HappyGhast tile:ghasts) {
            check(tile.isInvisible()&&tile.isInvulnerable()&&!tile.hasGravity()&&!tile.hasAI()&&!tile.isPersistent(),
                    "bad collider flags");
            double size=tile.getAttribute(org.bukkit.attribute.Attribute.SCALE).getValue()*4;
            check(Math.abs(tile.getBoundingBox().getWidthX()-size)<0.001,"wrong native collider scale");
            check(((CraftEntity)tile).getHandle().canBeCollidedWith(null),"native collision disabled");
        }
        HappyGhast tile=ghasts.stream().filter(t->ghasts.stream().noneMatch(g->g!=t
                &&g.getBoundingBox().getMaxY()>t.getBoundingBox().getMaxY()+0.01
                &&g.getBoundingBox().getMinX()<t.getX()+0.3&&g.getBoundingBox().getMaxX()>t.getX()-0.3
                &&g.getBoundingBox().getMinZ()<t.getZ()+0.3&&g.getBoundingBox().getMaxZ()>t.getZ()-0.3))
                .max(Comparator.comparingDouble(g->g.getBoundingBox().getWidthX())).orElseThrow();
        double top=tile.getBoundingBox().getMaxY();
        // The test basin water must not itself intercept the probe: it is
        // passable, so armor stands still collide with the actual entity box.
        Location at=tile.getLocation();at.setY(top+0.55);
        ArmorStand probe=tile.getWorld().spawn(at,ArmorStand.class,s->{s.setGravity(true);s.setInvisible(true);s.setPersistent(false);});
        try {
            ((CraftEntity)probe).getHandle().move(MoverType.SELF,new Vec3(0,-1.5,0));
            check(Math.abs(probe.getY()-top)<0.03,"probe fell through: expected "+top+" got "+probe.getY());
        } finally {probe.remove();}
    }
}
