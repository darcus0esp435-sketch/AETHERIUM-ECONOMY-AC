package com.aetherium.economy.network;

import com.aetherium.economy.AetheriumEconomyPlugin;
import com.aetherium.economy.storage.SqliteStorage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Servidor Paper para el protocolo binario de subastas utilizado por AETHERIUM Visual. */
public final class AuctionNetworkBridge implements PluginMessageListener, Listener {
    private static final int PROTOCOL = 1;
    private static final int PAGE_SIZE = 20;
    private static final String PREFIX = "aetherium:auction_";

    private final AetheriumEconomyPlugin plugin;
    private final SqliteStorage storage;
    private final long maxBalance;
    private final NamespacedKey deliveryKey;

    public AuctionNetworkBridge(AetheriumEconomyPlugin plugin, SqliteStorage storage,
                                long maxBalance) {
        this.plugin = plugin;
        this.storage = storage;
        this.maxBalance = maxBalance;
        this.deliveryKey = new NamespacedKey(plugin, "auction_delivery");
    }

    public void register() throws SQLException {
        try (Connection c = storage.open(); Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS auction_listings (id INTEGER PRIMARY KEY AUTOINCREMENT, seller_uuid TEXT NOT NULL, item_material TEXT NOT NULL, item_data BLOB, quantity INTEGER NOT NULL CHECK(quantity>0), start_price INTEGER NOT NULL CHECK(start_price>0), current_bid INTEGER NOT NULL DEFAULT 0 CHECK(current_bid>=0), high_bidder_uuid TEXT, ends_at INTEGER NOT NULL, status TEXT NOT NULL DEFAULT 'OPEN', created_at INTEGER NOT NULL)");
            try { s.executeUpdate("ALTER TABLE auction_listings ADD COLUMN item_data BLOB"); } catch (SQLException ignored) { /* columna ya existente */ }
            try { s.executeUpdate("ALTER TABLE auction_deliveries ADD COLUMN item_data BLOB"); } catch (SQLException ignored) { /* columna ya existente */ }
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_auction_open ON auction_listings(status,ends_at)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_auction_seller ON auction_listings(seller_uuid,status)");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS auction_deliveries (id INTEGER PRIMARY KEY AUTOINCREMENT, owner_uuid TEXT NOT NULL, auction_id INTEGER NOT NULL, item_material TEXT NOT NULL, item_data BLOB, quantity INTEGER NOT NULL CHECK(quantity>0), delivered INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_auction_delivery_owner ON auction_deliveries(owner_uuid,delivered,id)");
        }
        String[] incoming = {"browse_request", "mine_request", "detail_request", "create_request",
                "bid_request", "cancel_request", "claim_request"};
        String[] outgoing = {"snapshot", "detail", "claimables", "result"};
        for (String channel : incoming) Bukkit.getMessenger().registerIncomingPluginChannel(plugin, PREFIX + channel, this);
        for (String channel : outgoing) Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, PREFIX + channel);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::settleExpired, 20L, 20L);
    }

    public void unregister() {
        String[] incoming = {"browse_request", "mine_request", "detail_request", "create_request",
                "bid_request", "cancel_request", "claim_request"};
        String[] outgoing = {"snapshot", "detail", "claimables", "result"};
        for (String channel : incoming) Bukkit.getMessenger().unregisterIncomingPluginChannel(plugin, PREFIX + channel, this);
        for (String channel : outgoing) Bukkit.getMessenger().unregisterOutgoingPluginChannel(plugin, PREFIX + channel);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (event.getPlayer().isOnline()) sendClaimables(event.getPlayer());
        }, 30L);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            if (in.readUnsignedByte() != PROTOCOL) throw new IllegalArgumentException("Versión de subastas incompatible.");
            switch (channel) {
                case PREFIX + "browse_request" -> {
                    int page = safePage(in.readInt());
                    sendSnapshot(player, false, page);
                    sendClaimables(player);
                }
                case PREFIX + "mine_request" -> {
                    int page = safePage(in.readInt());
                    sendSnapshot(player, true, page);
                    sendClaimables(player);
                }
                case PREFIX + "detail_request" -> sendDetail(player, in.readLong());
                case PREFIX + "create_request" -> create(player, in.readLong(), in.readInt(), in.readInt());
                case PREFIX + "bid_request" -> bid(player, in.readLong(), in.readLong());
                case PREFIX + "cancel_request" -> cancel(player, in.readLong());
                case PREFIX + "claim_request" -> claim(player, in.readLong());
                default -> { }
            }
            if (in.available() != 0) plugin.getLogger().warning("Paquete de subasta con bytes sobrantes: " + channel);
        } catch (Exception ex) {
            plugin.getLogger().warning("Paquete de subasta inválido (" + channel + "): " + ex.getMessage());
            sendResult(player, "error", false, "Solicitud de subasta inválida.", 0, 0);
        }
    }

    private void create(Player player, long price, int hours, int slot) {
        if (price <= 0 || hours < 1 || hours > 168 || slot < 0 || slot >= player.getInventory().getSize()) {
            sendResult(player, "create", false, "Precio, duración o espacio inválidos.", 0, 0);
            return;
        }
        ItemStack offered = player.getInventory().getItem(slot);
        if (offered == null || offered.getType().isAir() || !offered.getType().isItem()) {
            sendResult(player, "create", false, "Sostén el objeto que deseas subastar.", 0, 0);
            return;
        }
        ItemStack escrow = offered.clone();
        player.getInventory().setItem(slot, null);
        long id = 0;
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO auction_listings(seller_uuid,item_material,item_data,quantity,start_price,current_bid,high_bidder_uuid,ends_at,status,created_at) VALUES(?,?,?,?,?,0,NULL,?,'OPEN',?)",
                Statement.RETURN_GENERATED_KEYS)) {
            long now = System.currentTimeMillis();
            p.setString(1, player.getUniqueId().toString());
            p.setString(2, escrow.getType().name());
            p.setBytes(3, escrow.serializeAsBytes());
            p.setInt(4, escrow.getAmount());
            p.setLong(5, price);
            p.setLong(6, now + hours * 3_600_000L);
            p.setLong(7, now);
            p.executeUpdate();
            try (ResultSet keys = p.getGeneratedKeys()) { if (keys.next()) id = keys.getLong(1); }
            if (id <= 0) throw new SQLException("No se pudo obtener el ID de la subasta.");
            sendResult(player, "create", true, "Objeto publicado en la casa de subastas.", id, price);
        } catch (Exception ex) {
            if (player.getInventory().getItem(slot) == null) player.getInventory().setItem(slot, escrow);
            else player.getWorld().dropItemNaturally(player.getLocation(), escrow);
            sendResult(player, "create", false, "No se pudo publicar el objeto: " + safeMessage(ex), 0, 0);
        }
        sendSnapshot(player, false, 0);
        sendSnapshot(player, true, 0);
    }

    private void bid(Player player, long auctionId, long amount) {
        if (auctionId <= 0 || amount <= 0) {
            sendResult(player, "bid", false, "Puja inválida.", auctionId, 0);
            return;
        }
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                Listing listing = listing(c, auctionId);
                if (!"OPEN".equals(listing.status()) || listing.endsAt() <= System.currentTimeMillis())
                    throw new IllegalStateException("Esta subasta ya terminó.");
                if (listing.seller().equals(player.getUniqueId())) throw new IllegalStateException("No puedes pujar por tu propio objeto.");
                if (player.getUniqueId().equals(listing.highBidder())) throw new IllegalStateException("Ya tienes la puja más alta.");
                long minimum = minimumBid(listing.startPrice(), listing.currentBid());
                if (amount < minimum) throw new IllegalArgumentException("La puja mínima es " + minimum + " AC.");
                ensureAccount(c, player.getUniqueId());
                try (PreparedStatement debit = c.prepareStatement(
                        "UPDATE economy_accounts SET balance_ac=balance_ac-?,updated_at=CURRENT_TIMESTAMP WHERE uuid=? AND balance_ac>=?")) {
                    debit.setLong(1, amount); debit.setString(2, player.getUniqueId().toString()); debit.setLong(3, amount);
                    if (debit.executeUpdate() != 1) throw new IllegalStateException("Saldo insuficiente.");
                }
                if (listing.highBidder() != null && listing.currentBid() > 0) {
                    try (PreparedStatement refund = c.prepareStatement(
                            "UPDATE economy_accounts SET balance_ac=balance_ac+?,updated_at=CURRENT_TIMESTAMP WHERE uuid=? AND balance_ac<=?")) {
                        refund.setLong(1, listing.currentBid());
                        refund.setString(2, listing.highBidder().toString());
                        refund.setLong(3, maxBalance - listing.currentBid());
                        if (refund.executeUpdate() != 1) throw new IllegalStateException("No se pudo devolver la puja anterior; operación cancelada.");
                    }
                    transaction(c, "AUCTION_BID_REFUND", listing.seller(), listing.highBidder(),
                            listing.currentBid(), "auction-bid-refund");
                }
                try (PreparedStatement update = c.prepareStatement(
                        "UPDATE auction_listings SET current_bid=?,high_bidder_uuid=? WHERE id=? AND status='OPEN'")) {
                    update.setLong(1, amount); update.setString(2, player.getUniqueId().toString()); update.setLong(3, auctionId);
                    if (update.executeUpdate() != 1) throw new IllegalStateException("La subasta cambió; vuelve a intentarlo.");
                }
                transaction(c, "AUCTION_BID", player.getUniqueId(), listing.seller(), amount, "auction-bid-escrow");
                c.commit();
                sendResult(player, "bid", true, "Puja registrada. El importe queda reservado hasta el cierre.", auctionId, amount);
            } catch (Exception ex) {
                c.rollback();
                sendResult(player, "bid", false, safeMessage(ex), auctionId, 0);
            } finally { c.setAutoCommit(true); }
        } catch (SQLException ex) {
            sendResult(player, "bid", false, "No se pudo procesar la puja.", auctionId, 0);
        }
        sendSnapshot(player, false, 0);
        sendClaimables(player);
    }

    private void cancel(Player player, long auctionId) {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                Listing listing = listing(c, auctionId);
                if (!listing.seller().equals(player.getUniqueId())) throw new IllegalStateException("Solo el vendedor puede cancelar esta subasta.");
                if (!"OPEN".equals(listing.status()) || listing.currentBid() > 0)
                    throw new IllegalStateException("No se puede cancelar una subasta con pujas o ya finalizada.");
                delivery(c, listing.seller(), auctionId, listing.material(), listing.itemData(), listing.quantity());
                try (PreparedStatement p = c.prepareStatement("UPDATE auction_listings SET status='CANCELLED' WHERE id=? AND status='OPEN'")) {
                    p.setLong(1, auctionId);
                    if (p.executeUpdate() != 1) throw new IllegalStateException("La subasta ya cambió.");
                }
                c.commit();
                sendResult(player, "cancel", true, "Subasta cancelada. El objeto está listo para reclamar.", auctionId, 0);
            } catch (Exception ex) {
                c.rollback();
                sendResult(player, "cancel", false, safeMessage(ex), auctionId, 0);
            } finally { c.setAutoCommit(true); }
        } catch (SQLException ex) {
            sendResult(player, "cancel", false, "No se pudo cancelar la subasta.", auctionId, 0);
        }
        sendSnapshot(player, true, 0);
        sendClaimables(player);
    }

    private void claim(Player player, long deliveryId) {
        if (deliveryId <= 0) return;
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT item_material,item_data,quantity,delivered FROM auction_deliveries WHERE id=? AND owner_uuid=?")) {
            p.setLong(1, deliveryId); p.setString(2, player.getUniqueId().toString());
            try (ResultSet r = p.executeQuery()) {
                if (!r.next() || r.getInt("delivered") != 0) {
                    sendResult(player, "claim", false, "Entrega inexistente o ya reclamada.", deliveryId, 0);
                    return;
                }
                Material material = Material.matchMaterial(r.getString("item_material"));
                int quantity = r.getInt("quantity");
                if (material == null || material.isAir() || quantity < 1 || quantity > material.getMaxStackSize()) {
                    sendResult(player, "claim", false, "La entrega necesita revisión administrativa.", deliveryId, 0);
                    return;
                }
                String key = Long.toString(deliveryId);
                boolean already = java.util.Arrays.stream(player.getInventory().getContents())
                        .filter(java.util.Objects::nonNull)
                        .anyMatch(stack -> key.equals(stack.getItemMeta().getPersistentDataContainer()
                                .get(deliveryKey, PersistentDataType.STRING)));
                if (already) {
                    markDelivered(player.getUniqueId(), deliveryId);
                    sendResult(player, "claim", true, "Entrega ya recibida.", deliveryId, quantity);
                    sendClaimables(player);
                    return;
                }
                int slot = player.getInventory().firstEmpty();
                if (slot < 0) {
                    sendResult(player, "claim", false, "Libera un espacio en tu inventario para reclamar.", deliveryId, 0);
                    return;
                }
                byte[] serialized = r.getBytes("item_data");
                ItemStack stack = serialized == null ? new ItemStack(material, quantity) : ItemStack.deserializeBytes(serialized);
                if (stack.getType() != material || stack.getAmount() != quantity) {
                    sendResult(player, "claim", false, "La entrega necesita revisión administrativa.", deliveryId, 0);
                    return;
                }
                var meta = stack.getItemMeta();
                meta.getPersistentDataContainer().set(deliveryKey, PersistentDataType.STRING, key);
                stack.setItemMeta(meta);
                player.getInventory().setItem(slot, stack);
                markDelivered(player.getUniqueId(), deliveryId);
                sendResult(player, "claim", true, "Objeto recibido correctamente.", deliveryId, quantity);
            }
        } catch (Exception ex) {
            sendResult(player, "claim", false, "No se pudo reclamar la entrega.", deliveryId, 0);
        }
        sendClaimables(player);
    }

    private void markDelivered(UUID owner, long id) throws SQLException {
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "UPDATE auction_deliveries SET delivered=1 WHERE id=? AND owner_uuid=? AND delivered=0")) {
            p.setLong(1, id); p.setString(2, owner.toString()); p.executeUpdate();
        }
    }

    private void sendSnapshot(Player player, boolean mine, int page) {
        String sql = "SELECT id,seller_uuid,item_material,item_data,quantity,start_price,current_bid,high_bidder_uuid,ends_at FROM auction_listings WHERE status='OPEN' AND ends_at>?"
                + (mine ? " AND seller_uuid=?" : "") + " ORDER BY ends_at ASC,id ASC LIMIT ? OFFSET ?";
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(sql)) {
            int index = 1;
            p.setLong(index++, System.currentTimeMillis());
            if (mine) p.setString(index++, player.getUniqueId().toString());
            p.setInt(index++, PAGE_SIZE);
            p.setInt(index, page * PAGE_SIZE);
            List<Listing> rows = new ArrayList<>();
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) rows.add(new Listing(r.getLong("id"), UUID.fromString(r.getString("seller_uuid")),
                        r.getString("item_material"), r.getBytes("item_data"), r.getInt("quantity"), r.getLong("start_price"),
                        r.getLong("current_bid"), uuid(r.getString("high_bidder_uuid")), r.getLong("ends_at"), "OPEN"));
            }
            sendSnapshotPayload(player, mine, page, rows);
        } catch (SQLException ex) {
            sendResult(player, "browse", false, "No se pudieron cargar las subastas.", 0, 0);
        }
    }

    private void sendSnapshotPayload(Player player, boolean mine, int page, List<Listing> rows) {
        send(player, "snapshot", out -> {
            out.writeByte(PROTOCOL);
            out.writeByte(mine ? 1 : 0);
            out.writeInt(page);
            out.writeByte(rows.size());
            for (Listing listing : rows) writeAuction(out, player, listing);
        });
    }

    private void sendDetail(Player player, long id) {
        try (Connection c = storage.open()) {
            Listing listing = listing(c, id);
            send(player, "detail", out -> {
                out.writeByte(PROTOCOL);
                writeAuction(out, player, listing);
            });
        } catch (Exception ex) {
            sendResult(player, "detail", false, "No se encontró esa subasta.", id, 0);
        }
    }

    private void writeAuction(DataOutputStream out, Player viewer, Listing listing) throws IOException {
        out.writeUTF(listing.material().replace('_', ' ').toLowerCase(java.util.Locale.ROOT));
        out.writeLong(listing.id());
        out.writeInt(listing.quantity());
        out.writeLong(listing.startPrice());
        out.writeLong(listing.currentBid());
        out.writeLong(minimumBid(listing.startPrice(), listing.currentBid()));
        out.writeLong(listing.endsAt());
        out.writeBoolean(listing.seller().equals(viewer.getUniqueId()));
        out.writeBoolean(viewer.getUniqueId().equals(listing.highBidder()));
    }

    private void sendClaimables(Player player) {
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id,item_material,quantity FROM auction_deliveries WHERE owner_uuid=? AND delivered=0 ORDER BY id LIMIT 20")) {
            p.setString(1, player.getUniqueId().toString());
            List<Claim> claims = new ArrayList<>();
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) claims.add(new Claim(r.getLong(1), r.getString(2), r.getInt(3)));
            }
            send(player, "claimables", out -> {
                out.writeByte(PROTOCOL);
                out.writeByte(claims.size());
                for (Claim claim : claims) {
                    out.writeLong(claim.id());
                    out.writeUTF(claim.material().replace('_', ' ').toLowerCase(java.util.Locale.ROOT));
                    out.writeInt(claim.quantity());
                }
            });
        } catch (SQLException ex) {
            plugin.getLogger().warning("No se pudieron consultar las entregas de subastas: " + ex.getMessage());
        }
    }

    private void settleExpired() {
        List<Long> expired = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id FROM auction_listings WHERE status='OPEN' AND ends_at<=? ORDER BY ends_at LIMIT 100")) {
            p.setLong(1, System.currentTimeMillis());
            try (ResultSet r = p.executeQuery()) { while (r.next()) expired.add(r.getLong(1)); }
        } catch (SQLException ex) {
            plugin.getLogger().warning("No se pudieron consultar subastas vencidas: " + ex.getMessage());
            return;
        }
        for (long id : expired) settle(id);
    }

    private void settle(long id) {
        UUID notifySeller = null;
        UUID notifyBuyer = null;
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                Listing listing = listing(c, id);
                if (!"OPEN".equals(listing.status()) || listing.endsAt() > System.currentTimeMillis()) {
                    c.rollback();
                    return;
                }
                if (listing.highBidder() != null && listing.currentBid() > 0) {
                    ensureAccount(c, listing.seller());
                    try (PreparedStatement credit = c.prepareStatement(
                            "UPDATE economy_accounts SET balance_ac=balance_ac+?,updated_at=CURRENT_TIMESTAMP WHERE uuid=? AND balance_ac<=?")) {
                        credit.setLong(1, listing.currentBid());
                        credit.setString(2, listing.seller().toString());
                        credit.setLong(3, maxBalance - listing.currentBid());
                        if (credit.executeUpdate() != 1) throw new IllegalStateException("La cuenta del vendedor alcanzó el saldo máximo.");
                    }
                    transaction(c, "AUCTION_SETTLEMENT", listing.highBidder(), listing.seller(),
                            listing.currentBid(), "auction-sale-settlement");
                    delivery(c, listing.highBidder(), id, listing.material(), listing.itemData(), listing.quantity());
                    notifyBuyer = listing.highBidder();
                    notifySeller = listing.seller();
                    try (PreparedStatement p = c.prepareStatement("UPDATE auction_listings SET status='SOLD' WHERE id=? AND status='OPEN'")) {
                        p.setLong(1, id); if (p.executeUpdate() != 1) throw new IllegalStateException("La subasta cambió durante el cierre.");
                    }
                } else {
                    delivery(c, listing.seller(), id, listing.material(), listing.itemData(), listing.quantity());
                    notifySeller = listing.seller();
                    try (PreparedStatement p = c.prepareStatement("UPDATE auction_listings SET status='EXPIRED' WHERE id=? AND status='OPEN'")) {
                        p.setLong(1, id); if (p.executeUpdate() != 1) throw new IllegalStateException("La subasta cambió durante el cierre.");
                    }
                }
                c.commit();
            } catch (Exception ex) {
                c.rollback();
                plugin.getLogger().warning("No se pudo liquidar subasta #" + id + ": " + ex.getMessage());
            } finally { c.setAutoCommit(true); }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Error SQL liquidando subasta #" + id + ": " + ex.getMessage());
        }
        if (notifySeller != null) notify(notifySeller, notifyBuyer == null
                ? "Tu subasta #" + id + " terminó sin pujas. Puedes reclamar el objeto."
                : "Tu objeto de la subasta #" + id + " se vendió por AC. El saldo ya fue acreditado.");
        if (notifyBuyer != null) notify(notifyBuyer, "Ganaste la subasta #" + id + ". Reclama tu objeto desde Comercio.");
        if (notifySeller != null) { Player player = Bukkit.getPlayer(notifySeller); if (player != null) sendClaimables(player); }
        if (notifyBuyer != null) { Player player = Bukkit.getPlayer(notifyBuyer); if (player != null) sendClaimables(player); }
    }

    private void notify(UUID id, String message) {
        Player player = Bukkit.getPlayer(id);
        if (player != null) player.sendMessage("§6AETHERIUM §8» §f" + message);
    }

    private Listing listing(Connection c, long id) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "SELECT id,seller_uuid,item_material,item_data,quantity,start_price,current_bid,high_bidder_uuid,ends_at,status FROM auction_listings WHERE id=?")) {
            p.setLong(1, id);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) throw new IllegalArgumentException("Subasta inexistente.");
                return new Listing(r.getLong("id"), UUID.fromString(r.getString("seller_uuid")),
                        r.getString("item_material"), r.getBytes("item_data"), r.getInt("quantity"), r.getLong("start_price"),
                        r.getLong("current_bid"), uuid(r.getString("high_bidder_uuid")),
                        r.getLong("ends_at"), r.getString("status"));
            }
        }
    }

    private void delivery(Connection c, UUID owner, long auctionId, String material, byte[] itemData, int quantity) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO auction_deliveries(owner_uuid,auction_id,item_material,item_data,quantity,delivered,created_at) VALUES(?,?,?,?,?,0,?)")) {
            p.setString(1, owner.toString()); p.setLong(2, auctionId); p.setString(3, material);
            p.setBytes(4, itemData); p.setInt(5, quantity); p.setLong(6, System.currentTimeMillis()); p.executeUpdate();
        }
    }

    private void ensureAccount(Connection c, UUID id) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("INSERT OR IGNORE INTO economy_accounts(uuid,balance_ac) VALUES(?,0)")) {
            p.setString(1, id.toString()); p.executeUpdate();
        }
    }

    private void transaction(Connection c, String type, UUID source, UUID target, long amount, String reason) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO economy_transactions(transaction_type,source_uuid,target_uuid,amount_ac,reason) VALUES(?,?,?,?,?)")) {
            p.setString(1, type); p.setString(2, source == null ? null : source.toString());
            p.setString(3, target == null ? null : target.toString()); p.setLong(4, amount); p.setString(5, reason);
            p.executeUpdate();
        }
    }

    private void sendResult(Player player, String operation, boolean success, String message, long id, long value) {
        send(player, "result", out -> {
            out.writeByte(PROTOCOL); out.writeUTF(operation); out.writeBoolean(success);
            out.writeUTF(message == null ? "" : message); out.writeLong(id); out.writeLong(value);
        });
    }

    private void send(Player player, String suffix, Writer writer) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) { writer.write(out); }
            player.sendPluginMessage(plugin, PREFIX + suffix, bytes.toByteArray());
        } catch (IOException ex) {
            plugin.getLogger().warning("No se pudo enviar el paquete de subasta: " + ex.getMessage());
        }
    }

    private long minimumBid(long start, long current) {
        if (current <= 0) return start;
        return current > Long.MAX_VALUE - Math.max(1L, current / 20L)
                ? Long.MAX_VALUE : current + Math.max(1L, current / 20L);
    }

    private int safePage(int page) { return Math.max(0, Math.min(100_000, page)); }
    private UUID uuid(String value) { return value == null || value.isBlank() ? null : UUID.fromString(value); }
    private String safeMessage(Exception ex) {
        String value = ex.getMessage();
        return value == null || value.isBlank() ? "La operación no se pudo completar." : value;
    }

    private record Listing(long id, UUID seller, String material, byte[] itemData, int quantity, long startPrice,
                           long currentBid, UUID highBidder, long endsAt, String status) {}
    private record Claim(long id, String material, int quantity) {}
    @FunctionalInterface private interface Writer { void write(DataOutputStream out) throws IOException; }
}
