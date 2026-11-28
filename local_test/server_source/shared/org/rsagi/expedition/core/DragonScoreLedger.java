package org.rsagi.expedition.core;

import java.util.*;

/** Fixed-value terminal contribution; the adapter must supply actual ordered health observations. */
public final class DragonScoreLedger {
    private final double initialHealth;
    private double lowestHealth;
    private final Set<String> teams;
    private final Set<String> initialCrystals;
    private final Set<String> destroyedCrystals = new HashSet<>();
    private final Set<String> healthEvents = new HashSet<>();
    private final Map<String, Double> damage = new TreeMap<>();
    private final Map<String, Integer> crystals = new TreeMap<>();

    public DragonScoreLedger(double initialHealth, Set<String> teams, Set<String> initialCrystals) {
        if (!Double.isFinite(initialHealth) || initialHealth <= 0 || teams.isEmpty()) throw new IllegalArgumentException("Invalid initial state");
        this.initialHealth = initialHealth; this.lowestHealth = initialHealth;
        this.teams = Set.copyOf(teams); this.initialCrystals = Set.copyOf(initialCrystals);
        for (String t : teams) { damage.put(t, 0.0); crystals.put(t, 0); }
    }
    /** A trusted adapter provides actual post-event health; null team means environment/unattributed. */
    public synchronized void observeHealth(String eventId, String team, double actualHealth) {
        checkTeam(team);
        if (eventId == null || eventId.isBlank() || !Double.isFinite(actualHealth) || actualHealth < 0 || actualHealth > initialHealth) throw new IllegalArgumentException("Invalid health observation");
        if (!healthEvents.add(eventId)) throw new IllegalStateException("DUPLICATE_EVENT");
        double newLow = Math.min(lowestHealth, actualHealth);
        if (team != null) damage.put(team, damage.get(team) + lowestHealth - newLow);
        lowestHealth = newLow;
    }
    public synchronized void destroyCrystal(String crystalId, String team) {
        checkTeam(team);
        if (!initialCrystals.contains(crystalId)) throw new IllegalArgumentException("Not an initial crystal");
        if (!destroyedCrystals.add(crystalId)) throw new IllegalStateException("CRYSTAL_ALREADY_COUNTED");
        if (team != null) crystals.put(team, crystals.get(team) + 1);
    }
    public synchronized double score(String team) {
        if (!teams.contains(team)) throw new IllegalArgumentException("Unknown team");
        double crystalScore = initialCrystals.isEmpty() ? 0 : 20.0 * crystals.get(team) / initialCrystals.size();
        return 60.0 * damage.get(team) / initialHealth + crystalScore;
    }
    public synchronized boolean dragonDefeated() { return lowestHealth == 0; }
    public synchronized Map<String,Object> snapshot() {
        Map<String,Object> result=new TreeMap<>();
        for(String t:teams)result.put(t,Map.of("healthContribution",damage.get(t),"initialCrystals",crystals.get(t),"gameScore",score(t)));
        return Map.of("teams",result,"initialHealth",initialHealth,"lowestHealth",lowestHealth,
                "initialCrystalCount",initialCrystals.size(),"dragonDefeated",dragonDefeated());
    }
    private void checkTeam(String team) { if (team != null && !teams.contains(team)) throw new IllegalArgumentException("Unknown immutable team identity"); }
}
