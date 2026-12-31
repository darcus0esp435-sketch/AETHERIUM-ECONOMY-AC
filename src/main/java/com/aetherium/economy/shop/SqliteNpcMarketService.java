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

    public void initialize() throws SQLException {
        try (Connection c = storage.open(); var s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_shops (shop_id TEXT PRIMARY KEY, seller_uuid TEXT NOT NULL, owner_entity_id TEXT NOT NULL DEFAULT '', base_price_ac INTEGER NOT NULL CHECK(base_price_ac>0), target_stock INTEGER NOT NULL CHECK(target_stock>0))");
            try { s.executeUpdate("ALTER TABLE npc_market_shops ADD COLUMN owner_entity_id TEXT NOT NULL DEFAULT ''"); } catch (SQLException ignored) { /* column already exists on new schema */ }
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_item_prices (shop_id TEXT NOT NULL, item_key TEXT NOT NULL, base_price_ac INTEGER NOT NULL CHECK(base_price_ac>0), PRIMARY KEY(shop_id,item_key))");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_metrics (shop_id TEXT NOT NULL, item_key TEXT NOT NULL, demand_count INTEGER NOT NULL DEFAULT 0, supply_count INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(shop_id,item_key))");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS npc_market_deliveries (delivery_uuid TEXT PRIMARY KEY, buyer_uuid TEXT NOT NULL, shop_id TEXT NOT NULL, item_key TEXT NOT NULL, quantity INTEGER NOT NULL CHECK(quantity>0), total_price_ac INTEGER NOT NULL CHECK(total_price_ac>0), created_at INTEGER NOT NULL, delivered INTEGER NOT NULL DEFAULT 0)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_npc_market_deliveries_buyer ON npc_market_deliveries(buyer_uuid,delivered,created_at)");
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

    @Override public void initializeCatalog(String shopId, java.util.Map<String, Long> basePrices, long initialStock) throws SQLException {
        validateShop(shopId);
        Objects.requireNonNull(basePrices);
        if (initialStock < 0) throw new IllegalArgumentException("El stock inicial no puede ser negativo.");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                shop(c, shopId);
                try (PreparedStatement stock = c.prepareStatement(
                            "INSERT OR IGNORE INTO shop_stock(shop_id,item_key,quantity,updated_at) VALUES(?,?,?,?)");
                     PreparedStatement price = c.prepareStatement(
                            "INSERT INTO npc_market_item_prices(shop_id,item_key,base_price_ac) VALUES(?,?,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET base_price_ac=excluded.base_price_ac");
                     PreparedStatement metrics = c.prepareStatement(
                            "INSERT OR IGNORE INTO npc_market_metrics(shop_id,item_key,demand_count,supply_count) VALUES(?,?,0,0)")) {
                    long now = System.currentTimeMillis();
                    for (var entry : basePrices.entrySet()) {
                        String item = entry.getKey();
                        Long base = entry.getValue();
                        validateItem(item);
                        if (base == null || base <= 0) throw new IllegalArgumentException("Precio base inválido para " + item + ".");
                        stock.setString(1, shopId); stock.setString(2, item); stock.setLong(3, initialStock); stock.setLong(4, now); stock.addBatch();
                        price.setString(1, shopId); price.setString(2, item); price.setLong(3, base); price.addBatch();
                        metrics.setString(1, shopId); metrics.setString(2, item); metrics.addBatch();
                    }
                    stock.executeBatch(); price.executeBatch(); metrics.executeBatch();
                }
                c.commit();
            } catch (Exception ex) {
                c.rollback();
                if (ex instanceof SQLException sql) throw sql;
                if (ex instanceof RuntimeException runtime) throw runtime;
                throw new SQLException("No se pudo inicializar el catálogo.", ex);
            } finally { c.setAutoCommit(true); }
        }
    }

    @Override public void setItemBasePrice(String shopId, String itemKey, long basePriceAc) throws SQLException {
        validateShop(shopId); validateItem(itemKey);
        if (basePriceAc <= 0) throw new IllegalArgumentException("El precio base debe ser positivo.");
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO npc_market_item_prices(shop_id,item_key,base_price_ac) VALUES(?,?,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET base_price_ac=excluded.base_price_ac")) {
            p.setString(1, shopId); p.setString(2, itemKey); p.setLong(3, basePriceAc); p.executeUpdate();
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

    @Override public List<ShopInfo> shops() throws SQLException {
        List<ShopInfo> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement(
                "SELECT shop_id,seller_uuid,owner_entity_id,base_price_ac,target_stock FROM npc_market_shops ORDER BY shop_id");
             ResultSet r = p.executeQuery()) {
            while (r.next()) out.add(new ShopInfo(r.getString(1), UUID.fromString(r.getString(2)),
                    r.getString(3), r.getLong(4), r.getLong(5)));
        }
        return List.copyOf(out);
    }

    @Override public void restock(String shopId, String itemKey, long quantity) throws SQLException {
        validateShop(shopId); validateItem(itemKey);
        if (quantity <= 0) throw new IllegalArgumentException("La reposición debe ser positiva.");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                shop(c, shopId);
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO shop_stock(shop_id,item_key,quantity,updated_at) VALUES(?,?,?,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET quantity=quantity+excluded.quantity,updated_at=excluded.updated_at")) {
                    p.setString(1, shopId); p.setString(2, itemKey); p.setLong(3, quantity);
                    p.setLong(4, System.currentTimeMillis()); p.executeUpdate();
                }
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO npc_market_metrics(shop_id,item_key,demand_count,supply_count) VALUES(?,?,0,?) ON CONFLICT(shop_id,item_key) DO UPDATE SET supply_count=supply_count+excluded.supply_count")) {
                    p.setString(1, shopId); p.setString(2, itemKey); p.setLong(3, quantity); p.executeUpdate();
                }
                c.commit();
            } catch (Exception ex) {
                c.rollback();
                if (ex instanceof SQLException sql) throw sql;
                if (ex instanceof RuntimeException runtime) throw runtime;
                throw new SQLException("No se pudo reponer el mercado.", ex);
            } finally { c.setAutoCommit(true); }
        }
    }

    @Override public Quote quote(String shopId, String itemKey, long quantity) throws SQLException {
        if (quantity <= 0) throw new IllegalArgumentException("La cantidad debe ser positiva.");
        ShopData shop = shop(shopId);
        long stock = stock(shopId, itemKey);
        if (stock < quantity) throw new IllegalStateException("Stock insuficiente.");
        Metrics metrics;
        try (Connection c = storage.open()) { metrics = metrics(c, shopId, itemKey); }
        long unit = pricing.calculatePrice(new ShopPricingService.MarketSnapshot(itemBasePrice(shopId, itemKey, shop.basePrice()), stock,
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
                long unit = pricing.calculatePrice(new ShopPricingService.MarketSnapshot(itemBasePrice(c, shopId, itemKey, shop.basePrice()), currentStock,
                        shop.targetStock(), marketMetrics.demand(), marketMetrics.supply(), minMultiplier, maxMultiplier));
                long total = Math.multiplyExact(unit, quantity);
                ensureAccount(c, buyer);
                ensureAccount(c, shop.seller());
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

    @Override public List<Delivery> pendingDeliveries(UUID buyer) throws SQLException {
        List<Delivery> out = new ArrayList<>();
        try (Connection c=storage.open(); PreparedStatement p=c.prepareStatement("SELECT delivery_uuid,shop_id,item_key,quantity,total_price_ac,created_at FROM npc_market_deliveries WHERE buyer_uuid=? AND delivered=0 ORDER BY created_at")) {
            p.setString(1,buyer.toString());
            try(ResultSet r=p.executeQuery()){while(r.next())out.add(new Delivery(UUID.fromString(r.getString(1)),r.getString(2),r.getString(3),r.getLong(4),r.getLong(5),r.getLong(6)));}
        }
        return List.copyOf(out);
    }

    @Override public void markDelivered(UUID buyer, UUID deliveryId) throws SQLException {
        try(Connection c=storage.open();PreparedStatement p=c.prepareStatement("UPDATE npc_market_deliveries SET delivered=1 WHERE delivery_uuid=? AND buyer_uuid=? AND delivered=0")){
            p.setString(1,deliveryId.toString());p.setString(2,buyer.toString());
            if(p.executeUpdate()!=1)throw new IllegalStateException("Entrega inexistente o ya reclamada.");
        }
    }

    private long itemBasePrice(String shopId, String itemKey, long fallback) throws SQLException {
        try (Connection c = storage.open()) { return itemBasePrice(c, shopId, itemKey, fallback); }
    }
    private long itemBasePrice(Connection c, String shopId, String itemKey, long fallback) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT base_price_ac FROM npc_market_item_prices WHERE shop_id=? AND item_key=?")) {
            p.setString(1, shopId); p.setString(2, itemKey);
            try (ResultSet r = p.executeQuery()) { return r.next() ? r.getLong(1) : fallback; }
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
