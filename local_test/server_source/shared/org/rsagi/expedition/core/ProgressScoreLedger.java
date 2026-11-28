package org.rsagi.expedition.core;

import java.util.*;

/** Organizer-side, monotonic evidence. No prescribed action order or item provenance. */
public final class ProgressScoreLedger {
    private static final Map<String,Integer> VALUES = Map.of(
        "basic_materials",5,"metal_equipment",5,"nether",8,"blaze_material",7,
        "ender_pearl",5,"ender_eye",5,"portal_room",5,"end",5);
    private final Map<String,Set<String>> evidence = new TreeMap<>();
    public ProgressScoreLedger(Set<String> teams) {
        if (teams.isEmpty()) throw new IllegalArgumentException("No teams");
        for (String team : teams) evidence.put(team,new TreeSet<>());
    }
    public List<String> observe(String team, Collection<String> inventory, boolean nether, boolean portalRoom, boolean end) {
        Set<String> marks=evidence.get(team);
        if(marks==null)throw new IllegalArgumentException("Unknown team");
        Objects.requireNonNull(inventory);
        Set<String> observed=new TreeSet<>();
        for(String id:inventory) {
            if(id==null || !id.startsWith("minecraft:"))continue;
            String item=id.substring(10);
            if(item.endsWith("_log")||item.endsWith("_wood")||item.endsWith("_stem")||item.endsWith("_hyphae")||item.endsWith("_planks")||item.equals("crafting_table")||item.matches("(wooden|stone|iron|golden|diamond|netherite)_(pickaxe|axe|shovel|hoe|sword)")) observed.add("basic_materials");
            if(item.equals("iron_ingot")||item.equals("raw_iron")||item.equals("iron_block")||item.equals("bucket")||item.equals("water_bucket")||item.equals("lava_bucket")||item.equals("flint_and_steel")||item.matches("(iron|diamond|netherite)_(pickaxe|axe|shovel|hoe|sword|helmet|chestplate|leggings|boots)")) observed.add("metal_equipment");
            if(item.equals("blaze_rod")||item.equals("blaze_powder"))observed.add("blaze_material");
            if(item.equals("ender_pearl"))observed.add("ender_pearl");
            if(item.equals("ender_eye"))observed.add("ender_eye");
        }
        if(nether)observed.add("nether");
        if(portalRoom)observed.add("portal_room");
        if(end)observed.add("end");
        List<String> added=new ArrayList<>();
        for(String key:observed)if(marks.add(key))added.add(key);
        return added;
    }
    public Map<String,Object> breakdown(String team) {
        Set<String> marks=evidence.get(team);
        if(marks==null)throw new IllegalArgumentException("Unknown team");
        int observed=marks.stream().mapToInt(VALUES::get).sum();
        int floor=marks.contains("end")?45:marks.contains("portal_room")?40:0;
        int score=Math.max(observed,floor);
        return Map.of("score",score,"observed_score",observed,"route_floor_bonus",score-observed,"milestones",List.copyOf(marks));
    }
}
