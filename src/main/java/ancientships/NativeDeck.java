package ancientships;

import java.lang.reflect.Method;
import java.lang.reflect.Field;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import java.util.Set;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;

/** Paper 26.4 bridge for the native Happy Ghast collision state and relative player movement. */
final class NativeDeck {
    private static final Method STILL_TIMEOUT = findStillTimeout();
    private static final Field AWAITING_POSITION = findAwaitingPosition();
    private static final Set<Relative> RELATIVE = Set.of(Relative.X, Relative.Y, Relative.Z,
            Relative.Y_ROT, Relative.X_ROT, Relative.DELTA_X, Relative.DELTA_Y, Relative.DELTA_Z);

    private static Method findStillTimeout() {
        try {
            Method method = net.minecraft.world.entity.animal.happyghast.HappyGhast.class
                    .getDeclaredMethod("setServerStillTimeout", int.class);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("AncientShips requires the Paper 26.4 Happy Ghast collision method", e);
        }
    }

    private static Field findAwaitingPosition() {
        try {
            Field field=net.minecraft.server.network.ServerGamePacketListenerImpl.class.getDeclaredField("awaitingPositionFromClient");
            field.setAccessible(true);
            return field;
        } catch(ReflectiveOperationException e){throw new IllegalStateException("Paper 26.4 movement acknowledgement unavailable",e);}
    }

    static boolean ready(Player player) {
        try {return AWAITING_POSITION.get(((CraftPlayer)player).getHandle().connection)==null;}
        catch(IllegalAccessException e){throw new IllegalStateException(e);}
    }

    // Internal, same-world temporary entities: avoid Bukkit teleport events and
    // passenger teleport packets. Vanilla's entity tracker handles position updates.
    static void moveEntity(Entity entity, Location to, boolean precise) {
        var handle=((CraftEntity)entity).getHandle();
        handle.setPos(to.getX(),to.getY(),to.getZ());
        handle.setYRot(to.getYaw());
        handle.setXRot(to.getPitch());
        if(precise) {
            handle.setRequiresPrecisePosition(true);
            handle.syncPosition=true;
            handle.needsSync=true;
        }
        for(var passenger:handle.getPassengers())handle.positionRider(passenger);
    }

    static void checkAvailable() {
        // Initialize and validate the bridge before any ships are spawned.
        if (STILL_TIMEOUT == null || AWAITING_POSITION == null) throw new IllegalStateException("Happy Ghast collision is unavailable");
    }

    static void keepSolid(HappyGhast ghast) {
        try {
            // Vanilla only activates its server-side hard collision during its still timeout.
            // Refresh it before it expires, including when nobody is standing on the deck.
            STILL_TIMEOUT.invoke(((CraftEntity) ghast).getHandle(), 40);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to activate the Happy Ghast deck", e);
        }
    }

    static void refreshDimensions(HappyGhast ghast) {
        var handle = ((CraftEntity) ghast).getHandle();
        handle.refreshDimensions();
        handle.setRequiresPrecisePosition(true);
    }

    static void syncPosition(HappyGhast ghast) {
        var handle = ((CraftEntity) ghast).getHandle();
        handle.setRequiresPrecisePosition(true);
        handle.syncPosition = true;
        handle.needsSync = true;
    }

    static boolean carry(Player player, double dx, double dz) {
        if (Math.abs(dx) + Math.abs(dz) < 1.0e-7) return true;
        // Relative position AND velocity preserve the player's own movement and camera.
        // Paper still fires its teleport event so protection plugins can veto the move.
        return ((CraftPlayer) player).getHandle().connection.teleport(
                new PositionMoveRotation(new Vec3(dx, 0, dz), Vec3.ZERO, 0, 0),
                RELATIVE, PlayerTeleportEvent.TeleportCause.PLUGIN);
    }
}
