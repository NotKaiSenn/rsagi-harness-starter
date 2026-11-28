package org.rsagi.server.flagship;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** The organizer's existing Paper manifest, shared by native rules and geometry. */
public record FlagshipManifest(String minecraft, long seed, int border, List<Gate> gates,
        List<Camp> camps, List<String> initialCrystals, Point fortress, boolean fullPregenComplete) {
    public record Point(int x, int y, int z) {}

    public record Box(int x1, int y1, int z1, int x2, int y2, int z2) {
        public boolean contains(int x, int y, int z) {
            return x >= x1 && x <= x2 && y >= y1 && y <= y2 && z >= z1 && z <= z2;
        }

        public long volume() {
            return ((long) x2 - x1 + 1) * ((long) y2 - y1 + 1) * ((long) z2 - z1 + 1);
        }

        public void validate() {
            require(x1 <= x2 && y1 <= y2 && z1 <= z2, "Inverted bounds");
        }
    }

    public record Gate(String id, Point center, List<Point> frames, List<Box> corridors) {
        public Gate {
            frames = frames == null ? null : List.copyOf(frames);
            corridors = corridors == null ? null : List.copyOf(corridors);
        }
    }
    public record Camp(String id, Point spawn, Box bounds, int nearestGateDistance, int woodNearby) {}

    public FlagshipManifest {
        gates = gates == null ? null : List.copyOf(gates);
        camps = camps == null ? null : List.copyOf(camps);
        initialCrystals = initialCrystals == null ? null : List.copyOf(initialCrystals);
    }

    /** Checks bounded, non-overlapping geometry before any world reads or chunk requests. */
    public void validateGeometry() {
        require("26.3".equals(minecraft), "Manifest Minecraft version must be 26.3");
        require(border >= 512 && border <= 8192, "Manifest border must be within 512..8192");
        require(gates != null && gates.size() == 1, "Expected exactly one gate");
        require(camps != null && camps.size() >= 2 && camps.size() <= 16, "Expected 2..16 camps");
        require(fortress != null && Math.abs((long) fortress.x()) < 768
                && Math.abs((long) fortress.z()) < 768, "Fortress is outside the Nether border");
        Set<String> ids = new HashSet<>();
        Set<Point> centers = new HashSet<>();
        for (Gate gate : gates) {
            require(gate != null && gate.id() != null && ids.add(gate.id()), "Duplicate or missing gate id");
            Point center = Objects.requireNonNull(gate.center(), "Missing portal center");
            require(centers.add(center), "Duplicate gate center");
            require(Math.abs((long) center.x()) <= border / 2 - 80
                    && Math.abs((long) center.z()) <= border / 2 - 80, "Portal too near world border");
            require(gate.frames() != null && gate.frames().size() == 12, "Expected 12 portal frames");
            Set<Point> expected = new HashSet<>();
            for (int offset = -1; offset <= 1; offset++) {
                expected.add(new Point(center.x() + offset, center.y(), center.z() - 2));
                expected.add(new Point(center.x() + offset, center.y(), center.z() + 2));
                expected.add(new Point(center.x() - 2, center.y(), center.z() + offset));
                expected.add(new Point(center.x() + 2, center.y(), center.z() + offset));
            }
            require(expected.equals(new HashSet<>(gate.frames())), "Frames do not form a complete portal ring");
            require(gate.corridors() != null && gate.corridors().size() == 2, "Expected two portal corridors");
            boolean eastWest = false;
            boolean northSouth = false;
            for (Box corridor : gate.corridors()) {
                corridor.validate();
                require(corridor.y1() == center.y() + 1 && corridor.y2() == center.y() + 3
                        && corridor.volume() <= 2048, "Invalid portal corridor height or size");
                require(corridor.x1() >= center.x() - 32 && corridor.x2() <= center.x() + 32
                        && corridor.z1() >= center.z() - 32 && corridor.z2() <= center.z() + 32,
                        "Portal corridor is too far from its ring");
                eastWest |= corridor.z1() == center.z() - 1 && corridor.z2() == center.z() + 1
                        && corridor.x1() <= center.x() - 3 && corridor.x2() >= center.x() + 3;
                northSouth |= corridor.x1() == center.x() - 1 && corridor.x2() == center.x() + 1
                        && corridor.z1() <= center.z() - 3 && corridor.z2() >= center.z() + 3;
            }
            require(eastWest && northSouth, "Portal corridors must provide both crossing approaches");
        }
        ids.clear();
        for (Camp camp : camps) {
            require(camp != null && camp.id() != null && ids.add(camp.id()), "Duplicate or missing camp id");
            Point spawn = Objects.requireNonNull(camp.spawn(), "Missing camp spawn");
            Box bounds = Objects.requireNonNull(camp.bounds(), "Missing camp bounds");
            bounds.validate();
            require(bounds.x1() == spawn.x() - 12 && bounds.x2() == spawn.x() + 12
                    && bounds.z1() == spawn.z() - 12 && bounds.z2() == spawn.z() + 12
                    && bounds.contains(spawn.x(), spawn.y(), spawn.z()), "Invalid camp protection bounds");
            require(Math.abs((long) spawn.x()) + 12 < border / 2
                    && Math.abs((long) spawn.z()) + 12 < border / 2, "Camp outside world border");
            int nearest = (int) gates.stream().mapToDouble(g -> distance(spawn, g.center())).min().orElseThrow();
            require(nearest == camp.nearestGateDistance() && Math.abs(nearest - 500) <= 23,
                    "Camp must be approximately 500 blocks from its nearest gate");
            require(camp.woodNearby() >= 6, "Camp has insufficient recorded nearby wood");
            for (Camp other : camps) {
                if (other != camp) require(distance(spawn, other.spawn()) >= 64, "Camps are too close");
            }
        }
        require(initialCrystals != null && initialCrystals.size() == 10
                && new HashSet<>(initialCrystals).size() == 10, "Expected ten distinct initial crystals");
        for (String crystal : initialCrystals) UUID.fromString(crystal);
    }

    public boolean corridor(int x, int y, int z) {
        return gates.stream().flatMap(g -> g.corridors().stream()).anyMatch(b -> b.contains(x, y, z));
    }

    public boolean portal(int x, int y, int z) {
        for (Gate gate : gates) {
            Point center = gate.center();
            if (Math.abs((long) x - center.x()) <= 2 && Math.abs((long) z - center.z()) <= 2
                    && y >= center.y() - 1 && y <= center.y()) return true;
            for (Box box : gate.corridors()) {
                if (box.contains(x, y, z) || box.contains(x, y + 1, z)) return true;
            }
        }
        return false;
    }

    public boolean otherCamp(Map<String, Integer> slots, String actor, int x, int y, int z) {
        for (var entry : slots.entrySet()) {
            int slot = entry.getValue();
            if (!entry.getKey().equals(actor) && slot >= 0 && slot < camps.size()
                    && camps.get(slot).bounds().contains(x, y, z)) return true;
        }
        return false;
    }

    private static double distance(Point first, Point second) {
        return Math.hypot((double) first.x() - second.x(), (double) first.z() - second.z());
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
