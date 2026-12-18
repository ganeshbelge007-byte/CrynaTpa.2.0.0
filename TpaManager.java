package com.crynatpa;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;

import static com.crynatpa.Messages.ph;

/** Main-thread-only request manager. Async teleport completion is marshalled back to the server thread. */
public final class TpaManager implements Listener {
    private static final class Request {
        final UUID sender;
        final UUID target;
        final boolean here;
        BukkitTask expiry;
        Request(UUID sender, UUID target, boolean here) {
            this.sender = sender; this.target = target; this.here = here;
        }
        void cancelExpiry() { if (expiry != null) expiry.cancel(); }
    }

    private final CrynaTpa plugin;
    // target UUID -> (sender UUID -> request), allowing multiple incoming requests.
    private final Map<UUID, Map<UUID, Request>> requests = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Set<UUID> disabled = new HashSet<>();
    private final Map<UUID, BukkitTask> warmups = new HashMap<>();
    private final File preferencesFile;

    TpaManager(CrynaTpa plugin) {
        this.plugin = plugin;
        this.preferencesFile = new File(plugin.getDataFolder(), "preferences.yml");
        loadPreferences();
    }

    private void loadPreferences() {
        if (!preferencesFile.exists()) return;
        YamlConfiguration data = YamlConfiguration.loadConfiguration(preferencesFile);
        for (String value : data.getStringList("requests-disabled")) {
            try { disabled.add(UUID.fromString(value)); }
            catch (IllegalArgumentException ignored) { plugin.getLogger().warning("Ignoring invalid UUID in preferences.yml: " + value); }
        }
    }

    private void savePreferences() {
        YamlConfiguration data = new YamlConfiguration();
        data.set("requests-disabled", disabled.stream().map(UUID::toString).toList());
        try { data.save(preferencesFile); }
        catch (IOException ex) { plugin.getLogger().severe("Could not save preferences.yml: " + ex.getMessage()); }
    }

    private Messages msg() { return plugin.messages(); }

    public void sendRequest(Player sender, Player target, boolean here) {
        UUID senderId = sender.getUniqueId(), targetId = target.getUniqueId();
        if (senderId.equals(targetId)) { msg().send(sender, "cannot-self"); return; }
        if (disabled.contains(targetId) && !sender.hasPermission("crynatpa.admin")) {
            msg().send(sender, "requests-disabled", ph("player", target.getName())); return;
        }
        if (!plugin.getConfig().getBoolean("allow-cross-world", true) && !sender.getWorld().equals(target.getWorld())) {
            msg().send(sender, "cross-world-disabled"); return;
        }

        int timeout = Math.max(1, plugin.getConfig().getInt("request-timeout", 60));
        int cooldown = Math.max(0, plugin.getConfig().getInt("cooldown", 10));
        if (cooldown > 0 && !sender.hasPermission("crynatpa.bypass.cooldown")) {
            long now = System.currentTimeMillis();
            long until = cooldowns.getOrDefault(senderId, 0L);
            if (until > now) {
                msg().send(sender, "cooldown", ph("seconds", String.valueOf((until - now + 999) / 1000)));
                return;
            }
        }

        Map<UUID, Request> incoming = requests.computeIfAbsent(targetId, k -> new HashMap<>());
        Request previous = incoming.remove(senderId);
        if (previous != null) previous.cancelExpiry();
        Request request = new Request(senderId, targetId, here);
        request.expiry = Bukkit.getScheduler().runTaskLater(plugin, () -> expire(request), timeout * 20L);
        incoming.put(senderId, request);
        if (cooldown > 0 && !sender.hasPermission("crynatpa.bypass.cooldown"))
            cooldowns.put(senderId, System.currentTimeMillis() + cooldown * 1000L);

        msg().send(sender, "request-sent", ph("player", target.getName()), ph("seconds", String.valueOf(timeout)));
        msg().send(target, here ? "request-received-here" : "request-received", ph("player", sender.getName()));
        if (plugin.getConfig().getBoolean("sounds", true))
            target.playSound(target.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
    }

    private void remove(Request request) {
        Map<UUID, Request> incoming = requests.get(request.target);
        if (incoming == null) return;
        incoming.remove(request.sender, request);
        if (incoming.isEmpty()) requests.remove(request.target);
        request.cancelExpiry();
    }

    private void expire(Request request) {
        Map<UUID, Request> incoming = requests.get(request.target);
        if (incoming == null || incoming.get(request.sender) != request) return;
        remove(request);
        Player sender = Bukkit.getPlayer(request.sender), target = Bukkit.getPlayer(request.target);
        if (sender != null) msg().send(sender, "request-expired", ph("player", target != null ? target.getName() : "?"));
        if (target != null) msg().send(target, "request-expired-target", ph("player", sender != null ? sender.getName() : "?"));
    }

    private Request findPending(Player target, String senderName) {
        Map<UUID, Request> incoming = requests.get(target.getUniqueId());
        if (incoming == null || incoming.isEmpty()) return null;
        if (senderName != null) {
            for (Request r : incoming.values()) {
                Player sender = Bukkit.getPlayer(r.sender);
                if (sender != null && sender.getName().equalsIgnoreCase(senderName)) return r;
            }
            return null;
        }
        // Default accept/deny: most recently added request.
        Request latest = null;
        for (Request r : incoming.values()) latest = r;
        return latest;
    }

    public void accept(Player target, String senderName) {
        Request request = findPending(target, senderName);
        if (request == null) { msg().send(target, "no-request"); return; }
        Player sender = Bukkit.getPlayer(request.sender);
        remove(request);
        if (sender == null) { msg().send(target, "player-not-found"); return; }
        Player mover = request.here ? target : sender;
        Player destination = request.here ? sender : target;
        if (!plugin.getConfig().getBoolean("allow-cross-world", true) && !mover.getWorld().equals(destination.getWorld())) {
            msg().send(target, "cross-world-disabled"); msg().send(sender, "cross-world-disabled"); return;
        }
        msg().send(target, "request-accepted", ph("player", sender.getName()));
        msg().send(sender, "request-accepted-sender", ph("player", target.getName()));
        startTeleport(mover, destination);
    }

    public void deny(Player target, String senderName) {
        Request request = findPending(target, senderName);
        if (request == null) { msg().send(target, "no-request"); return; }
        Player sender = Bukkit.getPlayer(request.sender);
        remove(request);
        msg().send(target, "request-denied", ph("player", sender != null ? sender.getName() : "?"));
        if (sender != null) msg().send(sender, "request-denied-sender", ph("player", target.getName()));
    }

    public void cancel(Player sender) {
        UUID id = sender.getUniqueId();
        List<Request> outgoing = new ArrayList<>();
        for (Map<UUID, Request> incoming : requests.values()) {
            Request r = incoming.get(id);
            if (r != null) outgoing.add(r);
        }
        outgoing.forEach(this::remove);
        msg().send(sender, outgoing.isEmpty() ? "no-outgoing" : "request-cancelled");
    }

    public void toggle(Player player) {
        UUID id = player.getUniqueId();
        if (disabled.remove(id)) msg().send(player, "toggle-on");
        else { disabled.add(id); msg().send(player, "toggle-off"); }
        savePreferences();
    }

    private void startTeleport(Player mover, Player destination) {
        UUID id = mover.getUniqueId();
        BukkitTask old = warmups.remove(id);
        if (old != null) old.cancel();
        int delay = Math.max(0, plugin.getConfig().getInt("teleport-delay", 3));
        if (delay == 0 || mover.hasPermission("crynatpa.bypass.delay")) { doTeleport(mover, destination); return; }
        msg().send(mover, "teleporting-in", ph("seconds", String.valueOf(delay)));
        warmups.put(id, Bukkit.getScheduler().runTaskLater(plugin, () -> {
            warmups.remove(id);
            doTeleport(mover, destination);
        }, delay * 20L));
    }

    private void doTeleport(Player mover, Player destination) {
        if (!mover.isOnline()) return;
        if (!destination.isOnline()) { msg().send(mover, "player-not-found"); return; }
        Location destinationLocation = destination.getLocation().clone();
        mover.teleportAsync(destinationLocation).whenComplete((success, error) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!mover.isOnline()) return;
                if (error != null || !Boolean.TRUE.equals(success)) { msg().send(mover, "teleport-failed"); return; }
                msg().send(mover, "teleported");
                if (plugin.getConfig().getBoolean("sounds", true))
                    mover.playSound(mover.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
            });
        });
    }

    private void cancelWarmup(UUID id) {
        BukkitTask task = warmups.remove(id);
        if (task == null) return;
        task.cancel();
        Player player = Bukkit.getPlayer(id);
        if (player != null) msg().send(player, "teleport-cancelled");
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (plugin.getConfig().getBoolean("cancel-on-move", true) && event.hasChangedBlock())
            cancelWarmup(event.getPlayer().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (plugin.getConfig().getBoolean("cancel-on-damage", true) && event.getEntity() instanceof Player player)
            cancelWarmup(player.getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        cancelWarmup(id);
        cooldowns.remove(id);
        List<Request> toRemove = new ArrayList<>();
        for (Map<UUID, Request> incoming : requests.values()) {
            for (Request r : incoming.values()) if (r.sender.equals(id) || r.target.equals(id)) toRemove.add(r);
        }
        toRemove.forEach(this::remove);
    }

    public String pendingSenderName(Player target) {
        Request request = findPending(target, null);
        if (request == null) return null;
        Player sender = Bukkit.getPlayer(request.sender);
        return sender != null ? sender.getName() : null;
    }

    public List<String> pendingSenderNames(Player target) {
        Map<UUID, Request> incoming = requests.get(target.getUniqueId());
        if (incoming == null) return List.of();
        List<String> names = new ArrayList<>();
        for (Request request : incoming.values()) {
            Player sender = Bukkit.getPlayer(request.sender);
            if (sender != null) names.add(sender.getName());
        }
        return names;
    }

    public void shutdown() {
        for (Map<UUID, Request> incoming : requests.values()) for (Request r : incoming.values()) r.cancelExpiry();
        for (BukkitTask task : warmups.values()) task.cancel();
        requests.clear(); warmups.clear(); cooldowns.clear();
    }
}
