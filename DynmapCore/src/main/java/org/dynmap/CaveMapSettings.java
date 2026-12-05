package org.dynmap;

import java.util.*;

/** Retire cave views without changing the geometry or pixels of surviving maps. */
final class CaveMapSettings {
    private static final Set<String> SHADERS = Set.of("cave", "lit-cave", "cave-noplants", "stdtexture-cave");

    static boolean remove(ConfigurationNode world) {
        var maps = world.getMapList("maps");
        if (maps == null) return false;
        var retired = new LinkedHashSet<>(world.getStrings("retired-cave-map-names", List.of()));
        var prefixes = new LinkedHashSet<>(world.getStrings("retired-cave-prefixes", List.of("ct")));
        var kept = new ArrayList<Map<String,Object>>();
        for (var map : maps) {
            String name = String.valueOf(map.getOrDefault("name", ""));
            String shader = String.valueOf(map.getOrDefault("shader", ""));
            if (name.equalsIgnoreCase("cave") || SHADERS.contains(shader.toLowerCase(Locale.ROOT))) {
                if (!name.isEmpty()) retired.add(name);
                String prefix=String.valueOf(map.getOrDefault("prefix",name));
                if(prefix.matches("[A-Za-z0-9_-]{1,128}"))prefixes.add(prefix.replaceFirst("_r[0-9a-f]{16}$",""));
            } else kept.add(map);
        }
        if (kept.size() == maps.size()) return false;
        world.put("maps", kept);
        world.put("retired-cave-prefixes", new ArrayList<>(prefixes));
        world.put("retired-cave-map-names", new ArrayList<>(retired));
        return true;
    }

    /** Accept only removal of recorded cave views; every surviving prefix/height must match. */
    static boolean compatibleLayout(String saved, DynmapWorld world, Collection<String> retiredNames) {
        if (saved == null) return false;
        int end = saved.lastIndexOf("]:");
        if (!saved.startsWith("[") || end < 1) return false;
        String height = ":" + world.minY + ":" + world.worldheight;
        if (!saved.substring(end + 1).equals(height)) return false;
        var names = new HashSet<>(retiredNames); names.add("cave");
        // A name currently in use must never be removed from the layout comparison.
        for (var map : world.maps) names.remove(map.getName());
        var entries = saved.substring(1, end).isEmpty() ? List.<String>of()
            : Arrays.asList(saved.substring(1, end).split(", ", -1));
        var kept = entries.stream().filter(entry -> names.stream().noneMatch(name -> entry.startsWith(name + ":"))).toList();
        return kept.size() < entries.size() && (kept.toString() + height).equals(ProgressCheckpoint.layout(world));
    }
}
