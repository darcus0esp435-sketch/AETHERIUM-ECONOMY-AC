package com.aetherium.economy.paper;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.auction.AuctionService;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paper-authoritative bridge for the Fabric auction house.
 * Inventory access and item delivery always happen on Bukkit's main thread; SQLite work is asynchronous.
 */
public final class AuctionNetworkBridge implements PluginMessageListener {
    public static final int PROTOCOL = 1;
    private static final int MAX_PACKET = 16 * 1024;
    private static final int PAGE_SIZE = 20;
    private static final String PREFIX = "aetherium:auction_";

    private final AetheriumEconomyPlugin plugin;
    private final AuctionService auctions;
    private final CoinItems coinItems;
    private final long maxHours;
    private final Map<UUID, Long> lastMutation = new ConcurrentHashMap<>();
    private final String[] incoming = {
            PREFIX + "browse_request", PREFIX + "detail_request", PREFIX + "create_request",
            PREFIX + "bid_request", PREFIX + "mine_request", PREFIX + "cancel_request",
            PREFIX + "claim_request"
    };

    public AuctionNetworkBridge(AetheriumEconomyPlugin plugin, AuctionService auctions, CoinItems coinItems, long maxHours) {
        this.plugin = plugin;
        this.auctions = auctions;
        this.coinItems = coinItems;
        this.maxHours = Math.max(1, maxHours);
    }

    public void register() {
        for (String channel : incoming) Bukkit.getMessenger().registerIncomingPluginChannel(plugin, channel, this);
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, PREFIX + "snapshot");
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, PREFIX + "detail");
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, PREFIX + "claimables");
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, PREFIX + "result");
    }

    public void unregister() {
        for (String channel : incoming) Bukkit.getMessenger().unregisterIncomingPluginChannel(plugin, channel, this);
        Bukkit.getMessenger().unregisterOutgoingPluginChannel(plugin);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (player == null || !player.isOnline() || message == null || message.length < 1 || message.length > MAX_PACKET) return;
        if (!player.hasPermission("aetherium.economy.auction")) {
            result(player, "permission", false, "No tienes permiso para usar las subastas.", 0, 0);
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            if (in.readUnsignedByte() != PROTOCOL) {
                result(player, "protocol", false, "Versión de protocolo de subastas incompatible.", 0, 0);
                return;
            }
            int expected = switch (channel) {
                case PREFIX + "browse_request", PREFIX + "mine_request" -> 4;
                case PREFIX + "detail_request", PREFIX + "cancel_request", PREFIX + "claim_request" -> 8;
                case PREFIX + "create_request", PREFIX + "bid_request" -> 16;
                default -> -1;
            };
            if (expected < 0) return;
            if (in.available() != expected) {
                result(player, "protocol", false, "Longitud de solicitud inválida.", 0, 0);
                return;
            }
            switch (channel) {
                case PREFIX + "browse_request" -> browse(player, in, false);
                case PREFIX + "mine_request" -> browse(player, in, true);
                case PREFIX + "detail_request" -> detail(player, in);
                case PREFIX + "create_request" -> create(player, in);
                case PREFIX + "bid_request" -> bid(player, in);
                case PREFIX + "cancel_request" -> cancel(player, in);
                case PREFIX + "claim_request" -> claim(player, in);
                default -> { return; }
            }
        } catch (IOException | RuntimeException ex) {
            result(player, "protocol", false, "Solicitud de subasta inválida.", 0, 0);
        }
    }

    private void browse(Player player, DataInputStream in, boolean mine) throws IOException {
        int page = in.readInt();
        if (page < 0 || page > 10_000) { result(player, "browse", false, "Página inválida.", 0, 0); return; }
        UUID actor = player.getUniqueId();
        async(() -> {
            try {
                List<AuctionService.Auction> all = mine ? auctions.mine(actor) : auctions.browse(PAGE_SIZE, page * PAGE_SIZE);
                List<AuctionService.Auction> selected = mine
                        ? all.stream().skip((long) page * PAGE_SIZE).limit(PAGE_SIZE).toList() : all;
                List<AuctionService.Claimable> claimables = mine ? auctions.pending(actor).stream().limit(PAGE_SIZE).toList() : List.of();
                sync(() -> {
                    if (player.isOnline()) {
                        snapshot(player, mine, page, selected);
                        if (mine) sendClaimables(player, claimables);
                    }
                });
            } catch (Exception ex) { fail(player, mine ? "mine" : "browse", ex); }
        });
    }

    private void detail(Player player, DataInputStream in) throws IOException {
        long id = in.readLong();
        if (id <= 0) { result(player, "detail", false, "ID de subasta inválido.", id, 0); return; }
        async(() -> {
            try {
                AuctionService.Auction auction = auctions.findActive(id);
                sync(() -> {
                    if (!player.isOnline()) return;
                    if (auction == null) { result(player, "detail", false, "La subasta ya no está disponible.", id, 0); return; }
                    detailPayload(player, auction);
                });
            } catch (Exception ex) { fail(player, "detail", ex); }
        });
    }

    private void create(Player player, DataInputStream in) throws IOException {
        long price = in.readLong();
        int hours = in.readInt();
        int slot = in.readInt();
        if (price <= 0 || hours < 1 || hours > maxHours || slot < 0 || slot > 8
                || slot != player.getInventory().getHeldItemSlot()) {
            result(player, "create", false, "Precio, duración o espacio de inventario inválido.", 0, 0); return;
        }
        if (!allowMutation(player)) { result(player, "create", false, "Espera un momento antes de realizar otra operación.", 0, 0); return; }
        ItemStack hand = player.getInventory().getItem(slot);
        if (hand == null || hand.getType().isAir() || coinItems.isCoin(hand)) {
            result(player, "create", false, "Lleva un objeto válido en la mano; las monedas físicas no se subastan.", 0, 0); return;
        }
        ItemStack reserved = hand.clone();
        byte[] blob = reserved.serializeAsBytes();
        if (blob.length == 0 || blob.length > 8 * 1024) {
            result(player, "create", false, "El objeto supera el tamaño permitido para una publicación.", 0, 0); return;
        }
        String label = reserved.hasItemMeta() && reserved.getItemMeta().hasDisplayName()
                ? PlainTextComponentSerializer.plainText().serialize(reserved.getItemMeta().displayName())
                : reserved.getType().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        label = safeLabel(label);
        Location returnLocation = player.getLocation().clone();
        player.getInventory().setItem(slot, null);
        UUID actor = player.getUniqueId();
        String itemLabel = label;
        long duration = hours * 3_600_000L;
        async(() -> {
            try {
                long id = auctions.create(actor, blob, itemLabel, reserved.getAmount(), price, duration);
                sync(() -> { if (player.isOnline()) result(player, "create", true, "Publicación creada correctamente.", id, price); });
            } catch (Exception ex) {
                sync(() -> {
                    if (player.isOnline()) {
                        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(reserved);
                        leftovers.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
                        result(player, "create", false, safeMessage(ex), 0, 0);
                    } else if (returnLocation.getWorld() != null) {
                        returnLocation.getWorld().dropItemNaturally(returnLocation, reserved);
                        plugin.getLogger().warning("Objeto de subasta devuelto al último lugar conocido de " + actor + " tras desconexión.");
                    } else {
                        plugin.getLogger().severe("No se pudo devolver el objeto reservado de " + actor + "; requiere recuperación administrativa: " + ex.getMessage());
                    }
                });
            }
        });
    }

    private void bid(Player player, DataInputStream in) throws IOException {
        long id = in.readLong(), amount = in.readLong();
        if (id <= 0 || amount <= 0) { result(player, "bid", false, "ID o cantidad inválidos.", id, 0); return; }
        if (!allowMutation(player)) { result(player, "bid", false, "Espera un momento antes de realizar otra operación.", id, 0); return; }
        UUID actor = player.getUniqueId();
        async(() -> {
            try {
                long endsAt = auctions.bid(actor, id, amount);
                sync(() -> { if (player.isOnline()) result(player, "bid", true, "Puja registrada; el importe queda retenido.", id, endsAt); });
            } catch (Exception ex) { fail(player, "bid", ex); }
        });
    }

    private void cancel(Player player, DataInputStream in) throws IOException {
        long id = in.readLong();
        if (id <= 0) { result(player, "cancel", false, "ID de subasta inválido.", id, 0); return; }
        if (!allowMutation(player)) { result(player, "cancel", false, "Espera un momento antes de realizar otra operación.", id, 0); return; }
        UUID actor = player.getUniqueId();
        async(() -> {
            try {
                auctions.cancel(actor, id);
                sync(() -> { if (player.isOnline()) result(player, "cancel", true, "Subasta cancelada; el objeto está disponible para reclamar.", id, 0); });
            } catch (Exception ex) { fail(player, "cancel", ex); }
        });
    }

    private void claim(Player player, DataInputStream in) throws IOException {
        long id = in.readLong();
        if (id <= 0) { result(player, "claim", false, "ID de reclamo inválido.", id, 0); return; }
        if (!allowMutation(player)) { result(player, "claim", false, "Espera un momento antes de realizar otra operación.", id, 0); return; }
        UUID actor = player.getUniqueId();
        async(() -> {
            try {
                AuctionService.Claimable item = auctions.pending(actor).stream().filter(c -> c.id() == id).findFirst().orElse(null);
                if (item == null || !auctions.claim(actor, id)) {
                    sync(() -> { if (player.isOnline()) result(player, "claim", false, "Ese objeto no está disponible para reclamar.", id, 0); });
                    return;
                }
                sync(() -> deliverClaim(player, actor, item));
            } catch (Exception ex) { fail(player, "claim", ex); }
        });
    }

    private void deliverClaim(Player player, UUID actor, AuctionService.Claimable claimable) {
        if (!player.isOnline()) { release(actor, claimable.id()); return; }
        try {
            ItemStack item = ItemStack.deserializeBytes(claimable.blob());
            Map<Integer, ItemStack> leftovers = player.getInventory().addItem(item);
            leftovers.values().forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
            result(player, "claim", true, "Objeto entregado correctamente.", claimable.id(), 0);
        } catch (RuntimeException ex) {
            release(actor, claimable.id());
            result(player, "claim", false, "No se pudo entregar el objeto; el reclamo quedó disponible.", claimable.id(), 0);
        }
    }

    private void release(UUID actor, long id) {
        async(() -> {
            try { auctions.releaseClaim(actor, id); }
            catch (Exception ex) { plugin.getLogger().severe("No se pudo liberar el reclamo de subasta " + id + ": " + ex.getMessage()); }
        });
    }

    private void snapshot(Player player, boolean mine, int page, List<AuctionService.Auction> auctions) {
        send(player, PREFIX + "snapshot", out -> {
            out.writeByte(PROTOCOL); out.writeByte(mine ? 1 : 0); out.writeInt(page);
            out.writeByte(Math.min(auctions.size(), PAGE_SIZE));
            for (AuctionService.Auction a : auctions.stream().limit(PAGE_SIZE).toList()) writeAuction(out, player, a);
        });
    }

    private void sendClaimables(Player player, List<AuctionService.Claimable> items) {
        send(player, PREFIX + "claimables", out -> {
            out.writeByte(PROTOCOL);
            out.writeByte(Math.min(items.size(), PAGE_SIZE));
            for (AuctionService.Claimable item : items.stream().limit(PAGE_SIZE).toList()) {
                out.writeLong(item.id());
                writeString(out, safeLabel(item.label()), 64);
                out.writeInt(item.quantity());
            }
        });
    }

    private void detailPayload(Player player, AuctionService.Auction auction) {
        send(player, PREFIX + "detail", out -> {
            out.writeByte(PROTOCOL);
            writeAuction(out, player, auction);
        });
    }

    private void writeAuction(DataOutputStream out, Player player, AuctionService.Auction a) throws IOException {
        writeString(out, safeLabel(a.label()), 64);
        out.writeLong(a.id());
        out.writeInt(a.quantity());
        out.writeLong(a.startPriceAc());
        out.writeLong(a.currentBidAc());
        out.writeLong(auctions.minimumBidFor(a));
        out.writeLong(a.endsAt());
        out.writeBoolean(a.seller().equals(player.getUniqueId()));
        out.writeBoolean(player.getUniqueId().equals(a.highBidder()));
    }

    private void result(Player player, String operation, boolean success, String message, long id, long value) {
        send(player, PREFIX + "result", out -> {
            out.writeByte(PROTOCOL);
            writeString(out, operation, 16);
            out.writeBoolean(success);
            writeString(out, safeMessage(message), 160);
            out.writeLong(id);
            out.writeLong(value);
        });
    }

    private void fail(Player player, String operation, Exception ex) {
        String message = safeMessage(ex);
        sync(() -> { if (player.isOnline()) result(player, operation, false, message, 0, 0); });
        if (!(ex instanceof IllegalArgumentException) && !(ex instanceof IllegalStateException))
            plugin.getLogger().warning("Error de subastas (" + operation + "): " + ex.getMessage());
    }

    private boolean allowMutation(Player player) {
        long now = System.currentTimeMillis();
        Long previous = lastMutation.put(player.getUniqueId(), now);
        return previous == null || now - previous >= 750L;
    }

    private static String safeLabel(String value) {
        if (value == null || value.isBlank()) return "Objeto de Minecraft";
        String clean = value.replaceAll("[\\p{Cntrl}§]", " ").trim();
        return clean.substring(0, Math.min(64, clean.length()));
    }

    private static String safeMessage(Exception ex) {
        return safeMessage(ex.getMessage());
    }

    private static String safeMessage(String value) {
        if (value == null || value.isBlank()) return "No se pudo completar la operación.";
        String clean = value.replaceAll("[\\p{Cntrl}§]", " ").trim();
        return clean.substring(0, Math.min(160, clean.length()));
    }

    private interface Writer { void write(DataOutputStream out) throws IOException; }

    private void send(Player player, String channel, Writer writer) {
        if (!player.isOnline()) return;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            writer.write(out); out.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length <= MAX_PACKET) player.sendPluginMessage(plugin, channel, payload);
        } catch (IOException ex) {
            plugin.getLogger().warning("No se pudo enviar respuesta de subasta: " + ex.getMessage());
        }
    }

    private static void writeString(DataOutputStream out, String value, int maxChars) throws IOException {
        String safe = value == null ? "" : value.substring(0, Math.min(maxChars, value.length()));
        out.writeUTF(safe);
    }

    private void async(Runnable task) { Bukkit.getScheduler().runTaskAsynchronously(plugin, task); }
    private void sync(Runnable task) { Bukkit.getScheduler().runTask(plugin, task); }
}
