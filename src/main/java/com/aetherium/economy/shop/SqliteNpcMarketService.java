package com.aetherium.economy.shop;

import com.aetherium.economy.storage.SqliteStorage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/** Atomic AC checkout: account debit, merchant credit, stock decrement and delivery receipt share one SQLite transaction. */
public final class SqliteNpcMarketService implements NpcMarketApi {
    private final SqliteStorage storage;
    private final long maxBalance;
    private final ShopPricingService pricing;
    private final double minMultiplier;
    private final double maxMultiplier;
    private volatile Consumer<Purchase> purchaseListener = ignored -> {};

    public SqliteNpcMarketService(SqliteStorage storage, long maxBalance, ShopPricingService pricing,
                                  double minMultiplier, double maxMultiplier) {
        this.storage = Objects.requireNonNull(storage);
        this.pricing = Objects.requireNonNull(pricing);
        this.maxBalance = maxBalance;
        this.minMultiplier = minMultiplier;
        this.maxMultiplier = maxMultiplier;
    }

    public void setPurchaseListener(Consumer<Purchase> listener) { this.purchaseListener = listener == null ? ignored -> {} : listener; }

    @Override public List<ShopInfo> shops() throws SQLException {
        List<ShopInfo> result = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT shop_id,seller_uuid,owner_entity_id,base_price_ac,target_stock FROM npc_market_shops ORDER BY shop_id");
             ResultSet r = p.executeQuery()) {
            while (r.next()) {
                result.add(new ShopInfo(r.getString(1), UUID.fromString(r.getString(2)),
                        r.getString(3), r.getLong(4), r.getLong(5)));
            }
        }
        return List.copyOf(result);
    }

    public void initialize() throws SQLException {
        try (Connection c = storage.open(); var s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_shops (shop_id TEXT PRIMARY KEY, seller_uuid TEXT NOT NULL, owner_entity_id TEXT NOT NULL DEFAULT '', base_price_ac INTEGER NOT NULL CHECK(base_price_ac>0), target_stock INTEGER NOT NULL CHECK(target_stock>0))");
            try { s.executeUpdate("ALTER TABLE npc_market_shops ADD COLUMN owner_entity_id TEXT NOT NULL DEFAULT ''"); } catch (SQLException ignored) { /* column already exists on new schema */ }
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_item_prices (shop_id TEXT NOT NULL, item_key TEXT NOT NULL, base_price_ac INTEGER NOT NULL CHECK(base_price_ac>0), updated_at INTEGER NOT NULL, PRIMARY KEY(shop_id,item_key))");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_metrics (shop_id TEXT NOT NULL, item_key TEXT NOT NULL, demand_count INTEGER NOT NULL DEFAULT 0, supply_count INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(shop_id,item_key))");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_deliveries (delivery_uuid TEXT PRIMARY KEY, buyer_uuid TEXT NOT NULL, shop_id TEXT NOT NULL, item_key TEXT NOT NULL, quantity INTEGER NOT NULL CHECK(quantity>0), total_price_ac INTEGER NOT NULL CHECK(total_price_ac>0), created_at INTEGER NOT NULL, delivered INTEGER NOT NULL DEFAULT 0)");
            try { s.executeUpdate("ALTER TABLE npc_market_deliveries ADD COLUMN order_uuid TEXT NOT NULL DEFAULT ''"); } catch (SQLException ignored) { /* columna existente */ }
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_npc_market_deliveries_buyer ON npc_market_deliveries(buyer_uuid,delivered,created_at)");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_cart_orders (order_uuid TEXT PRIMARY KEY, buyer_uuid TEXT NOT NULL, shop_id TEXT NOT NULL, total_price_ac INTEGER NOT NULL CHECK(total_price_ac>0), created_at INTEGER NOT NULL)");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_favorites (player_uuid TEXT NOT NULL, item_key TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(player_uuid,item_key))");
        }
    }

    @Override public void registerShop(String shopId, UUID sellerAccount, String ownerEntityId, long basePriceAc, long targetStock) throws SQLException {
        validateShop(shopId);
        Objects.requireNonNull(sellerAccount);
        if (sellerAccount.equals(new UUID(0, 0)) || basePriceAc <= 0 || targetStock <= 0)
            throw new IllegalArgumentException("Datos de tienda inválidos.");
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO npc_market_shops(shop_id,seller_uuid,owner_entity_id,base_price_ac,target_stock) VALUES(?,?,?,?,?) ON CONFLICT(shop_id) DO UPDATE SET seller_uuid=excluded.seller_uuid,owner_entity_id=excluded.owner_entity_id,base_price_ac=excluded.base_price_ac,target_stock=excluded.target_stock")) {
            p.setString(1, shopId); p.setString(2, sellerAccount.toString()); p.setString(3, ownerEntityId == null ? "" : ownerEntityId); p.setLong(4, basePriceAc); p.setLong(5, targetStock); p.executeUpdate();
        }
        ensureAccount(sellerAccount);
    }

    @Override public void setItemBasePrice(String shopId, String itemKey, long basePriceAc) throws SQLException {
        validateShop(shopId); validateItem(itemKey);
        if (basePriceAc <= 0) throw new IllegalArgumentException("El precio base debe ser positivo.");
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO npc_market_item_prices(shop_id,item_key,base_price_ac,updated_at) VALUES(?,?,?,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET base_price_ac=excluded.base_price_ac,updated_at=excluded.updated_at")) {
            p.setString(1, shopId); p.setString(2, itemKey); p.setLong(3, basePriceAc); p.setLong(4, System.currentTimeMillis()); p.executeUpdate();
        }
    }

    @Override public Long itemBasePrice(String shopId, String itemKey) throws SQLException {
        validateShop(shopId); validateItem(itemKey);
        try (Connection c = storage.open()) { return itemBasePrice(c, shopId, itemKey); }
    }

    private Long itemBasePrice(Connection c, String shopId, String itemKey) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT base_price_ac FROM npc_market_item_prices WHERE shop_id=? AND item_key=?")) {
            p.setString(1, shopId); p.setString(2, itemKey);
            try (ResultSet r = p.executeQuery()) { return r.next() ? r.getLong(1) : null; }
        }
    }

    @Override public void replaceItemBasePrices(String shopId, java.util.Map<String, Long> prices) throws SQLException {
        validateShop(shopId);
        Objects.requireNonNull(prices);
        for (var entry : prices.entrySet()) {
            validateItem(entry.getKey());
            if (entry.getValue() == null || entry.getValue() <= 0)
                throw new IllegalArgumentException("Todos los precios SKU deben ser positivos.");
        }
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement delete = c.prepareStatement("DELETE FROM npc_market_item_prices WHERE shop_id=?")) {
                    delete.setString(1, shopId); delete.executeUpdate();
                }
                try (PreparedStatement insert = c.prepareStatement(
                        "INSERT INTO npc_market_item_prices(shop_id,item_key,base_price_ac,updated_at) VALUES(?,?,?,?)")) {
                    long now = System.currentTimeMillis();
                    for (var entry : prices.entrySet()) {
                        insert.setString(1, shopId); insert.setString(2, entry.getKey());
                        insert.setLong(3, entry.getValue()); insert.setLong(4, now); insert.addBatch();
                    }
                    insert.executeBatch();
                }
                c.commit();
            } catch (Exception ex) {
                c.rollback();
                if (ex instanceof SQLException sql) throw sql;
                if (ex instanceof RuntimeException runtime) throw runtime;
                throw new SQLException("No se pudo reemplazar el catálogo de precios SKU.", ex);
            } finally { c.setAutoCommit(true); }
        }
    }

    @Override public void setStock(String shopId, String itemKey, long quantity) throws SQLException {
        validateShop(shopId); validateItem(itemKey);
        if (quantity < 0) throw new IllegalArgumentException("Stock negativo.");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                long previous = stock(c, shopId, itemKey);
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO shop_stock(shop_id,item_key,quantity,updated_at) VALUES(?,?,?,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET quantity=excluded.quantity,updated_at=excluded.updated_at")) {
                    p.setString(1, shopId); p.setString(2, itemKey); p.setLong(3, quantity); p.setLong(4, System.currentTimeMillis()); p.executeUpdate();
                }
                long added = Math.max(0L, quantity - previous);
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO npc_market_metrics(shop_id,item_key,demand_count,supply_count) VALUES(?,?,0,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET supply_count=supply_count+excluded.supply_count")) {
                    p.setString(1, shopId); p.setString(2, itemKey); p.setLong(3, added); p.executeUpdate();
                }
                c.commit();
            } catch (Exception ex) {
                c.rollback();
                if (ex instanceof SQLException sql) throw sql;
                if (ex instanceof RuntimeException runtime) throw runtime;
                throw new SQLException("No se pudo actualizar el stock.", ex);
            } finally { c.setAutoCommit(true); }
        }
    }

    @Override public java.util.Map<String, Long> stockSnapshot(String shopId) throws SQLException {
        validateShop(shopId);
        java.util.Map<String, Long> items = new java.util.LinkedHashMap<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT item_key,quantity FROM shop_stock WHERE shop_id=? ORDER BY item_key")) {
            p.setString(1, shopId);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) items.put(r.getString(1), r.getLong(2));
            }
        }
        return java.util.Map.copyOf(items);
    }

    @Override public Quote quote(String shopId, String itemKey, long quantity) throws SQLException {
        if (quantity <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva.");
        ShopData shop = shop(shopId);
        long stock = stock(shopId, itemKey);
        if (stock < quantity) throw new IllegalStateException("Stock insuficiente.");
        Metrics metrics;
        try (Connection c = storage.open()) { metrics = metrics(c, shopId, itemKey); }
        Long skuBase = itemBasePrice(shopId, itemKey);
        long unit = skuBase != null ? skuBase : pricing.calculatePrice(new ShopPricingService.MarketSnapshot(shop.basePrice(), stock,
                shop.targetStock(), metrics.demand(), metrics.supply(), minMultiplier, maxMultiplier));
        return new Quote(shopId, itemKey, unit, stock, quantity, Math.multiplyExact(unit, quantity), System.currentTimeMillis());
    }

    @Override public Purchase purchase(UUID buyer, String shopId, String itemKey, long quantity) throws SQLException {
        Objects.requireNonNull(buyer); validateShop(shopId); validateItem(itemKey);
        if (quantity <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva.");
        UUID deliveryId = UUID.randomUUID();
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                ShopData shop = shop(c, shopId);
                if (buyer.equals(shop.seller())) throw new IllegalArgumentException("No puedes comprar en tu propia tienda.");
                long currentStock = stock(c, shopId, itemKey);
                if (currentStock < quantity) throw new IllegalStateException("Stock insuficiente.");
                Metrics marketMetrics = metrics(c, shopId, itemKey);
                Long skuBase = itemBasePrice(c, shopId, itemKey);
                long unit = skuBase != null ? skuBase : pricing.calculatePrice(new ShopPricingService.MarketSnapshot(shop.basePrice(), currentStock,
                        shop.targetStock(), marketMetrics.demand(), marketMetrics.supply(), minMultiplier, maxMultiplier));
                long total = Math.multiplyExact(unit, quantity);
                ensureAccount(c, buyer);
                ensureAccount(c, shop.seller());
                com.aetherium.economy.service.AccountGuard.requireActive(c, buyer);
                com.aetherium.economy.service.AccountGuard.requireActive(c, shop.seller());
                try (PreparedStatement debit = c.prepareStatement("UPDATE economy_accounts SET balance_ac=balance_ac-?,updated_at=CURRENT_TIMESTAMP WHERE uuid=? AND balance_ac>=?")) {
                    debit.setLong(1,total); debit.setString(2,buyer.toString()); debit.setLong(3,total);
                    if (debit.executeUpdate()!=1) throw new IllegalStateException("Saldo insuficiente.");
                }
                try (PreparedStatement credit = c.prepareStatement("UPDATE economy_accounts SET balance_ac=balance_ac+?,updated_at=CURRENT_TIMESTAMP WHERE uuid=? AND balance_ac<=?")) {
                    credit.setLong(1,total); credit.setString(2,shop.seller().toString()); credit.setLong(3,maxBalance-total);
                    if (credit.executeUpdate()!=1) throw new IllegalStateException("La cuenta del comerciante alcanzó su límite.");
                }
                try (PreparedStatement reserve = c.prepareStatement("UPDATE shop_stock SET quantity=quantity-?,updated_at=? WHERE shop_id=? AND item_key=? AND quantity>=?")) {
                    reserve.setLong(1,quantity); reserve.setLong(2,System.currentTimeMillis()); reserve.setString(3,shopId); reserve.setString(4,itemKey); reserve.setLong(5,quantity);
                    if (reserve.executeUpdate()!=1) throw new IllegalStateException("El stock cambió; vuelve a intentar la compra.");
                }
                try (PreparedStatement audit = c.prepareStatement("INSERT INTO economy_transactions(transaction_type,source_uuid,target_uuid,amount_ac,reason) VALUES('SHOP_PURCHASE',?,?,?,'npc-shop-purchase')")) {
                    audit.setString(1,buyer.toString()); audit.setString(2,shop.seller().toString()); audit.setLong(3,total); audit.executeUpdate();
                }
                try (PreparedStatement delivery = c.prepareStatement("INSERT INTO npc_market_deliveries(delivery_uuid,buyer_uuid,shop_id,item_key,quantity,total_price_ac,created_at,delivered) VALUES(?,?,?,?,?,?,?,0)")) {
                    delivery.setString(1,deliveryId.toString()); delivery.setString(2,buyer.toString()); delivery.setString(3,shopId); delivery.setString(4,itemKey);
                    delivery.setLong(5,quantity); delivery.setLong(6,total); delivery.setLong(7,System.currentTimeMillis()); delivery.executeUpdate();
                }
                recordDemand(c, shopId, itemKey, quantity);
                c.commit();
                Purchase receipt = new Purchase(deliveryId,buyer,shopId,itemKey,quantity,total,shop.seller(),shop.ownerEntityId());
                try { purchaseListener.accept(receipt); } catch (RuntimeException ignored) { /* committed trade is never rolled back by notifications */ }
                return receipt;
            } catch (Exception ex) {
                c.rollback();
                if (ex instanceof SQLException sql) throw sql;
                if (ex instanceof RuntimeException runtime) throw runtime;
                throw new SQLException("No se pudo completar la compra.",ex);
            } finally { c.setAutoCommit(true); }
        }
    }

    @Override public List<Purchase> purchaseCart(UUID buyer, String shopId, java.util.Map<String, Long> quantities, UUID operationId) throws SQLException {
        Objects.requireNonNull(buyer); Objects.requireNonNull(operationId); validateShop(shopId); Objects.requireNonNull(quantities);
        if (quantities.isEmpty() || quantities.size() > 27) throw new IllegalArgumentException("El carrito debe contener entre 1 y 27 artículos distintos.");
        java.util.Map<String, Long> lines = new java.util.TreeMap<>();
        for (var entry : quantities.entrySet()) {
            validateItem(entry.getKey());
            long q = entry.getValue() == null ? 0 : entry.getValue();
            if (q < 1 || q > 64)
                throw new IllegalArgumentException("Cada línea debe contener entre 1 y 64 unidades; el límite específico del objeto se valida en la interfaz Paper.");
            lines.merge(entry.getKey(), q, Math::addExact);
        }
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                // Reintento idempotente: devuelve los recibos ya creados sin volver a cobrar.
                try (PreparedStatement existing = c.prepareStatement("SELECT buyer_uuid,shop_id FROM npc_market_cart_orders WHERE order_uuid=?")) {
                    existing.setString(1, operationId.toString());
                    try (ResultSet r = existing.executeQuery()) {
                        if (r.next()) {
                            if (!buyer.toString().equals(r.getString(1)) || !shopId.equals(r.getString(2)))
                                throw new IllegalStateException("Identificador de operación ya utilizado.");
                            ShopData priorShop = shop(c, shopId);
                            List<Purchase> prior = new ArrayList<>();
                            try (PreparedStatement p = c.prepareStatement("SELECT delivery_uuid,item_key,quantity,total_price_ac FROM npc_market_deliveries WHERE order_uuid=? ORDER BY rowid")) {
                                p.setString(1, operationId.toString());
                                try (ResultSet rows = p.executeQuery()) {
                                    while (rows.next()) prior.add(new Purchase(UUID.fromString(rows.getString(1)), buyer, shopId,
                                            rows.getString(2), rows.getLong(3), rows.getLong(4), priorShop.seller(), priorShop.ownerEntityId()));
                                }
                            }
                            c.commit();
                            return List.copyOf(prior);
                        }
                    }
                }
                ShopData shop = shop(c, shopId);
                if (buyer.equals(shop.seller())) throw new IllegalArgumentException("No puedes comprar en tu propia tienda.");
                long total = 0;
                java.util.Map<String, Long> lineTotals = new java.util.LinkedHashMap<>();
                for (var line : lines.entrySet()) {
                    long available = stock(c, shopId, line.getKey());
                    if (available < line.getValue()) throw new IllegalStateException("Stock insuficiente para " + line.getKey() + ".");
                    Metrics m = metrics(c, shopId, line.getKey());
                    Long skuBase = itemBasePrice(c, shopId, line.getKey());
                    long unit = skuBase != null ? skuBase : pricing.calculatePrice(new ShopPricingService.MarketSnapshot(
                            shop.basePrice(), available, shop.targetStock(), m.demand(), m.supply(), minMultiplier, maxMultiplier));
                    long lineTotal = Math.multiplyExact(unit, line.getValue());
                    total = Math.addExact(total, lineTotal);
                    lineTotals.put(line.getKey(), lineTotal);
                }
                ensureAccount(c, buyer); ensureAccount(c, shop.seller());
                com.aetherium.economy.service.AccountGuard.requireActive(c, buyer);
                com.aetherium.economy.service.AccountGuard.requireActive(c, shop.seller());
                try (PreparedStatement debit = c.prepareStatement("UPDATE economy_accounts SET balance_ac=balance_ac-?,updated_at=CURRENT_TIMESTAMP WHERE uuid=? AND balance_ac>=?")) {
                    debit.setLong(1,total); debit.setString(2,buyer.toString()); debit.setLong(3,total);
                    if (debit.executeUpdate()!=1) throw new IllegalStateException("Saldo insuficiente para completar el carrito.");
                }
                try (PreparedStatement credit = c.prepareStatement("UPDATE economy_accounts SET balance_ac=balance_ac+?,updated_at=CURRENT_TIMESTAMP WHERE uuid=? AND balance_ac<=?")) {
                    credit.setLong(1,total); credit.setString(2,shop.seller().toString()); credit.setLong(3,maxBalance-total);
                    if (credit.executeUpdate()!=1) throw new IllegalStateException("La tesorería alcanzó su límite.");
                }
                long now = System.currentTimeMillis();
                try (PreparedStatement order = c.prepareStatement("INSERT INTO npc_market_cart_orders(order_uuid,buyer_uuid,shop_id,total_price_ac,created_at) VALUES(?,?,?,?,?)")) {
                    order.setString(1,operationId.toString()); order.setString(2,buyer.toString()); order.setString(3,shopId); order.setLong(4,total); order.setLong(5,now); order.executeUpdate();
                }
                List<Purchase> receipts = new ArrayList<>();
                try (PreparedStatement reserve = c.prepareStatement("UPDATE shop_stock SET quantity=quantity-?,updated_at=? WHERE shop_id=? AND item_key=? AND quantity>=?");
                     PreparedStatement delivery = c.prepareStatement("INSERT INTO npc_market_deliveries(delivery_uuid,buyer_uuid,shop_id,item_key,quantity,total_price_ac,created_at,delivered,order_uuid) VALUES(?,?,?,?,?,?,?,0,?)")) {
                    for (var line : lines.entrySet()) {
                        reserve.setLong(1,line.getValue()); reserve.setLong(2,now); reserve.setString(3,shopId); reserve.setString(4,line.getKey()); reserve.setLong(5,line.getValue());
                        if (reserve.executeUpdate()!=1) throw new IllegalStateException("El stock cambió; vuelve a intentar el carrito.");
                        UUID deliveryId = UUID.randomUUID();
                        delivery.setString(1,deliveryId.toString()); delivery.setString(2,buyer.toString()); delivery.setString(3,shopId);
                        delivery.setString(4,line.getKey()); delivery.setLong(5,line.getValue()); delivery.setLong(6,lineTotals.get(line.getKey()));
                        delivery.setLong(7,now); delivery.setString(8,operationId.toString()); delivery.executeUpdate();
                        recordDemand(c,shopId,line.getKey(),line.getValue());
                        receipts.add(new Purchase(deliveryId,buyer,shopId,line.getKey(),line.getValue(),lineTotals.get(line.getKey()),shop.seller(),shop.ownerEntityId()));
                    }
                }
                try (PreparedStatement audit = c.prepareStatement("INSERT INTO economy_transactions(transaction_type,source_uuid,target_uuid,amount_ac,reason) VALUES('SHOP_CART_PURCHASE',?,?,?,'vanilla-shop-cart')")) {
                    audit.setString(1,buyer.toString()); audit.setString(2,shop.seller().toString()); audit.setLong(3,total); audit.executeUpdate();
                }
                c.commit();
                for (Purchase receipt : receipts) try { purchaseListener.accept(receipt); } catch (RuntimeException ignored) { }
                return List.copyOf(receipts);
            } catch (Exception ex) {
                c.rollback();
                if (ex instanceof SQLException sql) throw sql;
                if (ex instanceof RuntimeException runtime) throw runtime;
                throw new SQLException("No se pudo completar el carrito.", ex);
            } finally { c.setAutoCommit(true); }
        }
    }

    @Override public List<Delivery> pendingDeliveries(UUID buyer) throws SQLException {
        List<Delivery> out = new ArrayList<>();
        try (Connection c=storage.open(); PreparedStatement p=c.prepareStatement("SELECT delivery_uuid,shop_id,item_key,quantity,total_price_ac,created_at FROM npc_market_deliveries WHERE buyer_uuid=? AND delivered=0 ORDER BY created_at")) {
            p.setString(1,buyer.toString());
            try(ResultSet r=p.executeQuery()){while(r.next())out.add(new Delivery(UUID.fromString(r.getString(1)),r.getString(2),r.getString(3),r.getLong(4),r.getLong(5),r.getLong(6)));}
        }
        return List.copyOf(out);
    }

    @Override public List<HistoryEntry> purchaseHistory(UUID buyer, String shopId, int limit) throws SQLException {
        Objects.requireNonNull(buyer); validateShop(shopId);
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("El historial admite entre 1 y 100 registros.");
        List<HistoryEntry> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT delivery_uuid,shop_id,item_key,quantity,total_price_ac,created_at,delivered FROM npc_market_deliveries WHERE buyer_uuid=? AND shop_id=? ORDER BY created_at DESC,rowid DESC LIMIT ?")) {
            p.setString(1, buyer.toString()); p.setString(2, shopId); p.setInt(3, limit);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) out.add(new HistoryEntry(UUID.fromString(r.getString(1)), r.getString(2),
                        r.getString(3), r.getLong(4), r.getLong(5), r.getLong(6), r.getInt(7) != 0));
            }
        }
        return List.copyOf(out);
    }

    @Override public void setFavorite(UUID player, String itemKey, boolean favorite) throws SQLException {
        Objects.requireNonNull(player); validateItem(itemKey);
        try (Connection c = storage.open()) {
            if (favorite) {
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT OR IGNORE INTO npc_market_favorites(player_uuid,item_key,created_at) VALUES(?,?,?)")) {
                    p.setString(1, player.toString()); p.setString(2, itemKey); p.setLong(3, System.currentTimeMillis()); p.executeUpdate();
                }
            } else {
                try (PreparedStatement p = c.prepareStatement("DELETE FROM npc_market_favorites WHERE player_uuid=? AND item_key=?")) {
                    p.setString(1, player.toString()); p.setString(2, itemKey); p.executeUpdate();
                }
            }
        }
    }

    @Override public List<String> favoriteItems(UUID player) throws SQLException {
        Objects.requireNonNull(player);
        List<String> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT item_key FROM npc_market_favorites WHERE player_uuid=? ORDER BY created_at DESC,item_key")) {
            p.setString(1, player.toString());
            try (ResultSet r = p.executeQuery()) { while (r.next()) out.add(r.getString(1)); }
        }
        return List.copyOf(out);
    }

    @Override public void markDelivered(UUID buyer, UUID deliveryId) throws SQLException {
        try(Connection c=storage.open();PreparedStatement p=c.prepareStatement("UPDATE npc_market_deliveries SET delivered=1 WHERE delivery_uuid=? AND buyer_uuid=? AND delivered=0")){
            p.setString(1,deliveryId.toString());p.setString(2,buyer.toString());
            if(p.executeUpdate()!=1)throw new IllegalStateException("Entrega inexistente o ya reclamada.");
        }
    }

    @Override public void releaseDelivery(UUID buyer, UUID deliveryId) throws SQLException {
        try(Connection c=storage.open();PreparedStatement p=c.prepareStatement("UPDATE npc_market_deliveries SET delivered=0 WHERE delivery_uuid=? AND buyer_uuid=? AND delivered=1")){
            p.setString(1,deliveryId.toString());p.setString(2,buyer.toString());
            if(p.executeUpdate()!=1)throw new IllegalStateException("Entrega inexistente o no reclamada.");
        }
    }

    private record Metrics(long demand, long supply) {}
    private Metrics metrics(Connection c, String shopId, String itemKey) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT demand_count,supply_count FROM npc_market_metrics WHERE shop_id=? AND item_key=?")) {
            p.setString(1, shopId); p.setString(2, itemKey);
            try (ResultSet r = p.executeQuery()) { return r.next() ? new Metrics(r.getLong(1), r.getLong(2)) : new Metrics(0, 0); }
        }
    }
    private void recordDemand(Connection c, String shopId, String itemKey, long quantity) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO npc_market_metrics(shop_id,item_key,demand_count,supply_count) VALUES(?,?,?,0) ON CONFLICT(shop_id,item_key) DO UPDATE SET demand_count=demand_count+excluded.demand_count")) {
            p.setString(1, shopId); p.setString(2, itemKey); p.setLong(3, quantity); p.executeUpdate();
        }
    }

    private void ensureAccount(UUID id)throws SQLException{try(Connection c=storage.open()){ensureAccount(c,id);}}
    private void ensureAccount(Connection c,UUID id)throws SQLException{try(PreparedStatement p=c.prepareStatement("INSERT OR IGNORE INTO economy_accounts(uuid,balance_ac) VALUES(?,0)")){p.setString(1,id.toString());p.executeUpdate();}}
    private long stock(String shop,String item)throws SQLException{try(Connection c=storage.open()){return stock(c,shop,item);}}
    private long stock(Connection c,String shop,String item)throws SQLException{try(PreparedStatement p=c.prepareStatement("SELECT quantity FROM shop_stock WHERE shop_id=? AND item_key=?")){p.setString(1,shop);p.setString(2,item);try(ResultSet r=p.executeQuery()){return r.next()?r.getLong(1):0;}}}
    private ShopData shop(String id)throws SQLException{try(Connection c=storage.open()){return shop(c,id);}}
    private ShopData shop(Connection c,String id)throws SQLException{try(PreparedStatement p=c.prepareStatement("SELECT seller_uuid,base_price_ac,target_stock,owner_entity_id FROM npc_market_shops WHERE shop_id=?")){p.setString(1,id);try(ResultSet r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("Tienda desconocida: "+id);return new ShopData(UUID.fromString(r.getString(1)),r.getLong(2),r.getLong(3),r.getString(4));}}}
    private record ShopData(UUID seller,long basePrice,long targetStock,String ownerEntityId){}
    private static void validateShop(String id){if(id==null||!id.matches("[a-z0-9_.:-]{2,96}"))throw new IllegalArgumentException("ID de tienda inválido.");}
    private static void validateItem(String id){if(id==null||!id.matches("[A-Z0-9_]{1,64}"))throw new IllegalArgumentException("Artículo inválido.");}
}
