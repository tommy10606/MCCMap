package org.dynmap;

import java.util.*;

/** Select active views and identify disabled tile layouts for maintenance. */
final class MapViewSettings {
    private static final Set<String> SHADERS = Set.of("cave", "lit-cave", "cave-noplants", "stdtexture-cave");

    record Selection(ConfigurationNode active, List<Map<String,Object>> disabled,
                     List<String> retiredNames, List<String> retiredPrefixes) {}

    static Selection select(ConfigurationNode config) {
        var active = new ArrayList<Map<String,Object>>();
        var disabled = new ArrayList<Map<String,Object>>();
        var names = new LinkedHashSet<>(config.getStrings("disabled-view-names", config.getStrings("retired-cave-map-names", List.of("cave"))));
        var prefixes = new LinkedHashSet<>(config.getStrings("disabled-view-prefixes", config.getStrings("retired-cave-prefixes", List.of("ct"))));
        var definitions = new ArrayList<>(config.getNodes("maps"));
        // Older releases removed the entire cave definition, including from saved worlds.
        if (definitions.stream().noneMatch(view -> "cave".equals(view.getString("name")))) {
            definitions.add(new ConfigurationNode(new LinkedHashMap<>(Map.of(
                "name", "cave", "title", "Cave", "class", "org.dynmap.hdmap.HDMap", "prefix", "ct",
                "shader", "cave", "lighting", "default", "perspective", "iso_SE_60_lowres"))));
        }
        var overrides = config.getNode("view-enabled");
        for (var view : definitions) {
            String name = view.getString("name", "");
            String shader = view.getString("shader", "").toLowerCase(Locale.ROOT);
            boolean dimensionSurface = ("nether".equals(name) || "the_end".equals(name))
                && "Surface".equalsIgnoreCase(view.getString("title", ""));
            boolean optional = "surface".equalsIgnoreCase(name) || "cave".equalsIgnoreCase(name)
                || dimensionSurface || SHADERS.contains(shader);
            Object override = overrides == null ? null : overrides.get(name);
            // Only a boolean can authorize cleanup. Preserve data on malformed input.
            boolean enabled = override == null ? !optional : !Boolean.FALSE.equals(override);
            if (enabled) {
                active.add(view.entries);
            } else {
                disabled.add(view.entries);
                names.add(name);
                String prefix = view.getString("prefix", name);
                if (prefix.matches("[A-Za-z0-9_-]{1,128}")) prefixes.add(prefix);
                for (var source : view.getNodes("raster-preview-sources")) {
                    String preview = source.getString("prefix", "");
                    if (preview.matches("[A-Za-z0-9_-]{1,128}")) prefixes.add(preview);
                }
            }
        }
        for (var map : active) {
            names.remove(map.get("name"));
            String base = String.valueOf(map.getOrDefault("prefix", map.get("name")));
            prefixes.removeIf(prefix -> prefix.equals(base) || prefix.matches(java.util.regex.Pattern.quote(base) + "_r[0-9a-f]{16}"));
        }
        var selected = new ConfigurationNode();
        selected.put("maps", active);
        return new Selection(selected, disabled, List.copyOf(names), List.copyOf(prefixes));
    }

    /** Accept only removal of recorded disabled views; every surviving prefix/height must match. */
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
