package org.rsagi.server.flagship;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.EnderEyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;

/** The three published structure rules, independent of combat and inventory ownership. */
public final class FlagshipProtection {
    private record Actor(String team, boolean insertingEye) {}
    private static final ThreadLocal<Actor> ACTOR = new ThreadLocal<>();

    private FlagshipProtection() {}

    private static FlagshipRules rules(Level level) {
        FlagshipRules rules = FlagshipRules.get();
        return rules != null && rules.active() && level.dimension().equals(Level.OVERWORLD) ? rules : null;
    }

    public static String team(Entity entity) {
        FlagshipRules rules = FlagshipRules.get();
        return rules == null || entity == null ? null : rules.owner(entity);
    }

    public static String currentTeam(Entity explicitActor) {
        if (explicitActor != null) return team(explicitActor);
        Actor actor = ACTOR.get();
        return actor == null ? null : actor.team();
    }

    public static <T> T asPlayer(Player player, ItemStack stack, Supplier<T> operation) {
        Actor previous = ACTOR.get();
        ACTOR.set(new Actor(team(player), stack != null && stack.getItem() instanceof EnderEyeItem));
        try {
            return operation.get();
        } finally {
            if (previous == null) ACTOR.remove(); else ACTOR.set(previous);
        }
    }

    public static <T> T asTeam(String team, Supplier<T> operation) {
        Actor previous = ACTOR.get();
        ACTOR.set(new Actor(team, false));
        try {
            return operation.get();
        } finally {
            if (previous == null) ACTOR.remove(); else ACTOR.set(previous);
        }
    }

    public static String explosionActor(net.minecraft.world.level.ServerExplosion explosion) {
        FlagshipRules rules = rules(explosion.level());
        if (rules == null) return null;
        String owner = rules.owner(explosion.getDirectSourceEntity());
        return owner != null ? owner : rules.blastActor(explosion.level(), BlockPos.containing(explosion.center()));
    }

    public static boolean blocked(Level level, BlockPos pos, String team) {
        FlagshipRules rules = rules(level);
        return rules != null && (rules.manifest().portal(pos.getX(), pos.getY(), pos.getZ())
                || rules.manifest().otherCamp(rules.slots(), team, pos.getX(), pos.getY(), pos.getZ()));
    }

    public static boolean corridor(Level level, BlockPos pos) {
        FlagshipRules rules = rules(level);
        return rules != null && rules.manifest().corridor(pos.getX(), pos.getY(), pos.getZ());
    }

    public static boolean placementBlocked(Level level, BlockPos pos, Entity actor) {
        return blocked(level, pos, team(actor)) || corridor(level, pos);
    }

    public static boolean mutationBlocked(Level level, BlockPos pos, BlockState next) {
        FlagshipRules rules = rules(level);
        if (rules == null) return false;
        BlockState old = level.getBlockState(pos);
        if (old.equals(next)) return false;
        Actor actor = ACTOR.get();
        // EnderEyeItem owns the native frame update and the 3x3 portal creation in one call.
        if (actor != null && actor.insertingEye() && nativePortalActivation(rules.manifest(), pos, old, next)) return false;
        if (rules.manifest().portal(pos.getX(), pos.getY(), pos.getZ()) || corridor(level, pos)) return true;
        // Camp rules protect structures while retaining normal doors, switches and harvesting.
        // Fluid-state equality keeps bucket, waterlogging and fluid-level mutations protected.
        if (old.is(next.getBlock()) && old.getFluidState().equals(next.getFluidState())) return false;
        return rules.manifest().otherCamp(rules.slots(), actor == null ? null : actor.team(), pos.getX(), pos.getY(), pos.getZ());
    }

    private static boolean nativePortalActivation(FlagshipManifest manifest, BlockPos pos, BlockState old, BlockState next) {
        if (!manifest.portal(pos.getX(), pos.getY(), pos.getZ())) return false;
        if (old.is(Blocks.END_PORTAL_FRAME) && !old.getValue(EndPortalFrameBlock.HAS_EYE)
                && next.equals(old.setValue(EndPortalFrameBlock.HAS_EYE, true))) return true;
        if (!old.isAir() || !next.is(Blocks.END_PORTAL)) return false;
        return manifest.gates().stream().anyMatch(g -> pos.getY() == g.center().y()
                && Math.abs(pos.getX() - g.center().x()) <= 1 && Math.abs(pos.getZ() - g.center().z()) <= 1);
    }

    /** Preflight the complete native move before piston heads, sources or block entities change. */
    public static boolean pistonBlocked(Level level, BlockPos pos, Direction facing, boolean extending) {
        if (rules(level) == null) return false;
        if (blocked(level, pos, null) || corridor(level, pos)
                || blocked(level, pos.relative(facing), null) || corridor(level, pos.relative(facing))) return true;
        PistonStructureResolver resolver = new PistonStructureResolver(level, pos, facing, extending);
        if (!resolver.resolve()) return false;
        for (BlockPos source : resolver.getToPush()) {
            BlockPos destination = source.relative(resolver.getPushDirection());
            if (blocked(level, source, null) || corridor(level, source)
                    || blocked(level, destination, null) || corridor(level, destination)) return true;
        }
        for (BlockPos destroyed : resolver.getToDestroy()) {
            if (blocked(level, destroyed, null) || corridor(level, destroyed)) return true;
        }
        return false;
    }

    public static boolean blockerSpawn(Entity entity) {
        if (!(entity instanceof AbstractBoat || entity instanceof AbstractMinecart || entity instanceof ArmorStand)) return false;
        var bounds = entity.getBoundingBox();
        for (BlockPos pos : BlockPos.betweenClosed((int) Math.floor(bounds.minX), (int) Math.floor(bounds.minY),
                (int) Math.floor(bounds.minZ), (int) Math.floor(bounds.maxX), (int) Math.floor(bounds.maxY),
                (int) Math.floor(bounds.maxZ))) {
            if (corridor(entity.level(), pos)) return true;
        }
        return false;
    }
}
