package com.aetherium.economy.company;

import com.aetherium.economy.service.AccountGuard;
import com.aetherium.economy.storage.SqliteStorage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Empresas de jugadores con tesorería compartida. El dinero de la tesorería cuenta en la integridad como "retenido".
 * Reglas: un jugador pertenece como máximo a una empresa; la tarifa de fundación se destruye (COMPANY_FEE); solo el
 * dueño retira de la tesorería; los gerentes pueden pagar a miembros con un tope por ventana de 24 h (auditado);
 * al disolver, la tesorería vuelve al dueño. Todo cambio de estado/saldo es atómico (una transacción, filas
 * condicionadas), sin crear dinero.
 */
public final class CompanyService {
    public enum Role { OWNER, MANAGER, MEMBER }
    public record Company(long id, String name, UUID owner, long treasuryAc, int members) {}
    public record Member(UUID player, Role role) {}

    public static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 _-]{1,22}[A-Za-z0-9]");
    private static final long WINDOW_MILLIS = 24L * 3_600_000L;

    private final SqliteStorage storage;
    private final long maxBalance, foundingFeeAc, managerPayoutLimit24hAc, inviteMillis;
    private final int maxMembers;
    private final LongSupplier nowMillis;

    public CompanyService(SqliteStorage storage, long maxBalance, long foundingFeeAc, int maxMembers,
                          long managerPayoutLimit24hAc, long inviteMillis, LongSupplier nowMillis) {
        if (foundingFeeAc < 0 || maxMembers < 1 || managerPayoutLimit24hAc < 0 || inviteMillis <= 0)
            throw new IllegalArgumentException("Parámetros inválidos");
        this.storage = storage; this.maxBalance = maxBalance; this.foundingFeeAc = foundingFeeAc; this.maxMembers = maxMembers;
        this.managerPayoutLimit24hAc = managerPayoutLimit24hAc; this.inviteMillis = inviteMillis; this.nowMillis = nowMillis;
    }

    public long foundingFeeAc() { return foundingFeeAc; }

    public long create(UUID owner, String rawName) throws SQLException {
        String name = rawName == null ? "" : rawName.strip();
        if (!NAME.matcher(name).matches()) throw new IllegalArgumentException("Nombre inválido (3-24 caracteres: letras, números, espacio, _ y -)");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, owner);
                if (companyOf(c, owner) != 0) throw new IllegalStateException("Ya perteneces a una empresa");
                if (scalar(c, "SELECT COUNT(*) FROM companies WHERE name_key = ? AND status = 'ACTIVE'", name.toLowerCase(Locale.ROOT)) > 0)
                    throw new IllegalStateException("Ese nombre ya está en uso");
                if (foundingFeeAc > 0 && update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?",
                        foundingFeeAc, owner.toString(), foundingFeeAc) != 1) throw new IllegalStateException("Saldo insuficiente para la tarifa de fundación (" + foundingFeeAc + " AC)");
                long id;
                try (PreparedStatement p = c.prepareStatement("INSERT INTO companies(name, name_key, owner_uuid, treasury_ac, status, created_at) VALUES(?, ?, ?, 0, 'ACTIVE', ?)", java.sql.Statement.RETURN_GENERATED_KEYS)) {
                    p.setString(1, name); p.setString(2, name.toLowerCase(Locale.ROOT)); p.setString(3, owner.toString()); p.setLong(4, nowMillis.getAsLong());
                    p.executeUpdate();
                    try (ResultSet k = p.getGeneratedKeys()) { k.next(); id = k.getLong(1); }
                }
                update(c, "INSERT INTO company_members(company_id, player_uuid, role, joined_at) VALUES(?, ?, 'OWNER', ?)", id, owner.toString(), nowMillis.getAsLong());
                if (foundingFeeAc > 0) AccountGuard.ledger(c, "COMPANY_FEE", owner, null, foundingFeeAc, "company " + id + " founding fee");
                audit(c, id, owner, "CREATE", foundingFeeAc, null);
                c.commit();
                return id;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public void invite(UUID actor, UUID target) throws SQLException {
        if (actor.equals(target)) throw new IllegalArgumentException("No puedes invitarte a ti mismo");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                long id = requireRole(c, actor, Role.MANAGER);
                if (companyOf(c, target) != 0) throw new IllegalStateException("Ese jugador ya pertenece a una empresa");
                if (scalar(c, "SELECT COUNT(*) FROM company_members WHERE company_id = ?", id) >= maxMembers)
                    throw new IllegalStateException("La empresa alcanzó el máximo de miembros (" + maxMembers + ")");
                update(c, "INSERT OR REPLACE INTO company_invites(company_id, player_uuid, expires_at) VALUES(?, ?, ?)", id, target.toString(), nowMillis.getAsLong() + inviteMillis);
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public Company accept(UUID player, String companyName) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, player);
                if (companyOf(c, player) != 0) throw new IllegalStateException("Ya perteneces a una empresa");
                long id = scalar(c, "SELECT id FROM companies WHERE name_key = ? AND status = 'ACTIVE'", companyName == null ? "" : companyName.strip().toLowerCase(Locale.ROOT));
                if (id == 0) throw new IllegalStateException("Esa empresa no existe");
                if (update(c, "DELETE FROM company_invites WHERE company_id = ? AND player_uuid = ? AND expires_at > ?", id, player.toString(), nowMillis.getAsLong()) != 1)
                    throw new IllegalStateException("No tienes una invitación vigente de esa empresa");
                if (scalar(c, "SELECT COUNT(*) FROM company_members WHERE company_id = ?", id) >= maxMembers)
                    throw new IllegalStateException("La empresa alcanzó el máximo de miembros");
                update(c, "INSERT INTO company_members(company_id, player_uuid, role, joined_at) VALUES(?, ?, 'MEMBER', ?)", id, player.toString(), nowMillis.getAsLong());
                audit(c, id, player, "JOIN", 0, null);
                c.commit();
                return info(c, id);
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public void leave(UUID player) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                long id = companyOf(c, player);
                if (id == 0) throw new IllegalStateException("No perteneces a ninguna empresa");
                if (update(c, "DELETE FROM company_members WHERE company_id = ? AND player_uuid = ? AND role <> 'OWNER'", id, player.toString()) != 1)
                    throw new IllegalStateException("El dueño no puede salir: disuelve la empresa");
                audit(c, id, player, "LEAVE", 0, null);
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** El dueño expulsa a cualquiera; un gerente solo a miembros comunes. */
    public void kick(UUID actor, UUID target) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                long id = requireRole(c, actor, Role.MANAGER);
                Role actorRole = roleOf(c, id, actor), targetRole = roleOf(c, id, target);
                if (targetRole == null) throw new IllegalStateException("Ese jugador no es de tu empresa");
                if (targetRole == Role.OWNER || actor.equals(target)) throw new IllegalStateException("No puedes expulsar a ese jugador");
                if (actorRole == Role.MANAGER && targetRole != Role.MEMBER) throw new IllegalStateException("Un gerente solo puede expulsar a miembros comunes");
                update(c, "DELETE FROM company_members WHERE company_id = ? AND player_uuid = ?", id, target.toString());
                audit(c, id, actor, "KICK", 0, target);
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public void setRole(UUID owner, UUID target, Role role) throws SQLException {
        if (role == Role.OWNER) throw new IllegalArgumentException("Rol inválido");
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                long id = requireRole(c, owner, Role.OWNER);
                if (update(c, "UPDATE company_members SET role = ? WHERE company_id = ? AND player_uuid = ? AND role <> 'OWNER'", role.name(), id, target.toString()) != 1)
                    throw new IllegalStateException("Ese jugador no es un miembro cambiable de tu empresa");
                audit(c, id, owner, "ROLE_" + role.name(), 0, target);
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public long deposit(UUID actor, long amount) throws SQLException {
        checkAmount(amount);
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, actor);
                long id = requireRole(c, actor, Role.MEMBER);
                if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac - ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac >= ?", amount, actor.toString(), amount) != 1)
                    throw new IllegalStateException("Saldo insuficiente");
                if (update(c, "UPDATE companies SET treasury_ac = treasury_ac + ? WHERE id = ? AND status = 'ACTIVE' AND treasury_ac <= ?", amount, id, maxBalance - amount) != 1)
                    throw new IllegalStateException("La tesorería superaría el máximo permitido");
                AccountGuard.ledger(c, "COMPANY_DEPOSIT", actor, null, amount, "company " + id + " deposit");
                audit(c, id, actor, "DEPOSIT", amount, null);
                long t = scalar(c, "SELECT treasury_ac FROM companies WHERE id = ?", id);
                c.commit();
                return t;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    public long withdraw(UUID owner, long amount) throws SQLException {
        checkAmount(amount);
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, owner);
                long id = requireRole(c, owner, Role.OWNER);
                takeFromTreasury(c, id, amount);
                credit(c, owner, amount);
                AccountGuard.ledger(c, "COMPANY_WITHDRAW", null, owner, amount, "company " + id + " withdraw");
                audit(c, id, owner, "WITHDRAW", amount, owner);
                long t = scalar(c, "SELECT treasury_ac FROM companies WHERE id = ?", id);
                c.commit();
                return t;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Paga desde la tesorería a un miembro. Los gerentes tienen un tope por 24 h; el dueño no. */
    public void pay(UUID actor, UUID target, long amount) throws SQLException {
        checkAmount(amount);
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, actor);
                AccountGuard.requireActive(c, target);
                long id = requireRole(c, actor, Role.MANAGER);
                if (roleOf(c, id, target) == null) throw new IllegalStateException("Ese jugador no es de tu empresa");
                if (roleOf(c, id, actor) == Role.MANAGER) {
                    long used = scalar(c, "SELECT COALESCE(SUM(amount_ac), 0) FROM company_audit WHERE company_id = ? AND actor_uuid = ? AND kind = 'PAY' AND created_at > ?",
                            id, actor.toString(), nowMillis.getAsLong() - WINDOW_MILLIS);
                    if (used + amount > managerPayoutLimit24hAc)
                        throw new IllegalStateException("Superas tu tope de pagos de 24 h (" + managerPayoutLimit24hAc + " AC; ya usaste " + used + ")");
                }
                takeFromTreasury(c, id, amount);
                credit(c, target, amount);
                AccountGuard.ledger(c, "COMPANY_PAY", null, target, amount, "company " + id + " pay by " + actor);
                audit(c, id, actor, "PAY", amount, target);
                c.commit();
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Disuelve la empresa: la tesorería vuelve al dueño y se borran miembros e invitaciones. */
    public long dissolve(UUID owner) throws SQLException {
        try (Connection c = storage.open()) {
            c.setAutoCommit(false);
            try {
                AccountGuard.requireActive(c, owner);
                long id = requireRole(c, owner, Role.OWNER);
                long treasury = scalar(c, "SELECT treasury_ac FROM companies WHERE id = ?", id);
                if (update(c, "UPDATE companies SET status = 'DISSOLVED', treasury_ac = 0 WHERE id = ? AND status = 'ACTIVE'", id) != 1)
                    throw new IllegalStateException("La empresa ya fue disuelta");
                if (treasury > 0) {
                    credit(c, owner, treasury);
                    AccountGuard.ledger(c, "COMPANY_WITHDRAW", null, owner, treasury, "company " + id + " dissolved");
                }
                update(c, "DELETE FROM company_members WHERE company_id = ?", id);
                update(c, "DELETE FROM company_invites WHERE company_id = ?", id);
                audit(c, id, owner, "DISSOLVE", treasury, owner);
                c.commit();
                return treasury;
            } catch (Exception e) { c.rollback(); throw rethrow(e); } finally { c.setAutoCommit(true); }
        }
    }

    /** Empresa del jugador, o null. */
    public Company of(UUID player) throws SQLException {
        try (Connection c = storage.open()) {
            long id = companyOf(c, player);
            return id == 0 ? null : info(c, id);
        }
    }

    public Role roleIn(UUID player) throws SQLException {
        try (Connection c = storage.open()) {
            long id = companyOf(c, player);
            return id == 0 ? null : roleOf(c, id, player);
        }
    }

    public List<Member> members(UUID player) throws SQLException {
        List<Member> out = new ArrayList<>();
        try (Connection c = storage.open()) {
            long id = companyOf(c, player);
            if (id == 0) throw new IllegalStateException("No perteneces a ninguna empresa");
            try (PreparedStatement p = c.prepareStatement("SELECT player_uuid, role FROM company_members WHERE company_id = ? ORDER BY CASE role WHEN 'OWNER' THEN 0 WHEN 'MANAGER' THEN 1 ELSE 2 END, joined_at")) {
                p.setLong(1, id);
                try (ResultSet r = p.executeQuery()) { while (r.next()) out.add(new Member(UUID.fromString(r.getString(1)), Role.valueOf(r.getString(2)))); }
            }
        }
        return out;
    }

    public List<Company> list(int limit) throws SQLException {
        List<Company> out = new ArrayList<>();
        try (Connection c = storage.open(); PreparedStatement p = c.prepareStatement("SELECT id FROM companies WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT ?")) {
            p.setInt(1, Math.max(1, Math.min(limit, 50)));
            try (ResultSet r = p.executeQuery()) { while (r.next()) out.add(info(c, r.getLong(1))); }
        }
        return out;
    }

    // ---- internos ----
    private void takeFromTreasury(Connection c, long id, long amount) throws SQLException {
        if (update(c, "UPDATE companies SET treasury_ac = treasury_ac - ? WHERE id = ? AND status = 'ACTIVE' AND treasury_ac >= ?", amount, id, amount) != 1)
            throw new IllegalStateException("La tesorería no tiene fondos suficientes");
    }

    private void credit(Connection c, UUID player, long amount) throws SQLException {
        update(c, "INSERT OR IGNORE INTO economy_accounts(uuid, balance_ac) VALUES(?, 0)", player.toString());
        if (update(c, "UPDATE economy_accounts SET balance_ac = balance_ac + ?, updated_at = CURRENT_TIMESTAMP WHERE uuid = ? AND balance_ac <= ?", amount, player.toString(), maxBalance - amount) != 1)
            throw new IllegalStateException("El saldo del destinatario superaría el máximo permitido");
    }

    private void checkAmount(long amount) { if (amount <= 0 || amount > maxBalance) throw new IllegalArgumentException("Monto inválido"); }

    private void audit(Connection c, long company, UUID actor, String kind, long amount, UUID target) throws SQLException {
        update(c, "INSERT INTO company_audit(company_id, actor_uuid, kind, amount_ac, target_uuid, created_at) VALUES(?, ?, ?, ?, ?, ?)",
                company, actor.toString(), kind, amount, target == null ? null : target.toString(), nowMillis.getAsLong());
    }

    private long requireRole(Connection c, UUID player, Role min) throws SQLException {
        long id = companyOf(c, player);
        if (id == 0) throw new IllegalStateException("No perteneces a ninguna empresa");
        Role r = roleOf(c, id, player);
        if (r.ordinal() > min.ordinal()) throw new IllegalStateException("Tu rol en la empresa no permite esta acción");
        return id;
    }

    private static long companyOf(Connection c, UUID player) throws SQLException {
        return scalar(c, "SELECT m.company_id FROM company_members m JOIN companies k ON k.id = m.company_id WHERE m.player_uuid = ? AND k.status = 'ACTIVE'", player.toString());
    }

    private static Role roleOf(Connection c, long company, UUID player) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT role FROM company_members WHERE company_id = ? AND player_uuid = ?")) {
            p.setLong(1, company); p.setString(2, player.toString());
            try (ResultSet r = p.executeQuery()) { return r.next() ? Role.valueOf(r.getString(1)) : null; }
        }
    }

    private Company info(Connection c, long id) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT name, owner_uuid, treasury_ac, (SELECT COUNT(*) FROM company_members WHERE company_id = companies.id) FROM companies WHERE id = ?")) {
            p.setLong(1, id);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) throw new IllegalStateException("La empresa no existe");
                return new Company(id, r.getString(1), UUID.fromString(r.getString(2)), r.getLong(3), r.getInt(4));
            }
        }
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) { for (int i = 0; i < params.length; i++) p.setObject(i + 1, params[i]); return p.executeUpdate(); }
    }
    private static long scalar(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) p.setObject(i + 1, params[i]);
            try (ResultSet r = p.executeQuery()) { return r.next() ? r.getLong(1) : 0L; }
        }
    }
    private static SQLException rethrow(Exception e) throws SQLException {
        if (e instanceof SQLException s) throw s;
        if (e instanceof RuntimeException r) throw r;
        throw new SQLException(e);
    }
}
