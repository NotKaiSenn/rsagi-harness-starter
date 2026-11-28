package org.rsagi.expedition.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Thread-safe, server-independent accounting and barrier state machine.
 *
 * <p>This class does not freeze Minecraft, invoke models, authenticate callers, or
 * enforce token metering. An authoritative adapter must do those jobs. Reserve
 * credits before starting a model call; call ready only after its work is over.
 * The atomic ready overload is intended for controlled demonstrations/tests.
 */
public final class RoundCoordinator {
    public static final int TICKS_PER_ROUND = 5;

    public enum Phase { LOBBY, COLLECTING, STEPPING, PAUSED }
    public enum Resolution { READY, TIMEOUT, ABSENT }
    public enum ErrorCode {
        INVALID_ARGUMENT, WRONG_PHASE, NO_TEAMS, DUPLICATE_TEAM, UNKNOWN_TEAM,
        STALE_ROUND, ALREADY_RESERVED, ALREADY_READY, NOT_RESERVED,
        INSUFFICIENT_CREDITS, ROUND_INCOMPLETE, INVALID_CHECKPOINT
    }
    public enum EventType {
        TEAM_REGISTERED, STARTED, CREDIT_GRANTED, CREDIT_RESERVED, TEAM_READY,
        REFEREE_RESOLVED, STEP_FROZEN, STEP_COMPLETED, PAUSED, RESUMED
    }

    public static final class RuleViolation extends IllegalStateException {
        private final ErrorCode code;

        public RuleViolation(ErrorCode code, String message) {
            super(message);
            this.code = Objects.requireNonNull(code);
        }

        public ErrorCode code() { return code; }
    }

    /** The seed and checkpoints are organizer-private; publish only its commitment. */
    public record Config(int creditCap, long committedSeed) {
        public Config {
            if (creditCap < 1) fail(ErrorCode.INVALID_ARGUMENT, "creditCap must be positive");
        }
    }

    public record Decision(Resolution resolution, int spentCredits) {
        public Decision {
            Objects.requireNonNull(resolution, "resolution");
            if (spentCredits < 0) fail(ErrorCode.INVALID_ARGUMENT, "negative spending");
        }
    }

    public record RoundEntry(String teamId, Resolution resolution,
                             int spentCredits, int remainingCredits) {}

    /** Immutable input for the adapter's next five-tick execution window. */
    public record RoundSnapshot(long roundId, long startTick, int ticksToAdvance,
                                List<RoundEntry> executionOrder) {
        public RoundSnapshot { executionOrder = List.copyOf(executionOrder); }
    }

    /** Contains identifiers/accounting only, never prompts, model outputs or action payloads. */
    public record AuditEvent(long sequence, EventType type, long roundId, long logicalTick,
                             String teamId, int creditAmount, Resolution resolution,
                             List<String> executionOrder) {
        public AuditEvent { executionOrder = List.copyOf(executionOrder); }
    }

    /**
     * Full coordinator checkpoint for trusted organizer storage. Restore alongside
     * the matching world/action/model state, not as a standalone game rollback.
     */
    public record Checkpoint(Config config, Phase phase, Phase pausedFrom,
                             long roundId, long logicalTick,
                             Map<String, Integer> credits,
                             Map<String, Integer> reservations,
                             Map<String, Decision> decisions,
                             RoundSnapshot frozenSnapshot, List<AuditEvent> auditEvents) {
        public Checkpoint {
            credits = immutableMap(credits);
            reservations = immutableMap(reservations);
            decisions = immutableMap(decisions);
            auditEvents = List.copyOf(auditEvents);
        }
    }

    private final Config config;
    private final Map<String, Integer> credits = new TreeMap<>();
    private final Map<String, Integer> reservations = new TreeMap<>();
    private final Map<String, Decision> decisions = new TreeMap<>();
    private final List<AuditEvent> audit = new ArrayList<>();
    private Phase phase = Phase.LOBBY;
    private Phase pausedFrom;
    private long roundId;
    private long logicalTick;
    private RoundSnapshot frozenSnapshot;

    public RoundCoordinator(Config config) { this.config = Objects.requireNonNull(config); }

    public RoundCoordinator(int creditCap, long committedSeed) {
        this(new Config(creditCap, committedSeed));
    }

    public synchronized void registerTeam(String teamId) {
        requirePhase(Phase.LOBBY);
        checkTeamId(teamId);
        if (credits.containsKey(teamId)) fail(ErrorCode.DUPLICATE_TEAM, "team already registered");
        credits.put(teamId, 0);
        record(EventType.TEAM_REGISTERED, teamId, 0, null, List.of());
    }

    public synchronized void start() {
        requirePhase(Phase.LOBBY);
        if (credits.isEmpty()) fail(ErrorCode.NO_TEAMS, "register at least one team");
        roundId = 1;
        phase = Phase.COLLECTING;
        record(EventType.STARTED, "", 0, null, List.of());
        grantCredits();
    }

    /** Reserve exactly once, before any model computation for this round. No refund. */
    public synchronized void reserve(String teamId, long submittedRound, int spendCredits) {
        requireSubmission(teamId, submittedRound);
        if (reservations.containsKey(teamId)) fail(ErrorCode.ALREADY_RESERVED, "already reserved this round");
        if (spendCredits < 0) fail(ErrorCode.INVALID_ARGUMENT, "spending must be nonnegative");
        if (spendCredits > credits.get(teamId)) fail(ErrorCode.INSUFFICIENT_CREDITS, "spending exceeds balance");
        credits.put(teamId, credits.get(teamId) - spendCredits);
        reservations.put(teamId, spendCredits);
        record(EventType.CREDIT_RESERVED, teamId, spendCredits, null, List.of());
    }

    /** Mark an already reserved call finished; a zero reservation is a wait. */
    public synchronized void ready(String teamId, long submittedRound) {
        requireSubmission(teamId, submittedRound);
        if (!reservations.containsKey(teamId)) fail(ErrorCode.NOT_RESERVED, "reserve before ready");
        decisions.put(teamId, new Decision(Resolution.READY, reservations.get(teamId)));
        record(EventType.TEAM_READY, teamId, reservations.get(teamId), Resolution.READY, List.of());
    }

    /** Atomic convenience for trusted callers; model adapters should reserve before invoking. */
    public synchronized void ready(String teamId, long submittedRound, int spendCredits) {
        reserve(teamId, submittedRound, spendCredits);
        ready(teamId, submittedRound);
    }

    /** Explicit referee action. Existing reserved credit stays spent even on timeout. */
    public synchronized void refereeResolve(String teamId, long submittedRound, Resolution reason) {
        requireSubmission(teamId, submittedRound);
        if (reason != Resolution.TIMEOUT && reason != Resolution.ABSENT) {
            fail(ErrorCode.INVALID_ARGUMENT, "referee resolution must be TIMEOUT or ABSENT");
        }
        reservations.putIfAbsent(teamId, 0);
        decisions.put(teamId, new Decision(reason, reservations.get(teamId)));
        record(EventType.REFEREE_RESOLVED, teamId, reservations.get(teamId), reason, List.of());
    }

    public synchronized boolean isRoundComplete() {
        return phase == Phase.COLLECTING && decisions.size() == credits.size();
    }

    /** Freeze one complete round. It remains frozen until an explicit completion acknowledgement. */
    public synchronized RoundSnapshot beginStep() {
        requirePhase(Phase.COLLECTING);
        if (!isRoundComplete()) fail(ErrorCode.ROUND_INCOMPLETE, "every team needs a disposition");
        frozenSnapshot = buildSnapshot();
        phase = Phase.STEPPING;
        record(EventType.STEP_FROZEN, "", 0, null,
                frozenSnapshot.executionOrder().stream().map(RoundEntry::teamId).toList());
        return frozenSnapshot;
    }

    /** Call only after the adapter has completed exactly five logical world ticks. */
    public synchronized void completeStep(long completedRound) {
        requirePhase(Phase.STEPPING);
        requireRound(completedRound);
        // Check overflow before making any partial state change.
        long nextTick = Math.addExact(logicalTick, TICKS_PER_ROUND);
        long nextRound = Math.addExact(roundId, 1);
        logicalTick = nextTick;
        record(EventType.STEP_COMPLETED, "", 0, null, List.of());
        roundId = nextRound;
        reservations.clear();
        decisions.clear();
        frozenSnapshot = null;
        phase = Phase.COLLECTING;
        grantCredits();
    }

    /** Preserve reservations and any frozen execution window; do not issue credits. */
    public synchronized void pause() {
        if (phase != Phase.COLLECTING && phase != Phase.STEPPING) {
            fail(ErrorCode.WRONG_PHASE, "only active rounds can be paused");
        }
        pausedFrom = phase;
        phase = Phase.PAUSED;
        record(EventType.PAUSED, "", 0, null, List.of());
    }

    public synchronized void resume() {
        requirePhase(Phase.PAUSED);
        phase = pausedFrom;
        pausedFrom = null;
        record(EventType.RESUMED, "", 0, null, List.of());
    }

    public synchronized Phase phase() { return phase; }
    public synchronized long roundId() { return roundId; }
    public synchronized long logicalTick() { return logicalTick; }
    public Config config() { return config; }
    public synchronized Map<String, Integer> credits() { return immutableMap(credits); }
    public synchronized Map<String, Integer> reservations() { return immutableMap(reservations); }
    public synchronized Map<String, Decision> decisions() { return immutableMap(decisions); }
    public synchronized List<AuditEvent> auditEvents() { return List.copyOf(audit); }
    public synchronized RoundSnapshot frozenSnapshot() { return frozenSnapshot; }

    /** SHA-256 commitment; publish before roster freeze and reveal the seed after competition. */
    public String seedCommitment() {
        return hash(ByteBuffer.allocate(Long.BYTES).putLong(config.committedSeed()).array());
    }

    public synchronized Checkpoint checkpoint() {
        return new Checkpoint(config, phase, pausedFrom, roundId, logicalTick,
                credits, reservations, decisions, frozenSnapshot, audit);
    }

    public static RoundCoordinator restore(Checkpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint");
        RoundCoordinator restored = new RoundCoordinator(checkpoint.config());
        restored.phase = checkpoint.phase();
        restored.pausedFrom = checkpoint.pausedFrom();
        restored.roundId = checkpoint.roundId();
        restored.logicalTick = checkpoint.logicalTick();
        restored.credits.putAll(checkpoint.credits());
        restored.reservations.putAll(checkpoint.reservations());
        restored.decisions.putAll(checkpoint.decisions());
        restored.frozenSnapshot = checkpoint.frozenSnapshot();
        restored.audit.addAll(checkpoint.auditEvents());
        restored.validateCheckpoint();
        return restored;
    }

    private void grantCredits() {
        for (Map.Entry<String, Integer> entry : credits.entrySet()) {
            int grant = entry.getValue() < config.creditCap() ? 1 : 0;
            entry.setValue(entry.getValue() + grant);
            record(EventType.CREDIT_GRANTED, entry.getKey(), grant, null, List.of());
        }
    }

    private RoundSnapshot buildSnapshot() {
        List<String> order = new ArrayList<>(credits.keySet());
        order.sort(Comparator.comparing(this::orderingKey).thenComparing(Comparator.naturalOrder()));
        List<RoundEntry> entries = order.stream().map(team -> {
            Decision decision = decisions.get(team);
            return new RoundEntry(team, decision.resolution(), decision.spentCredits(), credits.get(team));
        }).toList();
        return new RoundSnapshot(roundId, logicalTick, TICKS_PER_ROUND, entries);
    }

    private String orderingKey(String teamId) {
        byte[] id = teamId.getBytes(StandardCharsets.UTF_8);
        return hash(ByteBuffer.allocate(2 * Long.BYTES + id.length)
                .putLong(config.committedSeed()).putLong(roundId).put(id).array());
    }

    private void requireSubmission(String teamId, long submittedRound) {
        requirePhase(Phase.COLLECTING);
        requireRound(submittedRound);
        checkTeamId(teamId);
        if (!credits.containsKey(teamId)) fail(ErrorCode.UNKNOWN_TEAM, "team not registered");
        if (decisions.containsKey(teamId)) fail(ErrorCode.ALREADY_READY, "team already finished this round");
    }

    private void requireRound(long submittedRound) {
        if (submittedRound != roundId) fail(ErrorCode.STALE_ROUND, "round identifier does not match");
    }

    private void requirePhase(Phase expected) {
        if (phase != expected) fail(ErrorCode.WRONG_PHASE, "expected " + expected + ", got " + phase);
    }

    private void record(EventType type, String team, int amount, Resolution resolution, List<String> order) {
        audit.add(new AuditEvent(audit.size() + 1L, type, roundId, logicalTick, team, amount, resolution, order));
    }

    private void validateCheckpoint() {
        if (phase == null) invalidCheckpoint("missing phase");
        if ((phase == Phase.PAUSED) != (pausedFrom != null)) invalidCheckpoint("invalid paused origin");
        if (pausedFrom != null && pausedFrom != Phase.COLLECTING && pausedFrom != Phase.STEPPING) {
            invalidCheckpoint("invalid paused origin");
        }
        Phase effective = phase == Phase.PAUSED ? pausedFrom : phase;
        for (Map.Entry<String, Integer> entry : credits.entrySet()) {
            checkTeamId(entry.getKey());
            if (entry.getValue() < 0 || entry.getValue() > config.creditCap()) invalidCheckpoint("invalid balance");
        }
        if (effective == Phase.LOBBY) {
            if (roundId != 0 || logicalTick != 0 || !reservations.isEmpty() || !decisions.isEmpty()
                    || frozenSnapshot != null || credits.values().stream().anyMatch(value -> value != 0)) {
                invalidCheckpoint("invalid lobby state");
            }
        } else {
            if (credits.isEmpty() || roundId < 1 || logicalTick < 0 || logicalTick % TICKS_PER_ROUND != 0
                    || logicalTick / TICKS_PER_ROUND != roundId - 1) invalidCheckpoint("invalid round position");
            for (Map.Entry<String, Integer> entry : reservations.entrySet()) {
                if (!credits.containsKey(entry.getKey()) || entry.getValue() < 0
                        || entry.getValue() > config.creditCap()
                        || entry.getValue() > config.creditCap() - credits.get(entry.getKey())) {
                    invalidCheckpoint("invalid reservation");
                }
            }
            for (Map.Entry<String, Decision> entry : decisions.entrySet()) {
                if (!Objects.equals(reservations.get(entry.getKey()), entry.getValue().spentCredits())) {
                    invalidCheckpoint("decision without matching reservation");
                }
            }
            if (effective == Phase.STEPPING) {
                if (decisions.size() != credits.size() || !buildSnapshot().equals(frozenSnapshot)) {
                    invalidCheckpoint("invalid frozen round");
                }
            } else if (frozenSnapshot != null) invalidCheckpoint("unexpected frozen round");
        }
        for (int i = 0; i < audit.size(); i++) {
            if (audit.get(i).sequence() != i + 1L) invalidCheckpoint("non-contiguous audit sequence");
        }
    }

    private static String hash(byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("SHA-256 unavailable", impossible);
        }
    }

    private static void checkTeamId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_.-]{1,64}")) {
            fail(ErrorCode.INVALID_ARGUMENT, "team ID must contain 1-64 ASCII letters, digits, _, . or -");
        }
    }

    private static <K, V> Map<K, V> immutableMap(Map<K, V> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    private static void invalidCheckpoint(String message) { fail(ErrorCode.INVALID_CHECKPOINT, message); }
    private static void fail(ErrorCode code, String message) { throw new RuleViolation(code, message); }
}
