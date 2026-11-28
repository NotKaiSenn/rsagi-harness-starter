package org.rsagi.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedWriter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.rsagi.runtime.FrameClock;
import org.rsagi.server.flagship.FlagshipRules;

/** Owner-thread training controller. Its audit evidence carries no formal certification. */
public final class ServerGate {
    private static final ArrayBlockingQueue<Job> QUEUE = new ArrayBlockingQueue<>(64);
    private static final Map<String, LongAdder> DENIED = new ConcurrentHashMap<>();
    private static volatile FrameClock clock;
    private static volatile boolean inSimulation;
    private static volatile Thread owner;
    private static volatile boolean enabled;
    private static MinecraftServer server;
    private static Map<String, UUID> roster = Map.of();
    private static HttpServer httpServer;
    private static ThreadPoolExecutor httpExecutor;
    private static BufferedWriter audit;
    private static String token;
    private static long auditSequence;
    private static String previousHash = "0".repeat(64);
    private static long framesExecuted;
    private static long logicalTickLimit;
    private static long nativeBefore;
    private static boolean dragonDeathPending;
    private static long dragonDeathFrame = -1;
    private static Path runDirectory;
    private static ServerClientBridge bridge;
    private static FlagshipRules flagship;
    private static final Map<Class<?>, String> PACKET_METHODS = packetMethods();
    private static final Map<String, Map<String, String>> ACTIONS = new TreeMap<>();

    private static final class Job {
        final Map<String, String> fields;
        final CompletableFuture<Object> result = new CompletableFuture<>();
        // Cancellation only succeeds before owner-thread execution begins.
        final AtomicInteger state = new AtomicInteger();
        Job(Map<String, String> fields) { this.fields = fields; }
    }

    private ServerGate() {}

    public static void enable() { enabled = true; }

    public static boolean beforeCycle(MinecraftServer current) {
        if (!enabled) return true;
        if (owner == null) {
            if (!current.isReady()) return true;
            owner = Thread.currentThread();
            server = current;
            try { initialize(current.getServerDirectory().resolve("config/rsagi-server")); }
            catch (Exception failure) { throw new IllegalStateException("RSAGI control initialization failed", failure); }
        }
        requireOwner(current);
        for (int count = 0; count < 64; count++) {
            Job job = QUEUE.poll();
            if (job == null) break;
            if (!job.state.compareAndSet(0, 1)) continue;
            try { job.result.complete(control(job.fields)); }
            catch (Exception failure) { job.result.completeExceptionally(failure); }
            finally { job.state.set(2); }
        }
        if (clock == null) {
            if (flagship != null) flagship.tick();
            return true;
        }
        if (flagship != null && (flagship.runtimePhase().equals("ABORTED") ||
                (flagship.runtimePhase().equals("FINISHED") && !flagship.terminalReason().equals("DRAGON_DEFEATED")))) {
            clock.abort("FLAGSHIP_ENDED_WITHOUT_DRAGON_DEATH");
            if (bridge != null) bridge.release();
            return false;
        }
        try {
            if (bridge != null && clock.phase() == FrameClock.Phase.COLLECTING) bridge.checkBoundaryDeadline();
            if (bridge != null && clock.phase() == FrameClock.Phase.STEPPING
                    && !bridge.readyForFrame(clock.remaining() == 5)) return false;
            if (!clock.beginFrame()) return false;
            nativeBefore = current.getTickCount();
            inSimulation = true;
            if (bridge != null) bridge.replay();
            return true;
        } catch (Exception failure) {
            inSimulation = false;
            clock.abort("CLIENT_FRAME_FAILED");
            if (bridge != null) bridge.release();
            record("ABORT", Map.of("reason", failure.toString()));
            return false;
        }
    }

    public static void afterCycle(MinecraftServer current) {
        if (clock == null || !inSimulation) return;
        requireOwner(current);
        try {
            if (current.getTickCount() != nativeBefore + 1) throw new IllegalStateException("NATIVE_TICK_DELTA_NOT_ONE");
            framesExecuted++;
            if (flagship != null) flagship.tick();
            clock.completeFrame();
            if (bridge != null) bridge.completeFrame();
            if (clock.phase() == FrameClock.Phase.COLLECTING) {
                record("ROUND_COMPLETE", Map.of("round", clock.round() - 1, "logicalTicks", clock.logicalTicks(), "framesExecuted", framesExecuted));
                ACTIONS.clear();
                if (bridge != null) bridge.boundary();
                if (dragonDeathPending) {
                    clock.finish();
                    if (bridge != null) bridge.release();
                    record("MATCH_FINISHED", Map.of("reason", "DRAGON_DEFEATED", "deathFrame", dragonDeathFrame, "framesExecuted", framesExecuted));
                } else if (logicalTickLimit > 0 && clock.logicalTicks() >= logicalTickLimit) {
                    if (flagship != null && flagship.runtimePhase().equals("RUNNING")) flagship.finishAtTimeLimit();
                    clock.finish();
                    if (bridge != null) bridge.release();
                    record("MATCH_FINISHED", Map.of("reason", "GAME_TIME_LIMIT", "logicalTicks", clock.logicalTicks(), "framesExecuted", framesExecuted));
                }
            }
        } catch (Exception failure) {
            clock.abort("NATIVE_STEP_FAILED");
            if (bridge != null) bridge.release();
            record("ABORT", Map.of("reason", failure.toString()));
        } finally {
            inSimulation = false;
        }
    }

    public static boolean allowTasks() {
        return clock == null || clock.phase() == FrameClock.Phase.STOPPING
                || (inSimulation && Thread.currentThread() == owner);
    }

    public static boolean controlOnly() { return clock != null && !inSimulation; }

    private static Map<Class<?>, String> packetMethods() {
        Map<Class<?>, String> methods = new HashMap<>();
        for (var method : ServerGamePacketListenerImpl.class.getMethods()) {
            if (method.getName().startsWith("handle") && method.getParameterCount() == 1
                    && Packet.class.isAssignableFrom(method.getParameterTypes()[0])) {
                methods.put(method.getParameterTypes()[0], method.getName());
            }
        }
        return Map.copyOf(methods);
    }

    public static boolean allowPacket(Packet<?> packet, PacketListener listener) {
        if (clock == null) return true;
        String name = packet.getClass().getSimpleName();
        if (name.equals("ServerboundKeepAlivePacket") || name.equals("ServerboundPingRequestPacket")) return true;
        if (bridge != null && listener instanceof ServerGamePacketListenerImpl gameListener) {
            // Native movement has Pos/Rot/PosRot subclasses, while its handler
            // accepts their common ServerboundMovePlayerPacket base type.
            String method = null;
            for (Class<?> type = packet.getClass(); type != null && method == null; type = type.getSuperclass()) {
                method = PACKET_METHODS.get(type);
            }
            if (method != null) return bridge.capture(gameListener, packet, method);
        }
        if (name.equals("ServerboundPongPacket")) return true;
        DENIED.computeIfAbsent(name, ignored -> new LongAdder()).increment();
        return false;
    }

    public static boolean ingress(ServerGamePacketListenerImpl listener, Packet<?> packet, String method) {
        if (clock == null) return true;
        if (bridge != null) return bridge.capture(listener, packet, method);
        return allowPacket(packet, listener);
    }

    public static Thread ownerThread() { return owner; }

    public static boolean rejectConnection(Connection connection) {
        if (clock == null) return false;
        connection.disconnect(Component.literal("RSAGI training roster is locked"));
        return true;
    }

    public static void disconnected(ServerGamePacketListenerImpl listener) {
        if (flagship != null) {
            var notice = new Job(Map.of("op", "flagship-disconnect", "uuid", listener.getPlayer().getUUID().toString()));
            if (!QUEUE.offer(notice)) {
                if (clock != null) clock.abort("CONTROL_QUEUE_FULL_ON_DISCONNECT");
            }
        }
        FrameClock active = clock;
        if (active == null || active.phase() == FrameClock.Phase.FINISHED || active.phase() == FrameClock.Phase.STOPPING) return;
        if (roster.containsValue(listener.getPlayer().getUUID())) {
            active.abort("PARTICIPANT_DISCONNECTED");
            if (bridge != null) bridge.release();
            record("ABORT", Map.of("reason", "PARTICIPANT_DISCONNECTED"));
        }
    }

    public static void dragonDefeated(EnderDragon dragon) {
        if (flagship != null) flagship.dragonDefeated(dragon);
        if (clock == null || !inSimulation || dragonDeathPending) return;
        dragonDeathPending = true;
        dragonDeathFrame = framesExecuted + 1;
        record("DRAGON_DEATH", Map.of("dragon", dragon.getUUID().toString(), "frame", dragonDeathFrame));
    }

    public static void shutdown() {
        if (flagship != null) { flagship.close(); flagship = null; }
        if (clock != null) clock.stop();
        if (bridge != null) bridge.release();
        if (httpServer != null) httpServer.stop(0);
        if (httpExecutor != null) httpExecutor.shutdownNow();
        for (Job job : QUEUE) job.result.completeExceptionally(new IllegalStateException("SERVER_STOPPED"));
        QUEUE.clear();
        if (audit != null) {
            try { audit.close(); }
            catch (IOException failure) { throw new IllegalStateException("Audit close failed", failure); }
            audit = null;
        }
    }

    private static void requireOwner(MinecraftServer current) {
        if (owner != Thread.currentThread() || server != current) throw new IllegalStateException("Wrong server owner thread");
    }

    private static void initialize(Path directory) throws Exception {
        PrivatePaths.directory(directory);
        Path configuration = directory.resolve("runtime.properties");
        if (!Files.exists(configuration)) Files.writeString(configuration, "# Organizer-private localhost control plane\ncontrol.port=28766\n");
        Properties properties = new Properties();
        try (var input = Files.newBufferedReader(configuration, StandardCharsets.UTF_8)) { properties.load(input); }
        int port = Integer.parseInt(properties.getProperty("control.port", "28766"));
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid control.port");
        logicalTickLimit = Long.parseLong(properties.getProperty("competition.max_logical_ticks", "0"));
        if (logicalTickLimit < 0 || (logicalTickLimit != 0 && logicalTickLimit % 5 != 0))
            throw new IllegalArgumentException("competition.max_logical_ticks must be zero or a positive multiple of five");
        Path tokenPath = directory.resolve("token");
        if (!Files.exists(tokenPath)) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            PrivatePaths.createFile(tokenPath);
            Files.writeString(tokenPath, HexFormat.of().formatHex(random) + "\n");
        }
        PrivatePaths.file(tokenPath);
        token = Files.readString(tokenPath).strip();
        if (!token.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid organizer token");
        bridge = ServerClientBridge.createIfConfigured(properties, directory);
        runDirectory = directory.resolve("runs").resolve(UUID.randomUUID().toString());
        PrivatePaths.directory(runDirectory);
        
        Path auditPath = runDirectory.resolve("audit.jsonl");
        PrivatePaths.createFile(auditPath);
        audit = Files.newBufferedWriter(auditPath, StandardCharsets.UTF_8);
        httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
        httpExecutor = new ThreadPoolExecutor(4, 4, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(32), runnable -> {
            Thread thread = new Thread(runnable, "rsagi-server-control");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
        httpServer.setExecutor(httpExecutor);
        httpServer.createContext("/control", ServerGate::http);
        httpServer.start();
        record("BOOT", Map.of("certified", false, "controlPort", port, "runtime", "FABRIC_NATIVE_SERVER_TRAINING"));
        if (Boolean.parseBoolean(properties.getProperty("flagship.enabled", "false"))) flagship = new FlagshipRules(server, directory);
    }

    private static Object control(Map<String, String> fields) throws Exception {
        String operation = Objects.requireNonNull(fields.get("op"), "Missing op");
        switch (operation) {
            case "status": return status();
            case "flagship-disconnect": {
                if (flagship != null) flagship.onDisconnect(UUID.fromString(fields.get("uuid")));
                return Map.of("accepted", true);
            }
            case "flagship": {
                if (flagship == null) throw new IllegalStateException("FLAGSHIP_NOT_ENABLED");
                String args = fields.getOrDefault("args", "status").strip();
                if (args.isBlank() || args.contains("\n") || args.contains("\r")) throw new IllegalArgumentException("One flagship command required");
                String[] command = args.split("\\s+");
                if (command[0].equals("synchronized-start") || (command[0].equals("training-start") && bridge != null)) {
                    if (bridge == null) throw new IllegalStateException("CLIENT_BRIDGE_REQUIRED_FOR_SYNCHRONIZED_START");
                    if (clock != null) throw new IllegalStateException("ALREADY_ARMED");
                    if (command.length != 2 || !command[1].equals("confirm")) throw new IllegalArgumentException("Explicit synchronized start confirm required");
                    var requested = flagship.roster();
                    if (requested.isEmpty()) throw new IllegalStateException("REGISTER_TEAMS_BEFORE_START");
                    flagship.useSynchronizedTraining();
                    try {
                        flagship.command(new String[]{"training-start", "confirm"});
                        String rosterText = requested.entrySet().stream().map(entry -> entry.getKey()+":"+entry.getValue()).collect(java.util.stream.Collectors.joining(","));
                        Object result = arm(Map.of("roster", rosterText));
                        record("FLAGSHIP_SYNCHRONIZED_START", Map.of("nativeTick", server.getTickCount(), "framesExecuted", framesExecuted));
                        return result;
                    } catch (Exception failure) {
                        if (clock == null) { roster = Map.copyOf(requested); clock = new FrameClock(requested.keySet(), new SecureRandom().nextLong()); }
                        clock.abort("FLAGSHIP_SYNCHRONIZED_START_FAILED");
                        flagship.abort("SYNCHRONIZED_START_FAILED");
                        bridge.release();
                        throw failure;
                    }
                }
                return flagship.command(command);
            }
            case "probe": return NativeServerProbe.snapshot(server);
            case "inspect-block": {
                String dimension = fields.getOrDefault("dimension", "minecraft:overworld");
                var level = java.util.stream.StreamSupport.stream(server.getAllLevels().spliterator(), false)
                    .filter(world -> world.dimension().identifier().toString().equals(dimension)).findFirst().orElseThrow();
                var pos = new net.minecraft.core.BlockPos(Integer.parseInt(fields.get("x")), Integer.parseInt(fields.get("y")), Integer.parseInt(fields.get("z")));
                if (!level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) throw new IllegalStateException("BLOCK_CHUNK_NOT_LOADED");
                var state = level.getBlockState(pos);
                return Map.of("privateOrganizerOnly", true, "block", net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), "state", state.toString());
            }
            case "console": {
                if (clock != null) throw new IllegalStateException("WORLD_MUTATION_LOCKED");
                String command = Objects.requireNonNull(fields.get("command"), "Missing command");
                if (command.isBlank() || command.length() > 4096 || command.indexOf('\n') >= 0) throw new IllegalArgumentException("Invalid command");
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
                record("ORGANIZER_COMMAND", Map.of("command", command));
                return Map.of("accepted", true);
            }
            case "arm": return arm(fields);
            case "reserve": {
                requireClock();
                clock.reserve(fields.get("team"), number(fields, "round"), Math.toIntExact(number(fields, "credits")));
                record("CREDIT_RESERVED", fields);
                return status();
            }
            case "wait": {
                requireClock();
                clock.waitForCredit(fields.get("team"), number(fields, "round"));
                record("WAIT_SUBMITTED", fields);
                return status();
            }
            case "ready": {
                requireClock();
                clock.ready(fields.get("team"), number(fields, "round"));
                record("TEAM_READY", fields);
                return status();
            }
            case "submit": {
                requireClock();
                String team = fields.get("team");
                String action = fields.get("action");
                if (!roster.containsKey(team) || ACTIONS.containsKey(team)) throw new IllegalArgumentException("Unknown/duplicate actor");
                Set<String> allowed = bridge == null ? Set.of("WAIT") : Set.of("WAIT", "ACT", "KEY_PRESS", "GUI_CLICK", "CHAT");
                if (!allowed.contains(action)) throw new IllegalArgumentException("Unsupported action for this runtime");
                if (!action.equals("WAIT")) {
                    if (clock.reservations().getOrDefault(team, 0) < 1) throw new IllegalStateException("Reserve credits before action");
                    String why = fields.getOrDefault("why", "");
                    if (why.isBlank() || why.length() > 300) throw new IllegalArgumentException("Brief why required");
                }
                Map<String, String> copy = new HashMap<>(fields);
                copy.put("uuid", roster.get(team).toString());
                clock.ready(team, number(fields, "round"));
                ACTIONS.put(team, Map.copyOf(copy));
                record("ACTION_SUBMITTED", copy);
                return status();
            }
            case "advance": {
                requireClock();
                var batch = clock.advance();
                if (bridge != null) bridge.prepare(Map.copyOf(ACTIONS), batch.executionOrder().stream().map(entry -> entry.teamId()).toList());
                record("STEP_RESERVED", Map.of("round", batch.roundId(), "order", batch.executionOrder().stream().map(entry -> entry.teamId()).toList()));
                return status();
            }
            case "abort": {
                if (clock == null) throw new IllegalStateException("NOT_ARMED");
                String reason = fields.getOrDefault("reason", "ORGANIZER_ABORT");
                if (!reason.matches("[A-Z0-9_:-]{1,120}")) throw new IllegalArgumentException("Invalid abort reason");
                if (clock.phase() != FrameClock.Phase.ABORTED && clock.phase() != FrameClock.Phase.FINISHED && clock.phase() != FrameClock.Phase.STOPPING) {
                    clock.abort(reason);
                    if (flagship != null && flagship.runtimePhase().equals("RUNNING")) flagship.abort(reason);
                    if (bridge != null) bridge.release();
                    record("ABORT", Map.of("reason", reason));
                }
                return status();
            }
            case "stop": {
                if (clock != null) clock.stop();
                if (bridge != null) bridge.release();
                record("STOP", Map.of("framesExecuted", framesExecuted));
                server.halt(false);
                return Map.of("stopping", true);
            }
            default: throw new IllegalArgumentException("Unknown operation");
        }
    }

    private static Object arm(Map<String, String> fields) throws Exception {
        if (clock != null) throw new IllegalStateException("ALREADY_ARMED");
        Map<String, UUID> ids = new TreeMap<>();
        for (String item : Objects.requireNonNull(fields.get("roster"), "Missing roster").split(",")) {
            String[] pair = item.split(":", 2);
            if (pair.length != 2 || !pair[0].matches("[A-Za-z0-9_.-]{1,64}")
                    || ids.putIfAbsent(pair[0], UUID.fromString(pair[1])) != null) throw new IllegalArgumentException("Invalid roster");
        }
        if (ids.isEmpty() || ids.size() > 16 || new HashSet<>(ids.values()).size() != ids.size()) throw new IllegalArgumentException("Invalid roster size/UUID");
        if (flagship != null) flagship.validateArm(Map.copyOf(ids));
        Set<UUID> expected = new HashSet<>(ids.values());
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive()) throw new IllegalStateException("DEAD_PLAYER_AT_ARM");
            online.add(player.getUUID());
        }
        if (!online.equals(expected)) throw new IllegalStateException("ROSTER_ONLINE_MISMATCH");
        Set<UUID> sessions = new HashSet<>();
        Map<UUID, ServerGamePacketListenerImpl> listeners = new HashMap<>();
        for (Connection connection : List.copyOf(server.getConnection().getConnections())) {
            if (!connection.isConnected()) continue;
            if (!(connection.getPacketListener() instanceof ServerGamePacketListenerImpl listener)) throw new IllegalStateException("PENDING_CONNECTION_AT_ARM");
            if (!sessions.add(listener.getPlayer().getUUID())) throw new IllegalStateException("DUPLICATE_CONNECTION_AT_ARM");
            listeners.put(listener.getPlayer().getUUID(), listener);
        }
        if (!sessions.equals(expected)) throw new IllegalStateException("ROSTER_SESSION_MISMATCH");
        long seed = new SecureRandom().nextLong();
        Path seedPath = runDirectory.resolve("private-seed.txt");
        PrivatePaths.createFile(seedPath);
        Files.writeString(seedPath, Long.toString(seed));
        FrameClock prepared = new FrameClock(ids.keySet(), seed);
        try {
            if (bridge != null) bridge.arm(Map.copyOf(ids), Map.copyOf(listeners));
            record("ARMED", Map.of("roster", ids, "seedCommitment", prepared.commitment(), "nativeTick", server.getTickCount()));
        } catch (Exception failure) {
            if (bridge != null) bridge.release();
            throw failure;
        }
        roster = Map.copyOf(ids);
        clock = prepared;
        try {
            if (bridge != null) bridge.boundary();
        } catch (Exception failure) {
            clock.abort("CLIENT_ARM_FAILED");
            bridge.release();
            record("ABORT", Map.of("reason", failure.toString()));
            throw failure;
        }
        return status();
    }

    private static void requireClock() {
        if (clock == null) throw new IllegalStateException("NOT_ARMED");
        if (clock.phase() == FrameClock.Phase.FINISHED || dragonDeathPending) throw new IllegalStateException("MATCH_FINISHED");
        if (bridge != null && !bridge.boundaryReady()) throw new IllegalStateException("CLIENT_BOUNDARY_NOT_ACKNOWLEDGED");
    }

    private static long number(Map<String, String> fields, String key) { return Long.parseLong(Objects.requireNonNull(fields.get(key), key)); }

    private static Map<String, Object> status() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runtime", "FABRIC_NATIVE_SERVER_TRAINING");
        result.put("certified", false);
        result.put("strictCertified", false);
        result.put("client_frame_lockstep_verified", false);
        result.put("model_metering_enforced", false);
        result.put("score_attribution_verified", false);
        result.put("coverageLimits", List.of("Training server runtime only", "Client synchronization requires deployment verification", "Model calls require external credit metering", "Scoring attribution requires separate event verification"));
        result.put("clientBridge", bridge == null ? Map.of("enabled", false) : bridge.status());
        result.put("phase", clock == null ? "BOOTSTRAP" : clock.phase().name());
        result.put("nativeTick", server.getTickCount());
        result.put("framesExecuted", framesExecuted);
        result.put("logicalTickLimit", logicalTickLimit);
        result.put("dragonDeathPending", dragonDeathPending);
        result.put("dragonDeathFrame", dragonDeathFrame);
        if (flagship != null) result.put("flagship", flagship.status());
        Map<String, Long> denied = new TreeMap<>();
        DENIED.forEach((name, count) -> denied.put(name, count.sum()));
        result.put("deniedPackets", denied);
        if (clock != null) {
            result.put("round", clock.round());
            result.put("logicalTicks", clock.logicalTicks());
            result.put("remainingFrames", clock.remaining());
            result.put("credits", clock.credits());
            result.put("reservations", clock.reservations());
            result.put("ready", clock.ready());
            result.put("seedCommitment", clock.commitment());
            result.put("roster", roster);
            result.put("fault", clock.fault());
        }
        return result;
    }

    public static synchronized void record(String type, Object data) {
        if (audit == null) return;
        try {
            String payload = Json.encode(Map.of("type", type, "data", data));
            long next = auditSequence + 1;
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((next + "|" + previousHash + "|" + payload).getBytes(StandardCharsets.UTF_8)));
            audit.write(Json.encode(Map.of("sequence", next, "previous", previousHash, "payload", payload, "hash", hash)));
            audit.newLine();
            audit.flush();
            auditSequence = next;
            previousHash = hash;
        } catch (Exception failure) {
            if (clock != null) clock.abort("AUDIT_FAILED");
            throw new IllegalStateException("Audit write failed", failure);
        }
    }

    private static void http(HttpExchange exchange) throws IOException {
        try {
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            byte[] supplied = authorization == null ? new byte[0] : authorization.getBytes(StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(supplied, ("Bearer " + token).getBytes(StandardCharsets.UTF_8))) { respond(exchange, 403, Map.of("error", "UNAUTHORIZED")); return; }
            if (!exchange.getRequestMethod().equals("POST")) { respond(exchange, 405, Map.of("error", "POST_REQUIRED")); return; }
            byte[] bytes = exchange.getRequestBody().readNBytes(8193);
            if (bytes.length > 8192) { respond(exchange, 413, Map.of("error", "BODY_TOO_LARGE")); return; }
            Map<String, String> fields = new HashMap<>();
            for (String part : new String(bytes, StandardCharsets.UTF_8).split("&")) {
                String[] pair = part.split("=", 2);
                if (pair.length != 2) throw new IllegalArgumentException("Invalid form");
                String name = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
                String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                if (fields.putIfAbsent(name, value) != null) throw new IllegalArgumentException("Duplicate field");
            }
            Job job = new Job(Map.copyOf(fields));
            if (!QUEUE.offer(job)) { respond(exchange, 429, Map.of("error", "CONTROL_QUEUE_FULL")); return; }
            try { respond(exchange, 200, Map.of("ok", true, "result", job.result.get(20, TimeUnit.SECONDS))); }
            catch (TimeoutException timeout) {
                boolean cancelled = job.state.compareAndSet(0, 2);
                respond(exchange, cancelled ? 504 : 202, Map.of("error", cancelled ? "CONTROL_CANCELLED_BEFORE_EXECUTION" : "CONTROL_EXECUTING"));
            } catch (ExecutionException failure) { respond(exchange, 409, Map.of("error", String.valueOf(failure.getCause().getMessage()))); }
        } catch (Exception failure) { respond(exchange, 400, Map.of("error", failure.getClass().getSimpleName() + ": " + failure.getMessage())); }
        finally { exchange.close(); }
    }

    private static void respond(HttpExchange exchange, int code, Object value) throws IOException {
        byte[] bytes = Json.encode(value).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(code, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
