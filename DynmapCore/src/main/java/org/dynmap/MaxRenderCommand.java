package org.dynmap;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import org.dynmap.common.DynmapCommandSender;

/** A confirmation belongs to one sender and one snapshot of eligible worlds. */
final class MaxRenderCommand {
    private record Target(List<String> views, String layout, boolean busy) {}
    private record Preview(Map<String, Target> targets, long created) {}
    private final Map<Object, Preview> pending = new HashMap<>();

    synchronized void abort(Object key) {
        pending.remove(key);
    }

    static Object identity(DynmapCommandSender sender) {
        Object key = sender.confirmationIdentity();
        return key == null ? sender : key;
    }

    synchronized void execute(MapManager manager, DynmapCommandSender sender, String[] args, long now) {
        pending.values().removeIf(plan -> now - plan.created() >= TimeUnit.SECONDS.toNanos(60));
        Object key = identity(sender);
        if (args.length == 2 && args[1].equalsIgnoreCase("cancel")) {
            pending.remove(key);
            sender.sendMessage("Max render confirmation cleared.");
            return;
        }
        boolean confirm = args.length == 2 && args[1].equalsIgnoreCase("confirm");
        if (args.length != 1 && !confirm) {
            sender.sendMessage("Usage: /mccmap maxrender [confirm|cancel]");
            return;
        }
        Preview previous = pending.remove(key);
        if (confirm && previous == null) {
            sender.sendMessage("No pending confirmation. Run /mccmap maxrender to review the views first.");
            return;
        }
        var targets = new TreeMap<String, Target>();
        for (var world : manager.getWorlds()) {
            if (!world.isEnabled() || !world.isLoaded()) continue;
            var views = world.maps.stream().filter(map -> !map.isReadOnly()).map(MapType::getName).toList();
            if (!views.isEmpty()) {
                targets.put(world.getName(), new Target(views, ProgressCheckpoint.layout(world),
                    manager.isRenderJobActive(world.getName())));
            }
        }
        if (confirm && previous.targets().equals(targets)) {
            for (var entry : targets.entrySet()) {
                if (!entry.getValue().busy()) manager.queueMaxRender(entry.getKey(), sender);
            }
            return;
        }
        if (confirm) sender.sendMessage("Render targets changed. Review the updated list and confirm again.");
        int count = 0;
        for (var entry : targets.entrySet()) {
            Target target = entry.getValue();
            sender.sendMessage(entry.getKey() + ": " + String.join(", ", target.views())
                + (target.busy() ? " (skipped, render already active)" : ""));
            if (!target.busy()) count += target.views().size();
        }
        if (count == 0) {
            sender.sendMessage("No eligible views are available to render.");
            return;
        }
        pending.put(key, new Preview(targets, now));
        sender.sendMessage("Full render of " + count + " views, one world at a time. Run /mccmap maxrender confirm next within 60 seconds. Chat or any other command cancels this request.");
    }
}
