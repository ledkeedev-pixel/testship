package ancientships;

import com.google.gson.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;

/** One folder in plugins/AncientShips/ships/. */
final class ShipType {
    record Geometry(int[] decks, int[] details, int[] hull) {}
    // Element IDs refer to the original supplied JSON cuboids. Deck, end
    // platforms, rails, and substantial modeled deck furniture are included;
    // sails, rigging, oars and purely decorative fixtures are deliberately not.
    private static final Map<String,Geometry> BUILT_INS = Map.of(
        "egyptian_reed_boat", geometry(new int[]{9,2,3,6,7},new int[]{10,11},new int[]{0,1,4,5,8}),
        "viking_longship", geometry(new int[]{13,2,3,6,7,10,11},new int[]{14,15},new int[]{0,1,4,5,8,9,12}),
        "greek_trireme", geometry(new int[]{9,2,3,6,7},new int[]{10,11},new int[]{0,1,4,5,8,12,13}),
        "celtic_veneti_ship", geometry(new int[]{9,2,3,6,7},new int[]{10,11},new int[]{0,1,4,5,8}),
        "phoenician_cargo_ship", geometry(new int[]{13,2,3,6,7,10,11},
            new int[]{14,15,26,28,30,32,34,36,38,40,42,44,46,48,50,52},
            new int[]{0,1,4,5,8,9,12}),
        "roman_corbita", geometry(new int[]{9,2,3,6,7,14},new int[]{10,11,19,20},
            new int[]{0,1,4,5,8,13,14})
    );
    private static Geometry geometry(int[] decks,int[] details,int[] hull) { return new Geometry(decks,details,hull); }

    record Ladder(double side, double forward, double bottom, double top, double exitSide, double floor, double width) {}

    record Seat(double side, double forward, double floor, double width, double depth, double top) {
        double[] mountPoint() { return new double[]{side, top, forward}; }
        DeckLayout.Region region() {
            return new DeckLayout.Region(side-width/2, side+width/2, forward-depth/2, forward+depth/2, top);
        }
    }

    final String id, name;
    final float scaleX, scaleY, scaleZ, yawOffset;
    final double speed, accel, turn, draft, halfWidth, bow, stern;
    final double cruiseFraction, reverseFraction, braking, reach;
    final boolean lookSteering, visibleSeats;
    final int storage;
    final List<double[]> seats = new ArrayList<>();
    final List<Seat> seatModels = new ArrayList<>();
    final List<Ladder> ladders = new ArrayList<>();
    final double walkingSpeed, walkingTurn;
    final List<DeckLayout.Region> deckRegions, hullRegions;
    final List<DeckLayout.HullSample> hullSamples;
    final double collisionResolution;
    private final Map<Integer, DeckLayout.Layout> layouts = new LinkedHashMap<>(64,0.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer,DeckLayout.Layout> e) { return size()>96; }
    };
    final JsonObject seatTextureFaces;
    final String[] shape;
    final Map<Character, Material> ingredients = new LinkedHashMap<>();
    final File folder;

    ShipType(File folder) {
        this.folder = folder;
        this.id = folder.getName();
        YamlConfiguration c = YamlConfiguration.loadConfiguration(new File(folder, "ship.yml"));
        Geometry geometry = BUILT_INS.get(id);
        String configuredName = c.getString("name", id);
        name = id.equals("greek_trireme") && configuredName.equalsIgnoreCase("Greek Trireme") ? "Trireme" : configuredName;
        List<Double> scale = c.getDoubleList("scale");
        if (scale.size() != 3) throw new IllegalArgumentException("scale needs [width, height, length]");
        scaleX = scale.get(0).floatValue();
        scaleY = scale.get(1).floatValue();
        scaleZ = scale.get(2).floatValue();
        if (!(scaleX>0 && scaleY>0 && scaleZ>0) || !Float.isFinite(scaleX+scaleY+scaleZ))
            throw new IllegalArgumentException("scale must be finite and positive");
        float oldOffset = (float)c.getDouble("model-yaw-offset", geometry != null ? 0 : 180);
        // Original stock models all have their bow on +Z. Their old 180
        // degree offset made them sail visually backwards and reversed the helm.
        yawOffset = geometry != null && Math.abs(oldOffset-180)<0.001
                && !c.getBoolean("preserve-model-yaw-offset",false) ? 0 : oldOffset;
        speed = clamp(c.getDouble("speed",15),1,30);
        accel = clamp(c.getDouble("acceleration",5) * c.getDouble("handling-acceleration-multiplier",1.5),0.5,45);
        turn = clamp(c.getDouble("turn-rate",45),5,120);
        cruiseFraction = clamp(c.getDouble("cruise-speed-fraction",0.70),0.15,1);
        reverseFraction = clamp(c.getDouble("reverse-speed-fraction",0.45),0.1,0.8);
        braking = clamp(c.getDouble("brake-acceleration",Math.max(15,accel*2.1)),1,100);
        lookSteering = c.getBoolean("look-steering",false);
        visibleSeats = c.getBoolean("visible-seats",geometry!=null || c.isList("deck-elements"));
        walkingSpeed = clamp(c.getDouble("walking-speed-limit", 8), 1, speed);
        walkingTurn = clamp(c.getDouble("walking-turn-limit", 24), 5, 110);
        draft = c.getDouble("draft",0.5);
        halfWidth = c.getDouble("half-width",2);
        bow = c.getDouble("bow",5);
        stern = c.getDouble("stern",5);
        int configuredStorage = c.getInt("storage",0);
        if (id.equals("roman_corbita") && configuredStorage == 0) configuredStorage = 54;
        storage = Math.max(0,Math.min(54,configuredStorage/9*9));
        List<double[]> configuredSeats = new ArrayList<>();
        for (Object o : c.getList("seats",List.of())) {
            List<?> l = (List<?>)o;
            if (l.size()!=3) throw new IllegalArgumentException("seats needs [side, height, forward]");
            configuredSeats.add(new double[]{num(l.get(0)),num(l.get(1)),num(l.get(2))});
        }
        if (configuredSeats.isEmpty()) throw new IllegalArgumentException("needs at least one seat");

        JsonObject model;
        try { model=JsonParser.parseString(Files.readString(new File(folder,"model.json").toPath())).getAsJsonObject(); }
        catch(IOException e){throw new IllegalArgumentException("Could not read model.json",e);}
        JsonArray elements=model.getAsJsonArray("elements");
        if(elements==null) throw new IllegalArgumentException("Model needs elements");
        int[] deckIds=c.isList("deck-elements")?ids(c,"deck-elements"):geometry!=null?geometry.decks:null;
        List<DeckLayout.Region> main;
        if(c.isList("deck-regions")) main=readRegions(c,"deck-regions");
        else if(deckIds!=null) main=faces(elements,deckIds);
        else main=List.of(new DeckLayout.Region(-halfWidth,halfWidth,-stern,bow,
                configuredSeats.stream().mapToDouble(p->p[1]).min().orElse(0)));
        if(main.isEmpty()) throw new IllegalArgumentException("No deck surfaces");

        List<DeckLayout.Region> collision=new ArrayList<>(main);
        int[] detailIds=c.isList("collision-detail-elements")?ids(c,"collision-detail-elements")
                :geometry!=null && !c.isList("deck-regions")?geometry.details:new int[0];
        collision.addAll(faces(elements,detailIds));

        for (int i=0;i<configuredSeats.size();i++) {
            double[] p=configuredSeats.get(i);
            if(visibleSeats) {
                Seat seat=placeSeat(p,i==0,main,elements);
                seatModels.add(seat);
                seats.add(seat.mountPoint());
            } else seats.add(p);
        }
        deckRegions=List.copyOf(collision);
        int[] hullIds=c.isList("hull-elements")?ids(c,"hull-elements"):geometry!=null?geometry.hull:null;
        if(c.isList("hull-regions")) hullRegions=List.copyOf(readRegions(c,"hull-regions"));
        else if(hullIds!=null) {
            List<DeckLayout.Region> hull=new ArrayList<>(faces(elements,hullIds));
            hull.addAll(main); // raised deck sections and their exact footprint
            hullRegions=List.copyOf(hull);
        } else hullRegions=List.of(new DeckLayout.Region(-halfWidth,halfWidth,-stern,bow,scaleY));
        if(c.getBoolean("ladders", geometry!=null || c.isList("deck-elements"))) placeLadders(main);
        hullSamples=DeckLayout.hullSamples(hullRegions);
        reach=Math.max(deckRegions.stream().mapToDouble(DeckLayout.Region::reach).max().orElse(0),
                hullRegions.stream().mapToDouble(DeckLayout.Region::reach).max().orElse(0))+2;
        collisionResolution=DeckLayout.preferredResolution(deckRegions,halfWidth<1.25);
        // Validate both cardinal and diagonal headings at load time.
        layout(0); layout(45);
        int textureElement=deckIds!=null&&deckIds.length>0?deckIds[0]:0;
        seatTextureFaces=elements.get(textureElement).getAsJsonObject().getAsJsonObject("faces").deepCopy();
        shape=c.getStringList("recipe.shape").toArray(new String[0]);
        var section=c.getConfigurationSection("recipe.ingredients");
        if(section!=null) for(String key:section.getKeys(false)) {
            Material material=Material.matchMaterial(section.getString(key,""));
            if(material==null) throw new IllegalArgumentException("unknown material for "+key);
            ingredients.put(key.charAt(0),material);
        }
    }

    DeckLayout.Layout layout(float yaw) {
        int key=Math.floorMod(Math.round(yaw * 2f),720);
        return layouts.computeIfAbsent(key,k->DeckLayout.layout(deckRegions,k/2.0,collisionResolution));
    }

    private Seat placeSeat(double[] point, boolean helm, List<DeckLayout.Region> regions, JsonArray elements) {
        double best=Double.POSITIVE_INFINITY;
        Seat result=null;
        // Search around the requested seat, rejecting mast, cargo and other bench overlap.
        // The original seat coordinates remain preferences rather than hard-coded offsets.
        List<double[]> obstacles=new ArrayList<>();
        for(JsonElement value:elements) {
            JsonObject e=value.getAsJsonObject();
            if(e.has("ancientships_seat")||e.has("ancientships_ladder"))continue;
            JsonArray a=e.getAsJsonArray("from"),b=e.getAsJsonArray("to");
            if(a==null||b==null)continue;
            obstacles.add(new double[]{a.get(0).getAsDouble(),a.get(1).getAsDouble(),a.get(2).getAsDouble(),
                    b.get(0).getAsDouble(),b.get(1).getAsDouble(),b.get(2).getAsDouble()});
        }
        for(DeckLayout.Region r:regions) {
            double width=Math.min(helm?0.88:0.76,r.width()*0.94);
            double depth=Math.min(0.65,r.length()*0.94);
            if(width<0.35||depth<0.35)continue;
            for(double ds=-2.0;ds<=2.01;ds+=0.25) for(double df=-3.0;df<=3.01;df+=0.25) {
                double side=clamp(point[0]+ds,r.minSide()+width/2,r.maxSide()-width/2);
                double forward=clamp(point[2]+df,r.minForward()+depth/2,r.maxForward()-depth/2);
                double score=Math.hypot(side-point[0],forward-point[2])+0.55*Math.abs(r.height()-point[1]);
                if(score>=best)continue;
                Seat candidate=new Seat(side,forward,r.height(),width,depth,r.height()+0.6);
                if(seatModels.stream().anyMatch(o->Math.abs(side-o.side())<(width+o.width())/2+0.08 &&
                    Math.abs(forward-o.forward())<(depth+o.depth())/2+0.08 && Math.abs(r.height()-o.floor())<1.0))continue;
                double[] a=modelPoint(side-width/2,r.height()+0.015,forward-depth/2);
                double[] b=modelPoint(side+width/2,r.height()+1.62,forward+depth/2);
                double minX=Math.min(a[0],b[0]),maxX=Math.max(a[0],b[0]),minZ=Math.min(a[2],b[2]),maxZ=Math.max(a[2],b[2]);
                if(minX< -16||maxX>32||minZ< -16||maxZ>32||b[1]>32)continue;
                boolean blocked=false;
                for(double[] o:obstacles)if(o[3]>minX+0.02&&o[0]<maxX-0.02&&o[5]>minZ+0.02&&o[2]<maxZ-0.02
                        &&o[4]>a[1]&&o[1]<b[1]){blocked=true;break;}
                if(blocked)score+=30; // cramped custom ships can still use their requested seats.
                if(score<best){best=score;result=candidate;}
            }
        }
        if(result==null)throw new IllegalArgumentException("Model has no surface large enough for seat "+seatModels.size());
        return result;
    }

    private void placeLadders(List<DeckLayout.Region> main) {
        DeckLayout.Region deck=main.stream().max(Comparator.comparingDouble(r->r.width()*r.length())).orElseThrow();
        double f=deck.minForward()+deck.length()*0.30;
        double width=Math.min(0.75,deck.length()*0.65);
        for(int sign:new int[]{-1,1}) {
            double edge=sign<0?deck.minSide():deck.maxSide();
            double top=deck.height();
            for(DeckLayout.Region r:hullRegions)if(f>=r.minForward()&&f<=r.maxForward())
                edge=sign<0?Math.min(edge,r.minSide()):Math.max(edge,r.maxSide());
            for(DeckLayout.Region r:deckRegions)if(f>=r.minForward()&&f<=r.maxForward() &&
                    (sign<0?r.minSide()<=deck.minSide():r.maxSide()>=deck.maxSide()))
                top=Math.max(top,r.height());
            double inner=sign<0?deck.minSide():deck.maxSide();
            double exit=inner-sign*Math.min(0.6,deck.width()/2);
            double side=edge+sign*0.20;
            double bottom=Math.min(draft-0.55,deck.height()-0.45);
            ladders.add(new Ladder(side,f,bottom,top+0.32,exit,deck.height(),width));
        }
    }

    private List<DeckLayout.Region> readRegions(YamlConfiguration c,String key) {
        List<DeckLayout.Region> result=new ArrayList<>();
        for(Object value:c.getList(key,List.of())) {
            if(!(value instanceof List<?> row)||row.size()!=5)
                throw new IllegalArgumentException(key+" needs [min-side,max-side,min-forward,max-forward,height]");
            result.add(new DeckLayout.Region(num(row.get(0)),num(row.get(1)),num(row.get(2)),num(row.get(3)),num(row.get(4))));
        }
        if(result.isEmpty()) throw new IllegalArgumentException(key+" cannot be empty");
        return result;
    }

    private static int[] ids(YamlConfiguration c,String key) { return c.getIntegerList(key).stream().mapToInt(Integer::intValue).toArray(); }

    private List<DeckLayout.Region> faces(JsonArray elements,int[] indices) {
        List<DeckLayout.Region> result=new ArrayList<>();
        for(int index:indices) {
            if(index<0||index>=elements.size()) throw new IllegalArgumentException("Invalid collision element index "+index);
            JsonObject e=elements.get(index).getAsJsonObject();
            JsonArray from=e.getAsJsonArray("from"), to=e.getAsJsonArray("to");
            double minSide=Double.POSITIVE_INFINITY,minForward=minSide,maxSide=-minSide,maxForward=-minSide;
            double r=Math.toRadians(yawOffset),cos=Math.cos(r),sin=Math.sin(r);
            for(double mx:new double[]{from.get(0).getAsDouble(),to.get(0).getAsDouble()})
                for(double mz:new double[]{from.get(2).getAsDouble(),to.get(2).getAsDouble()}) {
                    double lx=(mx-8)*scaleX/16,lz=(mz-8)*scaleZ/16;
                    // Ship.spawn cancels the item renderer's additional pi rotation.
                    // Effective FIXED display yaw is -(ship yaw + model offset).
                    double side=-cos*lx+sin*lz,forward=sin*lx+cos*lz;
                    minSide=Math.min(minSide,side); maxSide=Math.max(maxSide,side);
                    minForward=Math.min(minForward,forward); maxForward=Math.max(maxForward,forward);
                }
            result.add(new DeckLayout.Region(minSide,maxSide,minForward,maxForward,to.get(1).getAsDouble()*scaleY/16));
        }
        return result;
    }

    // Inverse of the renderer transform. Used by the model generator for
    // visual geometry in the exact same coordinate system as the seat entity.
    double[] modelPoint(double side,double height,double forward) {
        double r=Math.toRadians(yawOffset),cos=Math.cos(r),sin=Math.sin(r);
        return new double[]{8+(-cos*side+sin*forward)*16/scaleX,height*16/scaleY,
                8+(sin*side+cos*forward)*16/scaleZ};
    }

    private static double clamp(double n,double min,double max) {
        if(!Double.isFinite(n)) throw new IllegalArgumentException("Non-finite ship setting");
        return Math.max(min,Math.min(max,n));
    }
    private static double num(Object o) { return ((Number)o).doubleValue(); }
}
