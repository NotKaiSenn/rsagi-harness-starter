package org.rsagi.server.flagship;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.structures.StrongholdPieces;
import org.rsagi.server.flagship.FlagshipManifest.Box;
import org.rsagi.server.flagship.FlagshipManifest.Camp;
import org.rsagi.server.flagship.FlagshipManifest.Gate;
import org.rsagi.server.flagship.FlagshipManifest.Point;

/** Owner-thread, bounded-work preparation and verification of a real generated world. */
public final class NativeFlagshipMap implements AutoCloseable {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int BLOCK_BUDGET = 4096;
    private static final int CHUNK_BUDGET = 4;
    private static final TicketType MAP_TICKET = new TicketType(0,
            TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
    private final MinecraftServer server;
    private final Path manifestPath;
    private final int border;
    private final int teams;
    private final Deque<Step> work = new ArrayDeque<>();
    private final Map<ServerLevel, Set<ChunkPos>> tickets = new HashMap<>();
    private final List<Gate> discoveredGates = new ArrayList<>();
    private final List<Camp> discoveredCamps = new ArrayList<>();
    private FlagshipManifest manifest;
    private boolean combatReady;
    private boolean preparing;
    private String phase = "idle";
    private String error = "";
    private long ticks;
    private Consumer<FlagshipManifest> done;
    private Consumer<String> failed;
    private List<ChunkPos> strongholdPositions = List.of();

    public NativeFlagshipMap(MinecraftServer server, Path manifestPath, int border, int teams) {
        this.server = Objects.requireNonNull(server);
        this.manifestPath = Objects.requireNonNull(manifestPath);
        if (border < 512 || border > 8192) throw new IllegalArgumentException("Border outside 512..8192");
        if (teams < 2 || teams > 16) throw new IllegalArgumentException("Camp count outside 2..16");
        this.border = border;
        this.teams = teams;
    }

    public FlagshipManifest manifest() { return manifest; }
    public boolean combatReady() { return combatReady; }
    public boolean busy() { return !work.isEmpty(); }
    public ServerLevel overworld() { return Objects.requireNonNull(server.getLevel(Level.OVERWORLD)); }
    public ServerLevel nether() { return Objects.requireNonNull(server.getLevel(Level.NETHER)); }
    public ServerLevel end() { return Objects.requireNonNull(server.getLevel(Level.END)); }

    public Map<String, Object> status() {
        return Map.of("ready", combatReady, "valid", combatReady, "busy", busy(), "phase", phase,
                "error", error, "ticks", ticks, "manifestPath", manifestPath.toString(),
                "naturalStructuresVerified", combatReady, "fullPregenComplete",
                manifest != null && manifest.fullPregenComplete());
    }

    /** A read-only snapshot. The callback overload schedules a new world verification. */
    public Map<String, Object> verify() { return status(); }

    /** Rechecks the warmed arena immediately before a new training lifecycle starts. */
    public void validateStart() {
        require(combatReady && !busy() && manifest != null, "Map has not completed natural-world verification");
        manifest.validateGeometry();
        requireUnbeatenEnd();
        requireBorder(overworld(), manifest.border());
        requireBorder(nether(), 1536);
        requireBorder(end(), 2048);
        for (Gate gate : manifest.gates()) {
            Point center = gate.center();
            for (Point point : gate.frames()) {
                BlockState state = loadedState(overworld(), point);
                require(state.is(Blocks.END_PORTAL_FRAME) && !state.getValue(EndPortalFrameBlock.HAS_EYE)
                        && state.getValue(EndPortalFrameBlock.FACING) == inwardFacing(center, point), "Portal frame changed after verification");
            }
            for (Box corridor : gate.corridors()) {
                for (int x = corridor.x1(); x <= corridor.x2(); x++) for (int z = corridor.z1(); z <= corridor.z2(); z++) {
                    for (int y = corridor.y1(); y <= corridor.y2(); y++) require(loadedState(overworld(), new Point(x, y, z)).isAir(), "Portal corridor changed after verification");
                    if (Math.abs(x - center.x()) > 2 || Math.abs(z - center.z()) > 2) require(loadedState(overworld(), new Point(x, center.y(), z)).isSolid(), "Portal corridor floor changed after verification");
                }
            }
            for (int x = center.x() - 1; x <= center.x() + 1; x++) for (int z = center.z() - 1; z <= center.z() + 1; z++) require(loadedState(overworld(), new Point(x, center.y(), z)).isAir(), "Portal interior changed after verification");
        }
        for (Camp camp : manifest.camps()) {
            Point spawn = camp.spawn();
            require(loadedState(overworld(), spawn).isAir()
                    && loadedState(overworld(), new Point(spawn.x(), spawn.y() + 1, spawn.z())).isAir()
                    && loadedState(overworld(), new Point(spawn.x(), spawn.y() - 1, spawn.z())).isSolid(), "Camp spawn changed after verification");
        }
        require(endEntitiesLoaded() && new HashSet<>(crystals()).equals(new HashSet<>(manifest.initialCrystals())),
                "Initial End crystals changed after verification");
    }

    public void load(Consumer<FlagshipManifest> ready, Consumer<String> failure) {
        begin(ready, failure);
        try {
            if (!Files.isRegularFile(manifestPath)) throw new IllegalStateException("Missing flagship manifest " + manifestPath);
            if (Files.size(manifestPath) > 1024 * 1024) throw new IllegalStateException("Flagship manifest exceeds 1 MiB");
            manifest = GSON.fromJson(Files.readString(manifestPath), FlagshipManifest.class);
            Objects.requireNonNull(manifest, "Empty flagship manifest").validateGeometry();
            verifyWorld();
        } catch (Exception exception) { fail(exception); }
    }

    public void verify(Consumer<FlagshipManifest> ready, Consumer<String> failure) {
        begin(ready, failure);
        try {
            if (manifest == null) throw new IllegalStateException("Load or prepare a manifest first");
            manifest.validateGeometry();
            verifyWorld();
        } catch (Exception exception) { fail(exception); }
    }

    public void prepare(Consumer<FlagshipManifest> ready, Consumer<String> failure) {
        begin(ready, failure);
        try {
            if (Files.exists(manifestPath)) throw new IllegalStateException("Manifest already exists. Load and verify it before preparing another world");
            if (overworld().isFlat()) throw new IllegalStateException("Flagship requires a normal survival world");
            requireUnbeatenEnd();
            preparing = true;
            manifest = null;
            discoveredGates.clear();
            discoveredCamps.clear();
            setBorder(overworld(), border);
            setBorder(nether(), 1536);
            setBorder(end(), 2048);
            discoverPositions(() -> prepareGate(0));
        } catch (Exception exception) { fail(exception); }
    }

    /** Call once per actual server tick, including the unarmed preparation phase. */
    public void prepareTick() {
        if (work.isEmpty()) return;
        ticks++;
        try {
            Step step = work.peekFirst();
            if (step.tick()) work.removeFirstOccurrence(step);
        } catch (Exception exception) { fail(exception); }
    }

    private void begin(Consumer<FlagshipManifest> ready, Consumer<String> failure) {
        if (busy()) throw new IllegalStateException("Flagship map operation already running");
        done = Objects.requireNonNull(ready);
        failed = Objects.requireNonNull(failure);
        combatReady = false;
        error = "";
        ticks = 0;
        preparing = false;
        releaseTickets();
    }

    private void discoverPositions(Runnable next) {
        phase = "stronghold-placement";
        var state = overworld().getChunkSource().getGeneratorState();
        List<StructureSet> strongholdSets = state.possibleStructureSets().stream().map(h -> h.value())
                .filter(set -> set.structures().stream().anyMatch(e -> e.structure().is(BuiltinStructures.STRONGHOLD))).toList();
        require(strongholdSets.size() == 1, "Expected one stronghold structure set");
        StructureSet set = strongholdSets.getFirst();
        require(set.structures().size() == 1, "Stronghold structure set must contain only strongholds");
        require(set.placement() instanceof ConcentricRingsStructurePlacement, "Strongholds require concentric ring placement");
        var placement = (ConcentricRingsStructurePlacement) set.placement();
        require(placement.count() == 1 && placement.spread() == 1,
                "World must be created with the flagship datapack's exactly one stronghold");
        // Initializes immutable placement maps and submits vanilla's biome searches on the owner thread.
        state.ensureStructuresGenerated();
        CompletableFuture<List<ChunkPos>> positions = CompletableFuture.supplyAsync(() -> state.getRingPositionsFor(placement));
        work.add(() -> {
            if (!positions.isDone()) return false;
            strongholdPositions = List.copyOf(Objects.requireNonNull(positions.join(), "Missing stronghold ring positions"));
            require(strongholdPositions.size() == 1 && new HashSet<>(strongholdPositions).size() == 1,
                    "Expected exactly one stronghold position");
            next.run();
            return true;
        });
    }

    private Structure structure(ServerLevel level, net.minecraft.resources.ResourceKey<Structure> key) {
        return level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValueOrThrow(key);
    }

    private void prepareGate(int index) {
        if (index == strongholdPositions.size()) { prepareCamp(0, null); return; }
        phase = "portal-" + (index + 1);
        ChunkPos position = strongholdPositions.get(index);
        loadChunks(overworld(), List.of(position), ChunkStatus.STRUCTURE_STARTS, () -> {
            StructureStart start = requireStart(overworld(), position, BuiltinStructures.STRONGHOLD);
            List<Box> rooms = portalRooms(start);
            require(rooms.size() == 1, "Stronghold must contain exactly one generated portal room");
            Box room = rooms.getFirst();
            loadChunks(overworld(), chunks(List.of(expand(room, 1))), ChunkStatus.FULL, () -> {
                Set<Point> frames = new HashSet<>();
                scan(room, point -> {
                    if (state(overworld(), point).is(Blocks.END_PORTAL_FRAME)) frames.add(point);
                }, () -> {
                    require(frames.size() == 12, "Generated portal room does not contain twelve actual frames");
                    List<Point> sorted = frames.stream().sorted(Comparator.comparingInt(Point::x).thenComparingInt(Point::z)).toList();
                    int cx = (int) Math.round(sorted.stream().mapToInt(Point::x).average().orElseThrow());
                    int cz = (int) Math.round(sorted.stream().mapToInt(Point::z).average().orElseThrow());
                    int y = sorted.getFirst().y();
                    List<Box> corridors = List.of(new Box(room.x1() - 1, y + 1, cz - 1, room.x2() + 1, y + 3, cz + 1),
                            new Box(cx - 1, y + 1, room.z1() - 1, cx + 1, y + 3, room.z2() + 1));
                    Gate gate = new Gate("gate-" + (index + 1), new Point(cx, y, cz), sorted, corridors);
                    require(Math.abs(cx) <= border / 2 - 80 && Math.abs(cz) <= border / 2 - 80, "Portal too near world border");
                    for (Point frame : sorted) set(overworld(), frame, state(overworld(), frame).setValue(EndPortalFrameBlock.HAS_EYE, false));
                    for (int x = cx - 1; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) set(overworld(), new Point(x, y, z), Blocks.AIR);
                    for (Box corridor : corridors) {
                        scan(new Box(corridor.x1(), y, corridor.z1(), corridor.x2(), y + 3, corridor.z2()), point -> {
                            if (point.y() > y) set(overworld(), point, Blocks.AIR);
                            else if (Math.abs(point.x() - cx) > 2 || Math.abs(point.z() - cz) > 2) set(overworld(), point, Blocks.STONE_BRICKS);
                        }, () -> {});
                    }
                    work.add(() -> {
                        discoveredGates.add(gate);
                        releaseTickets();
                        prepareGate(index + 1);
                        return true;
                    });
                });
            });
        });
    }

    private void prepareCamp(int slot, Iterator<Point> remaining) {
        if (slot == teams) { prepareFortress(); return; }
        phase = "camp-" + (slot + 1);
        Iterator<Point> candidates = remaining == null ? campCandidates(slot).iterator() : remaining;
        require(candidates.hasNext(), "No safe naturally supplied camp for slot " + slot);
        Point candidate = candidates.next();
        if (discoveredCamps.stream().anyMatch(c -> distance(c.spawn(), candidate) < 64)) {
            work.add(() -> { prepareCamp(slot, candidates); return true; });
            return;
        }
        Box area = new Box(candidate.x() - 24, overworld().getMinY(), candidate.z() - 24,
                candidate.x() + 24, overworld().getMaxY(), candidate.z() + 24);
        loadChunks(overworld(), chunks(List.of(area)), ChunkStatus.FULL, () -> {
            int min = Integer.MAX_VALUE;
            int max = Integer.MIN_VALUE;
            boolean safe = true;
            for (int dx = -5; dx <= 5; dx += 5) for (int dz = -5; dz <= 5; dz += 5) {
                int y = groundY(candidate.x() + dx, candidate.z() + dz);
                BlockState ground = state(overworld(), new Point(candidate.x() + dx, y, candidate.z() + dz));
                safe &= ground.isSolid() && !ground.is(Blocks.ICE) && !ground.is(Blocks.SNOW_BLOCK) && y <= 160;
                min = Math.min(min, y);
                max = Math.max(max, y);
            }
            if (!safe || max - min > 6) { rejectCamp(slot, candidates); return; }
            int ground = max;
            int[] wood = {0};
            scan(new Box(candidate.x() - 24, ground, candidate.z() - 24,
                    candidate.x() + 24, ground + 19, candidate.z() + 24), point -> {
                if ((point.x() - candidate.x()) % 2 == 0 && (point.z() - candidate.z()) % 2 == 0
                        && state(overworld(), point).is(BlockTags.LOGS)) wood[0]++;
            }, () -> {
                if (wood[0] < 6) { rejectCamp(slot, candidates); return; }
                Point spawn = new Point(candidate.x(), ground + 1, candidate.z());
                buildCamp(spawn, () -> {
                    int nearest = (int) discoveredGates.stream().mapToDouble(g -> distance(spawn, g.center())).min().orElseThrow();
                    discoveredCamps.add(new Camp("camp-" + (slot + 1), spawn,
                            new Box(spawn.x() - 12, overworld().getMinY(), spawn.z() - 12,
                                    spawn.x() + 12, overworld().getMaxY(), spawn.z() + 12), nearest, wood[0]));
                    releaseTickets();
                    prepareCamp(slot + 1, null);
                });
            });
        });
    }

    private void rejectCamp(int slot, Iterator<Point> candidates) {
        releaseTickets();
        work.add(() -> { prepareCamp(slot, candidates); return true; });
    }

    private List<Point> campCandidates(int slot) {
        List<Point> candidates = new ArrayList<>();
        List<Integer> offsets = new ArrayList<>();
        offsets.add(0);
        for (int n = 1; n <= 72; n++) { offsets.add(n); offsets.add(-n); }
        for (int radius = 32; radius <= Math.min(1088, border / 2 - 32); radius += 32) {
            for (int offset : offsets) {
                double angle = 2 * Math.PI * slot / teams + offset * .045;
                Point point = new Point((int) Math.round(Math.cos(angle) * radius), 0,
                        (int) Math.round(Math.sin(angle) * radius));
                double nearest = discoveredGates.stream().mapToDouble(g -> distance(point, g.center())).min().orElseThrow();
                if (Math.abs(nearest - 500) <= 22) candidates.add(point);
            }
        }
        return candidates;
    }

    private void buildCamp(Point spawn, Runnable next) {
        int ground = spawn.y() - 1;
        scan(new Box(spawn.x() - 3, ground - 8, spawn.z() - 3, spawn.x() + 3, ground + 2, spawn.z() + 3), point -> {
            set(overworld(), point, point.y() < ground ? Blocks.DIRT : point.y() == ground ? Blocks.COARSE_DIRT : Blocks.AIR);
        }, () -> {
            for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) set(overworld(), new Point(spawn.x() + dx, ground, spawn.z() + dz), Blocks.STONE_BRICKS);
            for (int dx : new int[]{-3, 3}) for (int dz : new int[]{-3, 3})
                set(overworld(), new Point(spawn.x() + dx, ground + 1, spawn.z() + dz), Blocks.TORCH);
            next.run();
        });
    }

    private int groundY(int x, int z) {
        int y = overworld().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        while (y > overworld().getMinY()) {
            BlockState state = overworld().getBlockState(new BlockPos(x, y, z));
            if (!state.isAir() && !state.is(BlockTags.LOGS) && !state.is(BlockTags.LEAVES) && !state.is(Blocks.SNOW)) return y;
            y--;
        }
        return y;
    }

    private void prepareFortress() {
        phase = "fortress";
        Structure fortress = structure(nether(), BuiltinStructures.FORTRESS);
        var generatorState = nether().getChunkSource().getGeneratorState();
        List<ChunkPos> candidates = new ArrayList<>();
        for (var holder : generatorState.possibleStructureSets()) {
            StructureSet set = holder.value();
            if (set.structures().stream().noneMatch(e -> e.structure().value() == fortress)) continue;
            require(set.placement() instanceof RandomSpreadStructurePlacement, "Unsupported fortress placement");
            var placement = (RandomSpreadStructurePlacement) set.placement();
            int spacing = placement.spacing();
            for (int x = Math.floorDiv(-48, spacing); x <= Math.floorDiv(47, spacing); x++) {
                for (int z = Math.floorDiv(-48, spacing); z <= Math.floorDiv(47, spacing); z++) {
                    ChunkPos position = placement.getPotentialStructureChunk(nether().getSeed(), x * spacing, z * spacing);
                    if (Math.abs((position.x() << 4) + 8) < 768 && Math.abs((position.z() << 4) + 8) < 768) candidates.add(position);
                }
            }
        }
        candidates.sort(Comparator.comparingLong(p -> (long) p.x() * p.x() + (long) p.z() * p.z()));
        findFortress(candidates.iterator(), fortress);
    }

    private void findFortress(Iterator<ChunkPos> candidates, Structure fortress) {
        require(candidates.hasNext(), "No naturally generated fortress within the Nether border");
        ChunkPos position = candidates.next();
        loadChunks(nether(), List.of(position), ChunkStatus.STRUCTURE_STARTS, () -> {
            ChunkAccess chunk = nether().getChunk(position.x(), position.z(), ChunkStatus.STRUCTURE_STARTS, false);
            StructureStart start = chunk == null ? null : chunk.getStartForStructure(fortress);
            if (start == null || !start.isValid()) { releaseTickets(); findFortress(candidates, fortress); return; }
            Point fortressPoint = new Point((position.x() << 4) + 8, 64, (position.z() << 4) + 8);
            releaseTickets();
            loadChunks(end(), endChunks(), ChunkStatus.FULL, () -> collectInitialCrystals(fortressPoint));
        });
    }

    private void collectInitialCrystals(Point fortress) {
        phase = "initial-end-crystals";
        work.add(new Step() {
            int polls;
            public boolean tick() {
                requireUnbeatenEnd();
                List<String> crystals = crystals();
                if (crystals.size() != 10 || !endEntitiesLoaded()) {
                    require(++polls <= 1200, "Expected ten initial End crystals, found " + crystals.size());
                    return false;
                }
                manifest = new FlagshipManifest("26.3", overworld().getSeed(), border,
                        List.copyOf(discoveredGates), List.copyOf(discoveredCamps), crystals, fortress, false);
                manifest.validateGeometry();
                verifyWorld();
                return true;
            }
        });
    }

    private void verifyWorld() {
        phase = "verify-world";
        require(!overworld().isFlat(), "Flagship requires a normal survival world");
        require(manifest.seed() == overworld().getSeed(), "Manifest seed differs from the loaded world");
        require(manifest.border() == border, "Manifest border differs from server configuration");
        requireBorder(overworld(), manifest.border());
        requireBorder(nether(), 1536);
        requireBorder(end(), 2048);
        requireUnbeatenEnd();
        discoverPositions(() -> verifyGate(0, new HashSet<>()));
    }

    private void verifyGate(int index, Set<Gate> matched) {
        if (index == strongholdPositions.size()) {
            require(matched.size() == 1, "Manifest gate does not match the generated stronghold");
            verifyCamps();
            return;
        }
        phase = "verify-gate-" + (index + 1);
        ChunkPos position = strongholdPositions.get(index);
        loadChunks(overworld(), List.of(position), ChunkStatus.STRUCTURE_STARTS, () -> {
            List<Box> rooms = portalRooms(requireStart(overworld(), position, BuiltinStructures.STRONGHOLD));
            require(rooms.size() == 1, "Stronghold must contain exactly one natural portal room");
            Box room = rooms.getFirst();
            List<Gate> matches = manifest.gates().stream().filter(g -> g.frames().stream().allMatch(p -> room.contains(p.x(), p.y(), p.z()))).toList();
            require(matches.size() == 1 && matched.add(matches.getFirst()), "Gate is not a distinct generated stronghold portal");
            Gate gate = matches.getFirst();
            List<Box> areas = new ArrayList<>(gate.corridors());
            areas.add(room);
            loadChunks(overworld(), chunks(areas), ChunkStatus.FULL, () -> {
                Set<Point> actualFrames = new HashSet<>();
                scan(room, point -> {
                    BlockState state = state(overworld(), point);
                    if (!state.is(Blocks.END_PORTAL_FRAME)) return;
                    actualFrames.add(point);
                    require(!state.getValue(EndPortalFrameBlock.HAS_EYE), "Portal already has an inserted eye");
                    require(state.getValue(EndPortalFrameBlock.FACING) == inwardFacing(gate.center(), point), "Portal frame faces away from its ring");
                }, () -> {
                    require(actualFrames.equals(new HashSet<>(gate.frames())), "Manifest frames differ from the twelve real generated frames");
                    Point center = gate.center();
                    for (int x = center.x() - 1; x <= center.x() + 1; x++) for (int z = center.z() - 1; z <= center.z() + 1; z++) require(state(overworld(), new Point(x, center.y(), z)).isAir(), "Portal interior is already active or obstructed");
                    for (Box corridor : gate.corridors()) scan(corridor, point -> {
                        require(state(overworld(), point).isAir(), "Portal corridor is obstructed");
                        if (point.y() == corridor.y1() && (Math.abs(point.x() - center.x()) > 2 || Math.abs(point.z() - center.z()) > 2)) require(state(overworld(), new Point(point.x(), point.y() - 1, point.z())).isSolid(), "Portal corridor has no solid floor");
                    }, () -> {});
                    work.add(() -> { verifyGate(index + 1, matched); return true; });
                });
            });
        });
    }

    private void verifyCamps() {
        phase = "verify-camps";
        List<Box> areas = manifest.camps().stream().map(c -> new Box(c.spawn().x() - 5, c.spawn().y() - 1,
                c.spawn().z() - 5, c.spawn().x() + 5, c.spawn().y() + 2, c.spawn().z() + 5)).toList();
        loadChunks(overworld(), chunks(areas), ChunkStatus.FULL, () -> {
            for (Camp camp : manifest.camps()) {
                Point spawn = camp.spawn();
                require(camp.bounds().y1() == overworld().getMinY() && camp.bounds().y2() == overworld().getMaxY(), "Camp bounds do not cover the world build height");
                require(spawn.y() > overworld().getMinY() && spawn.y() + 2 <= overworld().getMaxY(), "Camp spawn is outside build height");
                require(state(overworld(), spawn).isAir() && state(overworld(), new Point(spawn.x(), spawn.y() + 1, spawn.z())).isAir(), "Camp spawn is obstructed");
                require(state(overworld(), new Point(spawn.x(), spawn.y() - 1, spawn.z())).isSolid(), "Camp spawn has no solid floor");
            }
            Point fortress = manifest.fortress();
            ChunkPos position = new ChunkPos(fortress.x() >> 4, fortress.z() >> 4);
            loadChunks(nether(), List.of(position), ChunkStatus.STRUCTURE_STARTS, () -> {
                requireStart(nether(), position, BuiltinStructures.FORTRESS);
                loadChunks(end(), endChunks(), ChunkStatus.FULL, this::verifyCrystals);
            });
        });
    }

    private void verifyCrystals() {
        phase = "verify-end";
        work.add(new Step() {
            int polls;
            public boolean tick() {
                requireUnbeatenEnd();
                if (!endEntitiesLoaded()) { require(++polls <= 1200, "End entity loading timed out"); return false; }
                require(new HashSet<>(crystals()).equals(new HashSet<>(manifest.initialCrystals())), "Initial ten End crystal UUIDs differ from manifest");
                for (String uuid : manifest.initialCrystals()) {
                    Entity entity = end().getEntity(UUID.fromString(uuid));
                    require(entity instanceof EndCrystal && entity.isAlive(), "Initial End crystal is missing or dead");
                }
                if (preparing) persist();
                succeed();
                return true;
            }
        });
    }

    private StructureStart requireStart(ServerLevel level, ChunkPos position, net.minecraft.resources.ResourceKey<Structure> key) {
        ChunkAccess chunk = level.getChunk(position.x(), position.z(), ChunkStatus.STRUCTURE_STARTS, false);
        StructureStart start = chunk == null ? null : chunk.getStartForStructure(structure(level, key));
        require(start != null && start.isValid(), "Missing actual generated " + key.identifier() + " at " + position);
        return start;
    }

    private static List<Box> portalRooms(StructureStart start) {
        return start.getPieces().stream().filter(piece -> piece instanceof StrongholdPieces.PortalRoom).map(piece -> box(piece.getBoundingBox())).toList();
    }

    private List<String> crystals() {
        List<String> result = new ArrayList<>();
        for (Entity entity : end().getAllEntities()) if (entity instanceof EndCrystal && entity.isAlive()) result.add(entity.getUUID().toString());
        result.sort(String::compareTo);
        return result;
    }

    private boolean endEntitiesLoaded() {
        for (ChunkPos position : endChunks()) if (!end().areEntitiesLoaded(position.pack())) return false;
        return true;
    }

    private void requireUnbeatenEnd() {
        require(end().getDragonFight() != null && !end().getDragonFight().hasPreviouslyKilledDragon(), "End battle is missing or was already beaten");
    }

    private void loadChunks(ServerLevel level, List<ChunkPos> positions, ChunkStatus status, Runnable next) {
        work.add(new Step() {
            final Deque<ChunkPos> remaining = new ArrayDeque<>(new LinkedHashSet<>(positions));
            final List<CompletableFuture<ChunkResult<ChunkAccess>>> pending = new ArrayList<>();
            int age;
            public boolean tick() {
                require(++age <= 12000, "Chunk loading timed out during " + phase);
                Iterator<CompletableFuture<ChunkResult<ChunkAccess>>> iterator = pending.iterator();
                while (iterator.hasNext()) {
                    var future = iterator.next();
                    if (!future.isDone()) continue;
                    ChunkResult<ChunkAccess> result = future.join();
                    require(result.isSuccess(), "Chunk loading failed " + result.getError());
                    iterator.remove();
                }
                for (int count = 0; count < CHUNK_BUDGET && pending.size() < CHUNK_BUDGET && !remaining.isEmpty(); count++) {
                    ChunkPos position = remaining.removeFirst();
                    if (tickets.computeIfAbsent(level, ignored -> new HashSet<>()).add(position)) level.getChunkSource().addTicketWithRadius(MAP_TICKET, position, 2);
                    pending.add(level.getChunkSource().getChunkFuture(position.x(), position.z(), status, true));
                }
                if (!remaining.isEmpty() || !pending.isEmpty()) return false;
                next.run();
                return true;
            }
        });
    }

    private void scan(Box box, Consumer<Point> visit, Runnable next) {
        require(box.volume() > 0 && box.volume() <= 200000, "Unexpectedly large scan area");
        work.add(new Step() {
            int x = box.x1();
            int y = box.y1();
            int z = box.z1();
            public boolean tick() {
                for (int budget = 0; budget < BLOCK_BUDGET; budget++) {
                    visit.accept(new Point(x, y, z));
                    if (++x <= box.x2()) continue;
                    x = box.x1();
                    if (++z <= box.z2()) continue;
                    z = box.z1();
                    if (++y <= box.y2()) continue;
                    next.run();
                    return true;
                }
                return false;
            }
        });
    }

    private static List<ChunkPos> chunks(List<Box> boxes) {
        Set<ChunkPos> positions = new LinkedHashSet<>();
        for (Box box : boxes) for (int x = box.x1() >> 4; x <= box.x2() >> 4; x++) for (int z = box.z1() >> 4; z <= box.z2() >> 4; z++) positions.add(new ChunkPos(x, z));
        return List.copyOf(positions);
    }

    private static List<ChunkPos> endChunks() {
        List<ChunkPos> result = new ArrayList<>();
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) result.add(new ChunkPos(x, z));
        return result;
    }

    private static Box box(BoundingBox box) { return new Box(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()); }
    private static Box expand(Box box, int amount) { return new Box(box.x1() - amount, box.y1(), box.z1() - amount, box.x2() + amount, box.y2(), box.z2() + amount); }
    private static double distance(Point a, Point b) { return Math.hypot((double) a.x() - b.x(), (double) a.z() - b.z()); }
    private static BlockState state(ServerLevel level, Point point) { return level.getBlockState(new BlockPos(point.x(), point.y(), point.z())); }
    private static BlockState loadedState(ServerLevel level, Point point) {
        require(level.getChunkSource().getChunkNow(point.x() >> 4, point.z() >> 4) != null, "Verified infrastructure chunk is no longer loaded");
        return state(level, point);
    }
    private static void set(ServerLevel level, Point point, Block block) { set(level, point, block.defaultBlockState()); }
    private static void set(ServerLevel level, Point point, BlockState state) { level.setBlock(new BlockPos(point.x(), point.y(), point.z()), state, Block.UPDATE_CLIENTS); }
    private static Direction inwardFacing(Point center, Point frame) {
        if (frame.x() < center.x() - 1) return Direction.EAST;
        if (frame.x() > center.x() + 1) return Direction.WEST;
        return frame.z() < center.z() ? Direction.SOUTH : Direction.NORTH;
    }

    private static void setBorder(ServerLevel level, int size) { level.getWorldBorder().setCenter(0, 0); level.getWorldBorder().setSize(size); }
    private static void requireBorder(ServerLevel level, int size) {
        var border = level.getWorldBorder();
        require(border.getCenterX() == 0 && border.getCenterZ() == 0 && border.getSize() == size && border.getLerpTime() == 0,
                "World border differs from manifest for " + level.dimension().identifier());
    }

    private void persist() {
        try {
            Files.createDirectories(manifestPath.toAbsolutePath().getParent());
            Path temporary = manifestPath.resolveSibling(manifestPath.getFileName() + ".tmp");
            Files.writeString(temporary, GSON.toJson(manifest));
            Files.move(temporary, manifestPath, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException exception) { throw new IllegalStateException("Cannot save flagship manifest", exception); }
    }

    private void succeed() {
        combatReady = true;
        phase = "ready";
        work.clear();
        Consumer<FlagshipManifest> completion = done;
        done = null;
        failed = null;
        if (completion != null) completion.accept(manifest);
    }

    private void fail(Exception exception) {
        combatReady = false;
        phase = "failed";
        error = exception.toString();
        work.clear();
        releaseTickets();
        Consumer<String> failure = failed;
        done = null;
        failed = null;
        if (failure != null) failure.accept(error);
    }

    private void releaseTickets() {
        tickets.forEach((level, positions) -> positions.forEach(position -> level.getChunkSource().removeTicketWithRadius(MAP_TICKET, position, 2)));
        tickets.clear();
    }

    @Override public void close() { combatReady = false; work.clear(); releaseTickets(); phase = "closed"; }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
    @FunctionalInterface private interface Step { boolean tick(); }
}
