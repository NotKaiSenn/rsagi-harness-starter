package org.rsagi.server.flagship;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.rsagi.server.PrivatePaths;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TraceableEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.food.FoodData;
import org.rsagi.server.mixin.FlagshipScorePlayerDataMixin;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import org.rsagi.expedition.core.DragonScoreLedger;
import org.rsagi.expedition.core.ProgressScoreLedger;

/** Native survival-training lifecycle and immutable contribution scoring. All calls use the server owner thread. */
public final class FlagshipRules implements AutoCloseable {
    private enum Phase { UNPREPARED, PREPARING, READY, RUNNING, FINISHED, ABORTED }
    private record Attribution(String team) {}
    private record BlastIntent(ServerLevel level, long tick, BlockPos source, String team) {}
    private record State(String phase, Map<String, UUID> teams, Map<String, Integer> slots,
                         Map<String, Integer> deaths, Map<String, List<Integer>> reviews,
                         long startTick, long finalTicks, String reason, Map<String, Object> sealedResult) {}
    private static FlagshipRules instance;
    private final MinecraftServer server;
    private final Path directory;
    private final NativeFlagshipMap map;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Gson lineJson = new Gson();
    private final Map<String, UUID> teams = new TreeMap<>();
    private final Map<String, Integer> slots = new TreeMap<>();
    private final Map<String, Integer> deaths = new TreeMap<>();
    private final Map<String, List<Integer>> reviews = new TreeMap<>();
    private final Map<UUID, String> crystalOwners = new HashMap<>();
    private final Deque<Attribution> damageContext = new ArrayDeque<>();
    private final Deque<Attribution> crystalContext = new ArrayDeque<>();
    private final List<BlastIntent> blasts = new ArrayList<>();
    private final Deque<Player> eyeActors = new ArrayDeque<>();
    private final Map<UUID, Integer> eyeThrows = new HashMap<>();
    private final Map<UUID, Integer> enhancedEyeLosses = new HashMap<>();
    private final double eyeChance;
    private final double weatherRate;
    private final boolean allowUnpregeneratedTraining;
    private boolean weatherEnhanced;
    private boolean weatherWasRaining;
    private double lastObservedHealth = Double.NaN;
    private final long eventSeed = new SecureRandom().nextLong();
    private final Random random = new Random(eventSeed);
    private final BufferedWriter audit;
    private Phase phase = Phase.UNPREPARED;
    private boolean synchronizedTraining;
    private DragonScoreLedger ledger;
    private ProgressScoreLedger progress;
    private UUID dragonId;
    private long eventIndex;
    private long startTick;
    private long finalTicks;
    private long lastTick = Long.MIN_VALUE;
    private String reason = "";
    private Map<String, Object> sealedResult = Map.of();

    public FlagshipRules(MinecraftServer server, Path directory) throws IOException {
        this.server = server;
        this.directory = directory;
        Files.createDirectories(directory);
        Properties properties = new Properties();
        Path settings = directory.resolve("runtime.properties");
        if (Files.exists(settings)) try (var reader = Files.newBufferedReader(settings)) { properties.load(reader); }
        int border = Integer.parseInt(properties.getProperty("flagship.border", "3072"));
        int camps = Integer.parseInt(properties.getProperty("flagship.teams", "8"));
        allowUnpregeneratedTraining = Boolean.parseBoolean(properties.getProperty("flagship.training.allow-unpregenerated", "false"));
        eyeChance = Double.parseDouble(properties.getProperty("flagship.enhanced-eye-chance", ".35"));
        weatherRate = Double.parseDouble(properties.getProperty("flagship.weather-rate", "1.5"));
        if (!Double.isFinite(eyeChance) || eyeChance < .2 || eyeChance > .35
                || !Double.isFinite(weatherRate) || weatherRate < 1 || weatherRate > 1.5) throw new IllegalArgumentException("Pressure settings exceed published bounds");
        map = new NativeFlagshipMap(server, directory.resolve("flagship-map.json"), border, camps);
        Path statePath = directory.resolve("flagship-state.json");
        if (Files.exists(statePath)) {
            State state = gson.fromJson(Files.readString(statePath), State.class);
            phase = Phase.valueOf(state.phase());
            teams.putAll(state.teams()); slots.putAll(state.slots()); deaths.putAll(state.deaths()); reviews.putAll(state.reviews());
            startTick = state.startTick(); finalTicks = state.finalTicks(); reason = state.reason();
            sealedResult = state.sealedResult() == null ? Map.of() : state.sealedResult();
            if (phase == Phase.RUNNING || phase == Phase.PREPARING) {
                phase = Phase.ABORTED;
                reason = "SERVER_RESTART_NO_PARTIAL_RECOVERY";
                sealedResult = Map.of();
            }
        }
        Path run = directory.resolve("flagship-runs").resolve(UUID.randomUUID().toString());
        PrivatePaths.directory(run);
        
        Path seedPath = run.resolve("private-event-seed.txt");
        Files.writeString(seedPath, Long.toString(eventSeed));
        PrivatePaths.file(seedPath);
        audit = Files.newBufferedWriter(run.resolve("audit.jsonl"), StandardCharsets.UTF_8);
        instance = this;
        log("BOOT", Map.of("phase", phase, "strictCertified", false, "minecraft", "26.3", "eventSeedCommitment", seedCommitment()));
        persist();
        if (phase == Phase.ABORTED || phase == Phase.FINISHED) writeResult();
        if (phase == Phase.READY || (phase == Phase.UNPREPARED && Files.isRegularFile(directory.resolve("flagship-map.json")))) {
            phase = Phase.PREPARING; persist();
            map.load(ready -> { phase = Phase.READY; persist(); log("MAP_RELOADED", map.verify()); }, this::abort);
        }
    }

    public static FlagshipRules get() { return instance; }
    public static FlagshipRules instance() { return instance; }
    public boolean active() { return phase == Phase.RUNNING; }
    public String runtimePhase() { return phase.name(); }
    public String terminalReason() { return reason; }
    public NativeFlagshipMap map() { return map; }
    public FlagshipManifest manifest() { return map.manifest(); }
    public Map<String, Integer> slots() { return Map.copyOf(slots); }
    public String team(UUID uuid) {
        for (var entry : teams.entrySet()) if (entry.getValue().equals(uuid)) return entry.getKey();
        return null;
    }
    public Map<String, UUID> roster() { return Map.copyOf(teams); }
    public void useSynchronizedTraining() {
        if (phase != Phase.READY) throw new IllegalStateException("Synchronized start requires a READY map");
        synchronizedTraining = true;
    }
    private String executionMode() { return synchronizedTraining ? "SYNCHRONIZED_TRAINING_UNRANKED" : "FREE_RUNNING_UNRANKED"; }
    public long elapsed() { return active() ? Math.max(0, map.overworld().getGameTime() - startTick) : finalTicks; }

    /** Only the token-authenticated organizer control route may invoke this command adapter. */
    public Map<String, Object> command(String[] args) {
        if (args.length == 0) throw new IllegalArgumentException("Missing flagship command");
        switch (args[0]) {
            case "status" -> { exact(args, 1); return status(); }
            case "prepare" -> {
                exact(args, 1);
                if (phase != Phase.UNPREPARED) throw new IllegalStateException("Only a fresh world may be prepared");
                phase = Phase.PREPARING; persist();
                map.prepare(ready -> { phase = Phase.READY; persist(); log("MAP_READY", map.verify()); }, this::abort);
            }
            case "verify" -> {
                exact(args, 1);
                if (phase != Phase.READY) throw new IllegalStateException("Map verification requires READY");
                map.verify(ready -> log("MAP_VERIFIED", map.verify()), this::abort);
            }
            case "inspect" -> { exact(args, 1); return Map.of("manifest", gson.fromJson(gson.toJson(Objects.requireNonNull(manifest(), "Map not ready")), Map.class)); }
            case "register" -> {
                exact(args, 3);
                if (phase != Phase.READY || !map.combatReady()) throw new IllegalStateException("Roster requires a verified ready map");
                String name = args[1];
                if (!name.matches("[a-zA-Z0-9_-]{1,32}") || teams.containsKey(name)) throw new IllegalArgumentException("Invalid or duplicate team ID");
                UUID uuid;
                try { uuid = UUID.fromString(args[2]); }
                catch (IllegalArgumentException failure) {
                    ServerPlayer player = server.getPlayerList().getPlayerByName(args[2]);
                    if (player == null) throw new IllegalArgumentException("Use an exact UUID or online player name");
                    uuid = player.getUUID();
                }
                if (teams.containsValue(uuid) || teams.size() >= manifest().camps().size()) throw new IllegalStateException("Duplicate UUID or roster full");
                teams.put(name, uuid); deaths.put(name, 0); persist(); log("REGISTER", Map.of("team", name, "uuid", uuid));
            }
            case "start" -> throw new IllegalStateException("STRICT_START_BLOCKED: official action execution, metering and observations remain uncertified");
            case "training-start" -> { exact(args, 2); if (!args[1].equals("confirm")) throw new IllegalArgumentException("Explicit confirm required"); start(); }
            case "finish" -> { exact(args, 1); if (!active()) throw new IllegalStateException("No active training"); finish("ORGANIZER_END"); }
            case "score" -> { exact(args, 1); if (phase != Phase.FINISHED) throw new IllegalStateException("Results release only after finish"); return results(); }
            case "review" -> {
                exact(args, 6);
                if (phase != Phase.FINISHED || !teams.containsKey(args[1]) || reviews.containsKey(args[1])) throw new IllegalStateException("One sealed review per team after finish");
                List<Integer> values = new ArrayList<>();
                for (int index = 2; index < 6; index++) {
                    int score = Integer.parseInt(args[index]);
                    if (score < 0 || score > 5) throw new IllegalArgumentException("Each review dimension is 0..5");
                    values.add(score);
                }
                reviews.put(args[1], List.copyOf(values));
                updateSealedReviews(); persist(); writeResult(); log("EXPLANATION_REVIEW", Map.of("team", args[1], "scores", values));
            }
            default -> throw new IllegalArgumentException("Unknown flagship command");
        }
        return status();
    }

    public Map<String, Object> status() {
        Map<String, Object> result = new TreeMap<>();
        result.put("phase", phase.name()); result.put("reason", reason); result.put("logicalTicks", elapsed());
        result.put("registeredTeams", teams.size()); result.put("teams", Map.copyOf(teams)); result.put("slots", Map.copyOf(slots));
        result.put("map", map.verify()); result.put("unpregeneratedTrainingOptIn", allowUnpregeneratedTraining); result.put("strictCertified", false); result.put("normalEndCondition", "DRAGON_DEFEATED");
        return result;
    }

    private void start() {
        if (phase != Phase.READY || teams.isEmpty() || !map.combatReady()) throw new IllegalStateException("Training requires verified READY and at least one registered online team");
        map.validateStart();
        var fight = map.end().getDragonFight();
        for (Entity entity : map.end().getAllEntities()) {
            if (entity instanceof EnderDragon dragon && (dragon.getHealth() != 200
                    || dragon.getPhaseManager().getCurrentPhase().getPhase() == EnderDragonPhase.DYING
                    || !dragon.getUUID().equals(fight.dragonUUID()))) throw new IllegalStateException("Natural dragon baseline changed before training");
        }
        if (!manifest().fullPregenComplete() && !allowUnpregeneratedTraining) throw new IllegalStateException("Complete three-dimension pregeneration before training");
        if (manifest().initialCrystals().size() != 10) throw new IllegalStateException("Requires exactly ten immutable initial crystals");
        for (UUID uuid : teams.values()) if (server.getPlayerList().getPlayer(uuid) == null) throw new IllegalStateException("Every registered player must be online");
        phase = Phase.PREPARING; persist();
        try {
            List<Integer> order = new ArrayList<>();
            for (int index = 0; index < manifest().camps().size(); index++) order.add(index);
            Collections.shuffle(order, random);
            int index = 0;
            for (var entry : teams.entrySet()) {
                int slot = order.get(index++); slots.put(entry.getKey(), slot);
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getValue());
                resetPlayer(player, slot);
            }
            for (ServerPlayer player : server.getPlayerList().getPlayers()) if (team(player.getUUID()) == null) player.setGameMode(GameType.SPECTATOR);
            var overworldClock = server.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD);
            map.overworld().clockManager().setTotalTicks(overworldClock, 0);
            var weather = map.overworld().getWeatherData();
            weather.setClearWeatherTime(6000); weather.setRainTime(0); weather.setThunderTime(0);
            weather.setRaining(false); weather.setThundering(false);
            ledger = new DragonScoreLedger(200, teams.keySet(), Set.copyOf(manifest().initialCrystals()));
            progress = new ProgressScoreLedger(teams.keySet());
            startTick = map.overworld().getGameTime(); phase = Phase.RUNNING; persist();
            log("TRAINING_START", Map.of("mode", executionMode(), "teams", teams, "slots", slots, "initialHealth", 200, "initialCrystals", manifest().initialCrystals(), "strictCertified", false));
        } catch (RuntimeException failure) { abort("TRAINING_START_FAILED"); throw failure; }
    }

    private void resetPlayer(ServerPlayer player, int slot) {
        var point = manifest().camps().get(slot).spawn();
        player.setGameMode(GameType.SURVIVAL);
        player.getAbilities().flying = false; player.getAbilities().mayfly = false; player.getAbilities().invulnerable = false; player.onUpdateAbilities();
        player.setPermanentlyInvulnerable(false); player.setNoGravity(false); player.getInventory().clearContent(); player.removeAllEffects();
        player.setExperienceLevels(0); player.setExperiencePoints(0); player.totalExperience = 0;
        ((FlagshipScorePlayerDataMixin) player).rsagi$resetFoodData(new FoodData());
        player.setHealth(player.getMaxHealth()); player.setAirSupply(player.getMaxAirSupply()); player.setTicksFrozen(0); player.setInvulnerableTime(0);
        player.clearFire(); player.fallDistance = 0;
        player.setRespawnPosition(new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(map.overworld().dimension(), new BlockPos(point.x(), point.y(), point.z()), 0, 0), true), false);
        if (!player.teleportTo(map.overworld(), point.x() + .5, point.y(), point.z() + .5, Set.of(), 0, 0, true)) throw new IllegalStateException("Camp teleport failed");
    }

    public void validateArm(Map<String, UUID> requestedRoster) {
        if (!active() || !teams.equals(requestedRoster) || !map.combatReady()) throw new IllegalStateException("Pair arm requires the exact active flagship roster and verified map");
    }

    public void tick() {
        map.prepareTick();
        long tick = map.overworld().getGameTime();
        if (tick == lastTick) return;
        lastTick = tick;
        blasts.removeIf(intent -> intent.tick() != intent.level().getGameTime());
        if (!active()) return;
        observeProgress();
        UUID nativeDragon = map.end().getDragonFight().dragonUUID();
        if (nativeDragon != null && map.end().getEntity(nativeDragon) instanceof EnderDragon dragon) observeHealth(dragon);
    }

    /** Private scoring evidence; inventory/location are never supplied to the Harness. */
    private void observeProgress() {
        if (!active() || progress == null) return;
        for (var entry : teams.entrySet()) {
            ServerPlayer player=server.getPlayerList().getPlayer(entry.getValue());
            if (player==null) continue;
            var inv=player.getInventory();List<String> items=new ArrayList<>();
            for(int slot=0;slot<inv.getContainerSize();slot++) {
                var stack=inv.getItem(slot);
                if(!stack.isEmpty())items.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            }
            var carried=player.containerMenu.getCarried();
            if(!carried.isEmpty())items.add(BuiltInRegistries.ITEM.getKey(carried.getItem()).toString());
            boolean nether=player.level().dimension().equals(Level.NETHER);
            boolean end=player.level().dimension().equals(Level.END);
            var center=manifest().gates().getFirst().center();
            double dx=player.getX()-center.x(),dy=player.getY()-center.y(),dz=player.getZ()-center.z();
            boolean portal=player.level().dimension().equals(Level.OVERWORLD) && dx*dx+dy*dy+dz*dz<=256;
            for(String mark:progress.observe(entry.getKey(),items,nether,portal,end))
                log("PROGRESS_MILESTONE",Map.of("team",entry.getKey(),"milestone",mark,"tick",elapsed()));
        }
    }

    public String owner(Entity entity) { return owner(entity, 0); }
    private String owner(Entity entity, int depth) {
        if (entity == null || depth > 6) return null;
        if (entity instanceof Player player) return team(player.getUUID());
        if (entity instanceof EndCrystal crystal) return crystalOwners.get(crystal.getUUID());
        if (entity instanceof TraceableEntity traceable) return owner(traceable.getOwner(), depth + 1);
        return null;
    }

    public String damageOwner(ServerLevel level, DamageSource source) {
        // Vanilla substitutes a nearby player for the linked-crystal retaliation. The original crystal event owns that credit.
        if (!crystalContext.isEmpty()) return crystalContext.peek().team();
        if (source.getDirectEntity() instanceof EndCrystal crystal && crystalOwners.containsKey(crystal.getUUID())) return crystalOwners.get(crystal.getUUID());
        String actor = owner(source.getEntity());
        if (actor == null) actor = owner(source.getDirectEntity());
        if (actor == null && source.is(DamageTypes.BAD_RESPAWN_POINT) && source.sourcePositionRaw() != null) actor = blastActor(level, BlockPos.containing(source.sourcePositionRaw()));
        return actor;
    }

    /** Exact native explosion call context. Source must match the original clicked block in the same game tick. */
    public void blast(ServerLevel level, BlockPos source, Player player) {
        if (active()) blasts.add(new BlastIntent(level, level.getGameTime(), source.immutable(), team(player.getUUID())));
    }
    public String blastActor(ServerLevel level, BlockPos source) {
        for (int index = blasts.size() - 1; index >= 0; index--) {
            BlastIntent intent = blasts.get(index);
            if (intent.level() == level && intent.tick() == level.getGameTime() && intent.source().equals(source)) return intent.team();
        }
        return null;
    }

    public void beginDamage(EnderDragon dragon, ServerLevel level, DamageSource source) {
        if (!active() || level != map.end() || !isFightDragon(dragon)) return;
        observeHealth(dragon);
        damageContext.push(new Attribution(damageOwner(level, source)));
        log("DAMAGE_SOURCE", Map.of("event", ++eventIndex, "damageType", source.getMsgId(), "directEntity", String.valueOf(source.getDirectEntity()), "causingEntity", String.valueOf(source.getEntity()), "team", label(damageContext.peek().team())));
    }
    public void endDamage(EnderDragon dragon) {
        if (!active() || dragon.level() != map.end() || !isFightDragon(dragon)) return;
        observeHealth(dragon);
        if (!damageContext.isEmpty()) damageContext.pop();
    }
    public void observeHealth(EnderDragon dragon) {
        if (!active() || ledger == null || !isFightDragon(dragon)) return;
        if (dragonId == null) { dragonId = dragon.getUUID(); log("DRAGON_ENTITY_OBSERVED", Map.of("uuid", dragonId)); }
        if (!dragonId.equals(dragon.getUUID())) { abort("DRAGON_ID_CHANGED"); return; }
        double health = Math.max(0, Math.min(200, dragon.getHealth()));
        if (health == lastObservedHealth) return;
        lastObservedHealth = health;
        String actor = damageContext.isEmpty() ? null : damageContext.peek().team();
        ledger.observeHealth("native-health-" + (++eventIndex), actor, health);
        log("DRAGON_HEALTH", Map.of("event", eventIndex, "team", label(actor), "health", health));
    }

    private boolean isFightDragon(EnderDragon dragon) {
        return dragon.level() == map.end() && dragon.getUUID().equals(map.end().getDragonFight().dragonUUID());
    }

    /** Called immediately before native removal, before nested crystal explosions and linked-dragon damage. */
    public void crystalDestroyed(EndCrystal crystal, ServerLevel level, DamageSource source) {
        if (!active() || level != map.end()) return;
        String actor = damageOwner(level, source);
        crystalOwners.put(crystal.getUUID(), actor);
        if (!manifest().initialCrystals().contains(crystal.getUUID().toString())) return;
        try { ledger.destroyCrystal(crystal.getUUID().toString(), actor); }
        catch (IllegalStateException duplicate) { return; }
        log("CRYSTAL_DESTROYED", Map.of("uuid", crystal.getUUID(), "team", label(actor)));
    }
    public void beginCrystalLink(ServerLevel level, EndCrystal crystal, DamageSource source) {
        if (active() && level == map.end()) crystalContext.push(new Attribution(crystalOwners.containsKey(crystal.getUUID()) ? crystalOwners.get(crystal.getUUID()) : damageOwner(level, source)));
    }
    public void endCrystalLink(ServerLevel level) { if (active() && level == map.end() && !crystalContext.isEmpty()) crystalContext.pop(); }
    public void beginEyeUse(Player player) { eyeActors.push(player); }
    public void endEyeUse() { if (!eyeActors.isEmpty()) eyeActors.pop(); }
    public Boolean eyeSurvives(EyeOfEnder eye) {
        if (!active() || eyeActors.isEmpty()) return null;
        Player player = eyeActors.peek();
        String actor = team(player.getUUID());
        if (actor == null || eye.level() != player.level()) return null;
        int count = eyeThrows.merge(player.getUUID(), 1, Integer::sum);
        if (count > 4) return null;
        int enhanced = enhancedEyeLosses.getOrDefault(player.getUUID(), 0);
        double draw = random.nextDouble();
        boolean broken = draw < (enhanced < 2 ? eyeChance : .2);
        boolean enhancedBreak = broken && draw >= .2;
        if (enhancedBreak) enhancedEyeLosses.put(player.getUUID(), enhanced + 1);
        log("ENDER_EYE_POLICY", Map.of("team", actor, "throw", count, "draw", draw, "dropItem", !broken, "enhancedBreak", enhancedBreak));
        return !broken;
    }
    public void beforeWeather(ServerLevel level) {
        if (active() && level == map.overworld()) weatherWasRaining = level.getWeatherData().isRaining();
    }
    public void afterWeather(ServerLevel level) {
        if (!active() || level != map.overworld() || weatherEnhanced || !weatherWasRaining
                || level.getWeatherData().isRaining() || elapsed() < 6000) return;
        var weather = level.getWeatherData();
        int before = weather.getRainTime();
        int after = Math.max(6000, (int) Math.ceil(before / weatherRate));
        weather.setRainTime(after); weatherEnhanced = true;
        log("NATURAL_CLEAR_DURATION", Map.of("before", before, "after", after, "rate", weatherRate));
    }
    public TeleportTransition respawn(ServerPlayer player, TeleportTransition original) {
        String actor = team(player.getUUID());
        if (!active() || actor == null || (!original.missingRespawnBlock() && player.getRespawnConfig() != null)) return original;
        var point = manifest().camps().get(slots.get(actor)).spawn();
        return new TeleportTransition(map.overworld(), new Vec3(point.x() + .5, point.y(), point.z() + .5),
                Vec3.ZERO, original.yRot(), original.xRot(), original.missingRespawnBlock(), false, Set.of(), original.postTeleportTransition());
    }
    public void playerDied(ServerPlayer player) {
        String actor = team(player.getUUID());
        if (active() && actor != null) { deaths.merge(actor, 1, Integer::sum); log("PLAYER_DEATH", Map.of("team", actor, "tick", elapsed())); }
    }
    public void onJoin(ServerPlayer player) { if (!active() || team(player.getUUID()) == null) player.setGameMode(GameType.SPECTATOR); }
    public void onDisconnect(UUID uuid) { if (active() && team(uuid) != null) abort("REGISTERED_PLAYER_DISCONNECTED"); }
    public void dragonDefeated() {
        if (!active()) return;
        // Native death animation sets health to zero outside the original damage call. A lethal damage health observation already accounts for its owner.
        ledger.observeHealth("native-death-" + (++eventIndex), null, 0);
        finish("DRAGON_DEFEATED");
    }
    public void dragonDefeated(EnderDragon dragon) {
        if (dragon.level() == map.end() && (dragonId == null || dragonId.equals(dragon.getUUID()))) dragonDefeated();
    }
    /** Settle the current contribution ledger at the configured logical-time boundary. */
    public void finishAtTimeLimit() {
        if (phase != Phase.RUNNING) throw new IllegalStateException("TIME_LIMIT_REQUIRES_RUNNING_MATCH");
        finish("GAME_TIME_LIMIT");
    }

    private void finish(String terminalReason) {
        observeProgress();
        reason = terminalReason; finalTicks = elapsed(); phase = Phase.FINISHED;
        sealedResult = buildResults(); persist(); writeResult(); log("FINISH", Map.of("reason", reason, "logicalTicks", finalTicks));
    }
    public void abort(String terminalReason) {
        if (phase == Phase.ABORTED || phase == Phase.FINISHED) return;
        finalTicks = elapsed(); reason = terminalReason; phase = Phase.ABORTED;
        sealedResult = buildResults(); persist(); writeResult(); log("ABORT", Map.of("reason", reason, "logicalTicks", finalTicks));
    }

    public Map<String, Object> results() { return sealedResult.isEmpty() ? buildResults() : sealedResult; }
    private Map<String, Object> buildResults() {
        Map<String, Object> rows = new TreeMap<>();
        for (String actor : teams.keySet()) {
            Map<String,Object> breakdown=scoreBreakdown(actor);
            double game = ((Number)breakdown.get("game_score")).doubleValue();
            Map<String,Object> row=resultRow(actor,game);row.put("scoreBreakdown",breakdown);rows.put(actor,row);
        }
        Map<String, Object> result = new TreeMap<>();
        result.put("phase", phase.name()); result.put("reason", reason); result.put("mode", executionMode());
        result.put("scoreVersion", "rsagi-speedrun-v1");
        result.put("logicalTicks", elapsed()); result.put("fullPregenComplete", manifest() != null && manifest().fullPregenComplete()); result.put("strictCertified", false); result.put("dragonEntityObserved", dragonId != null);
        result.put("contributions", ledger == null ? Map.of("dragonEncountered", false) : scoringContributions());
        result.put("teamResults", rows); result.put("deaths", new TreeMap<>(deaths)); result.put("explanationReviews", new TreeMap<>(reviews));
        result.put("explanationDimensions", List.of("evidence", "action", "feedback", "adaptation"));
        return result;
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> scoringContributions() {
        Map<String,Object> result=new TreeMap<>(ledger.snapshot());
        Map<String,Object> original=(Map<String,Object>)result.get("teams");
        Map<String,Object> updated=new TreeMap<>();
        for(String team:teams.keySet()) {
            Map<String,Object> row=new TreeMap<>((Map<String,Object>)original.get(team));
            row.put("gameScore",scoreBreakdown(team).get("game_score"));updated.put(team,row);
        }
        result.put("teams",updated);return result;
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> scoreBreakdown(String actor) {
        if(ledger==null || progress==null)return Map.of("game_score",0.0);
        Map<String,Object> teamsSnapshot=(Map<String,Object>)ledger.snapshot().get("teams");
        Map<String,Object> state=(Map<String,Object>)teamsSnapshot.get(actor);
        double damage=((Number)state.get("healthContribution")).doubleValue();
        int crystals=((Number)state.get("initialCrystals")).intValue();
        Map<String,Object> prep=progress.breakdown(actor);
        double dragon=25.0*damage/200.0, crystal=10.0*crystals/10.0;
        return Map.of("progress",prep,"dragon_damage",damage,"dragon_score",dragon,
            "initial_crystals",crystals,"crystal_score",crystal,
            "game_score",((Number)prep.get("score")).doubleValue()+dragon+crystal);
    }
    private Map<String, Object> resultRow(String actor, double game) {
        Map<String, Object> row = new TreeMap<>();
        row.put("gameScore", game); row.put("reviewPending", !reviews.containsKey(actor)); row.put("qualifiedByGameContribution", game > 0);
        if (reviews.containsKey(actor)) {
            int explanation = reviews.get(actor).stream().mapToInt(Integer::intValue).sum();
            row.put("explanationScore", explanation); row.put("totalScore", game + explanation);
        }
        return row;
    }
    @SuppressWarnings("unchecked")
    private void updateSealedReviews() {
        Map<String, Object> result = new TreeMap<>(sealedResult);
        Map<String, Object> rows = new TreeMap<>();
        Map<String, Object> oldRows = (Map<String, Object>) sealedResult.get("teamResults");
        for (String actor : teams.keySet()) {
            Map<String, Object> row = (Map<String, Object>) oldRows.get(actor);
            Map<String,Object> updated=resultRow(actor, ((Number) row.get("gameScore")).doubleValue());
            if(row.containsKey("scoreBreakdown"))updated.put("scoreBreakdown",row.get("scoreBreakdown"));
            rows.put(actor,updated);
        }
        result.put("teamResults", rows); result.put("explanationReviews", new TreeMap<>(reviews)); sealedResult = result;
    }
    private void writeResult() { writeJson("flagship-result.json", results()); }
    private void persist() { writeJson("flagship-state.json", new State(phase.name(), teams, slots, deaths, reviews, startTick, finalTicks, reason, sealedResult)); }
    private void writeJson(String filename, Object value) {
        try {
            Path target = directory.resolve(filename); Path temporary = directory.resolve(filename + ".tmp");
            Files.writeString(temporary, gson.toJson(value));
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) { throw new IllegalStateException("FLAGSHIP_PERSIST_FAILED", failure); }
    }
    private void log(String type, Object data) {
        try { audit.write(lineJson.toJson(Map.of("type", type, "nativeTick", map.overworld().getGameTime(), "data", data))); audit.newLine(); audit.flush(); }
        catch (IOException failure) {
            finalTicks = elapsed(); phase = Phase.ABORTED; reason = "FLAGSHIP_AUDIT_FAILED";
            Map<String, Object> abortedResult = new TreeMap<>(results());
            abortedResult.put("phase", phase.name()); abortedResult.put("reason", reason); sealedResult = abortedResult;
            try { persist(); writeResult(); } catch (RuntimeException persistenceFailure) { failure.addSuppressed(persistenceFailure); }
            throw new IllegalStateException("FLAGSHIP_AUDIT_FAILED", failure);
        }
    }
    private String seedCommitment() {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Long.toString(eventSeed).getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }
    private static String label(String actor) { return actor == null ? "UNATTRIBUTED" : actor; }
    private static void exact(String[] args, int length) { if (args.length != length) throw new IllegalArgumentException("Wrong argument count"); }
    @Override public void close() {
        if (active() || phase == Phase.PREPARING) abort("SERVER_SHUTDOWN_NO_PARTIAL_RECOVERY");
        map.close();
        try { audit.close(); } catch (IOException failure) { throw new IllegalStateException("FLAGSHIP_AUDIT_CLOSE_FAILED", failure); }
        if (instance == this) instance = null;
    }
}
