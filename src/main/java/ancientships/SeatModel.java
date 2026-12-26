package ancientships;

import com.google.gson.*;

/** Visible benches in model space aligned with the exact passenger attachment. */
final class SeatModel {
    private static final String MARKER = "ancientships_seat";

    static void decorate(JsonObject model, ShipType type, boolean keepMarkers) {
        JsonArray elements = model.getAsJsonArray("elements");
        for (int i=elements.size()-1;i>=0;i--) {
            if(elements.get(i).isJsonObject() && elements.get(i).getAsJsonObject().has(MARKER)) elements.remove(i);
        }
        for(int i=0;i<type.seatModels.size();i++) {
            ShipType.Seat seat=type.seatModels.get(i);
            double s=seat.side(), f=seat.forward(), w=seat.width(), d=seat.depth();
            double bottom=seat.floor(), top=seat.top();
            // A 0.12-block plank at the exact vehicle attachment height.
            box(elements,type,i,s-w/2,s+w/2,top-0.12,top,f-d/2,f+d/2,keepMarkers);
            // Two sturdy transverse supports, made from the same deck wood.
            double leg=Math.min(0.16,w*0.22);
            double inset=Math.min(0.08,w*0.10);
            box(elements,type,i,s-w/2+inset,s-w/2+inset+leg,bottom,top-0.12,
                    f-d*0.40,f+d*0.40,keepMarkers);
            box(elements,type,i,s+w/2-inset-leg,s+w/2-inset,bottom,top-0.12,
                    f-d*0.40,f+d*0.40,keepMarkers);
        }
    }

    private static void box(JsonArray elements,ShipType type,int index,double s0,double s1,double y0,double y1,
            double f0,double f1,boolean marker) {
        double[] low={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
        double[] high={Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for(double s:new double[]{s0,s1}) for(double f:new double[]{f0,f1})
            for(double y:new double[]{y0,y1}) {
                double[] point=type.modelPoint(s,y,f);
                for(int dim=0;dim<3;dim++) {low[dim]=Math.min(low[dim],point[dim]); high[dim]=Math.max(high[dim],point[dim]);}
            }
        JsonObject cuboid=new JsonObject();
        cuboid.add("from",vec(low)); cuboid.add("to",vec(high));
        cuboid.add("faces",type.seatTextureFaces.deepCopy());
        if(marker) cuboid.addProperty(MARKER,index);
        elements.add(cuboid);
    }

    private static JsonArray vec(double[] p) {
        JsonArray a=new JsonArray();
        for(double v:p) a.add(Math.round(v*1000000d)/1000000d);
        return a;
    }
}
