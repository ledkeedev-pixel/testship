package ancientships;

/** Deterministic, tick-rate-independent helm handling (all speeds are blocks/sec). */
final class ShipControls {
    record Keys(boolean forward,boolean backward,boolean left,boolean right,boolean sprint,boolean brake,
                boolean pilot,double lookYaw) {}
    record Step(double speed,double turn) {}

    static Step step(ShipType type,double speed,float yaw,Keys keys) {
        int drive=(keys.forward?1:0)-(keys.backward?1:0);
        double target=0;
        if(keys.pilot && !keys.brake) {
            if(drive>0 && speed>=-0.001) target=type.speed*(keys.sprint?1:type.cruiseFraction);
            if(drive<0 && speed<=0.001) target=-type.speed*type.reverseFraction;
        }
        // S brakes forward travel before it starts reversing and vice versa.
        // Releasing input also slows the ship instead of allowing a long drift.
        boolean accelerating=Math.abs(target)>Math.abs(speed) && (speed==0||Math.signum(target)==Math.signum(speed));
        double rate=accelerating?type.accel:keys.brake||drive!=0||!keys.pilot?type.braking:type.braking*0.65;
        double next=speed<target?Math.min(target,speed+rate/20):Math.max(target,speed-rate/20);
        if(Math.abs(next)<0.0001) next=0;
        double turn=0;
        if(keys.pilot) {
            int steer=(keys.right?1:0)-(keys.left?1:0);
            // Strong dockside turning, more composed steering at full speed.
            double ratio=Math.min(1,Math.abs(next)/type.speed);
            double maxTurn=Math.min(110,type.turn*(1.55-0.62*ratio))/20;
            if(steer!=0) turn=steer*maxTurn;
            else if(type.lookSteering && drive!=0 && !keys.brake)
                turn=Math.max(-maxTurn,Math.min(maxTurn,wrapDegrees(keys.lookYaw-yaw)));
        }
        return new Step(next,turn);
    }

    static float wrapDegrees(double degrees) {
        double value=degrees%360;
        if(value>=180)value-=360;
        if(value< -180)value+=360;
        return (float)value;
    }
}
