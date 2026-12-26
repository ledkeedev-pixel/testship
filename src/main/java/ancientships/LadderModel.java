package ancientships;

import com.google.gson.*;

/** Two side ladders are generated in the same model coordinates as their climb points. */
final class LadderModel {
    private static final String MARKER="ancientships_ladder";
    static void decorate(JsonObject model,ShipType type,boolean markers) {
        JsonArray elements=model.getAsJsonArray("elements");
        for(int i=elements.size()-1;i>=0;i--)if(elements.get(i).getAsJsonObject().has(MARKER))elements.remove(i);
        int index=0;
        for(ShipType.Ladder l:type.ladders) {
            double s=l.side(), f=l.forward(), w=l.width();
            for(double offset:new double[]{-w/2,w/2})
                box(elements,type,index,s-.065,s+.065,l.bottom(),l.top(),f+offset-.055,f+offset+.055,markers);
            for(double y=l.bottom()+.12;y<l.top()-.05;y+=.28)
                box(elements,type,index,s-.09,s+.09,y,y+.075,f-w/2,f+w/2,markers);
            index++;
        }
    }
    private static void box(JsonArray elements,ShipType type,int index,double s0,double s1,double y0,double y1,
                            double f0,double f1,boolean markers) {
        double[] lo={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
        double[] hi={Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for(double s:new double[]{s0,s1})for(double y:new double[]{y0,y1})for(double f:new double[]{f0,f1}) {
            double[] p=type.modelPoint(s,y,f);
            for(int i=0;i<3;i++){lo[i]=Math.min(lo[i],p[i]);hi[i]=Math.max(hi[i],p[i]);}
        }
        JsonArray a=new JsonArray(),b=new JsonArray();
        for(int i=0;i<3;i++){a.add(Math.round(lo[i]*1e6)/1e6);b.add(Math.round(hi[i]*1e6)/1e6);}
        JsonObject e=new JsonObject();
        e.add("from",a);e.add("to",b);e.add("faces",type.seatTextureFaces.deepCopy());
        if(markers)e.addProperty(MARKER,index);
        elements.add(e);
    }
}
