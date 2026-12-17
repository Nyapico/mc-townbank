package townbank;

import net.milkbowl.vault2.economy.AccountPermission;
import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.milkbowl.vault2.economy.EconomyResponse.ResponseType;
import org.bukkit.Bukkit;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Towny だけが使う vault2 の経済。
 *
 * <p><b>振り分けが全て。</b> 町・国の口座は {@link AccountStore} が持ち、
 * それ以外（プレイヤー）は vault1 にそのまま委譲する。
 * つまりプレイヤーの所持金はこのクラスを素通りして ExcellentEconomy が処理する。
 *
 * <p>vault1 への委譲は {@code net.milkbowl.vault.economy.Economy}（別のクラス）を呼ぶので、
 * 自分自身を呼び戻す経路は無い。
 */
public final class Vault2Bridge implements Economy {

    private final Logger log;
    private final AccountStore store;
    private final net.milkbowl.vault.economy.Economy legacy;
    private final String townPrefix;
    private final String nationPrefix;
    private final boolean logTx;

    public Vault2Bridge(Logger log, AccountStore store, net.milkbowl.vault.economy.Economy legacy,
                        String townPrefix, String nationPrefix, boolean logTx) {
        this.log = log;
        this.store = store;
        this.legacy = legacy;
        this.townPrefix = townPrefix;
        this.nationPrefix = nationPrefix;
        this.logTx = logTx;
    }

    /** 名前を見て「町・国の口座」かどうか。名前が手に入る場面でだけ使える。 */
    private boolean isGovernmentName(String name) {
        return name != null && (name.startsWith(this.townPrefix) || name.startsWith(this.nationPrefix));
    }

    /** UUID だけで判定する。deposit/withdraw は名前が渡ってこないのでこちらを使う。 */
    private boolean managed(UUID id) {
        return this.store.isManaged(id);
    }

    private org.bukkit.OfflinePlayer player(UUID id) {
        return Bukkit.getOfflinePlayer(id);
    }

    private static EconomyResponse ok(BigDecimal amount, BigDecimal balance) {
        return new EconomyResponse(amount, balance, ResponseType.SUCCESS, null);
    }

    private static EconomyResponse ng(BigDecimal amount, BigDecimal balance, String msg) {
        return new EconomyResponse(amount, balance, ResponseType.FAILURE, msg);
    }

    // ------------------------------------------------------------------
    // 基本情報
    // ------------------------------------------------------------------

    @Override public boolean isEnabled() { return true; }

    @Override public String getName() { return "townbank"; }

    @Override public boolean hasSharedAccountSupport() { return false; }

    @Override public boolean hasMultiCurrencySupport() { return false; }

    @Override public int fractionalDigits(String pluginName) { return 2; }

    @Override public String format(BigDecimal amount) { return this.legacy.format(amount.doubleValue()); }

    @Override public String format(String pluginName, BigDecimal amount) { return format(amount); }

    @Override public String format(BigDecimal amount, String currency) { return format(amount); }

    @Override public String format(String pluginName, BigDecimal amount, String currency) { return format(amount); }

    @Override public boolean hasCurrency(String currency) { return true; }

    @Override public String getDefaultCurrency(String pluginName) { return this.legacy.currencyNameSingular(); }

    @Override public String defaultCurrencyNamePlural(String pluginName) { return this.legacy.currencyNamePlural(); }

    @Override public String defaultCurrencyNameSingular(String pluginName) { return this.legacy.currencyNameSingular(); }

    @Override public Collection<String> currencies() { return List.of(this.legacy.currencyNameSingular()); }

    // ------------------------------------------------------------------
    // 口座の作成・照会
    // ------------------------------------------------------------------

    @Override
    public boolean createAccount(UUID accountID, String name) {
        if (isGovernmentName(name)) {
            boolean made = this.store.create(accountID, name);
            if (made && this.logTx) {
                this.log.info("口座を作成: " + name);
            }
            return true;
        }
        return this.legacy.createPlayerAccount(player(accountID));
    }

    @Override
    public boolean createAccount(UUID accountID, String name, boolean player) {
        return createAccount(accountID, name);
    }

    @Override
    public boolean createAccount(UUID accountID, String name, String worldName) {
        return createAccount(accountID, name);
    }

    @Override
    public boolean createAccount(UUID accountID, String name, String worldName, boolean player) {
        return createAccount(accountID, name);
    }

    @Override public Map<UUID, String> getUUIDNameMap() { return this.store.all(); }

    @Override public Optional<String> getAccountName(UUID accountID) { return this.store.nameOf(accountID); }

    @Override
    public boolean hasAccount(UUID accountID) {
        return managed(accountID) || this.legacy.hasAccount(player(accountID));
    }

    @Override
    public boolean hasAccount(UUID accountID, String name) {
        // Towny はここで町の名前を渡してくる。名前が分かる唯一の入口なので、
        // 見かけた時点で帳簿に登録しておく。以降 UUID だけでも振り分けられる。
        if (isGovernmentName(name)) {
            this.store.create(accountID, name);
            return true;
        }
        return hasAccount(accountID);
    }

    @Override
    public boolean renameAccount(UUID accountID, String name) {
        if (managed(accountID)) {
            this.store.rename(accountID, name);
            return true;
        }
        return false;
    }

    @Override
    public boolean renameAccount(String pluginName, UUID accountID, String name) {
        return renameAccount(accountID, name);
    }

    @Override
    public boolean deleteAccount(String pluginName, UUID accountID) {
        if (managed(accountID)) {
            this.store.delete(accountID);
            return true;
        }
        return false;
    }

    @Override
    public boolean accountSupportsCurrency(String pluginName, UUID accountID, String currency) {
        return true;
    }

    @Override
    public boolean accountSupportsCurrency(String pluginName, UUID accountID, String currency, String world) {
        return true;
    }

    // ------------------------------------------------------------------
    // 残高
    // ------------------------------------------------------------------

    @Override
    public BigDecimal getBalance(String pluginName, UUID accountID) {
        if (managed(accountID)) {
            return this.store.balance(accountID);
        }
        return BigDecimal.valueOf(this.legacy.getBalance(player(accountID)));
    }

    @Override
    public BigDecimal getBalance(String pluginName, UUID accountID, String world) {
        return getBalance(pluginName, accountID);
    }

    @Override
    public BigDecimal getBalance(String pluginName, UUID accountID, String world, String currency) {
        return getBalance(pluginName, accountID);
    }

    @Override
    public boolean has(String pluginName, UUID accountID, BigDecimal amount) {
        return getBalance(pluginName, accountID).compareTo(amount) >= 0;
    }

    @Override
    public boolean has(String pluginName, UUID accountID, String world, BigDecimal amount) {
        return has(pluginName, accountID, amount);
    }

    @Override
    public boolean has(String pluginName, UUID accountID, String world, String currency, BigDecimal amount) {
        return has(pluginName, accountID, amount);
    }

    // ------------------------------------------------------------------
    // 入出金
    // ------------------------------------------------------------------

    @Override
    public EconomyResponse withdraw(String pluginName, UUID accountID, BigDecimal amount) {
        if (amount.signum() < 0) {
            return ng(amount, getBalance(pluginName, accountID), "負の金額は引き出せません");
        }
        if (managed(accountID)) {
            BigDecimal cur = this.store.balance(accountID);
            if (cur.compareTo(amount) < 0) {
                return ng(amount, cur, "残高不足");
            }
            BigDecimal now = cur.subtract(amount);
            this.store.setBalance(accountID, this.store.nameOf(accountID).orElse("?"), now);
            if (this.logTx) {
                this.log.info("出金 " + this.store.nameOf(accountID).orElse("?") + " -" + amount + " → " + now);
            }
            return ok(amount, now);
        }
        net.milkbowl.vault.economy.EconomyResponse r =
                this.legacy.withdrawPlayer(player(accountID), amount.doubleValue());
        return convert(r, amount);
    }

    @Override
    public EconomyResponse withdraw(String pluginName, UUID accountID, String world, BigDecimal amount) {
        return withdraw(pluginName, accountID, amount);
    }

    @Override
    public EconomyResponse withdraw(String pluginName, UUID accountID, String world, String currency, BigDecimal amount) {
        return withdraw(pluginName, accountID, amount);
    }

    @Override
    public EconomyResponse deposit(String pluginName, UUID accountID, BigDecimal amount) {
        if (amount.signum() < 0) {
            return ng(amount, getBalance(pluginName, accountID), "負の金額は預けられません");
        }
        if (managed(accountID)) {
            BigDecimal now = this.store.balance(accountID).add(amount);
            this.store.setBalance(accountID, this.store.nameOf(accountID).orElse("?"), now);
            if (this.logTx) {
                this.log.info("入金 " + this.store.nameOf(accountID).orElse("?") + " +" + amount + " → " + now);
            }
            return ok(amount, now);
        }
        net.milkbowl.vault.economy.EconomyResponse r =
                this.legacy.depositPlayer(player(accountID), amount.doubleValue());
        return convert(r, amount);
    }

    @Override
    public EconomyResponse deposit(String pluginName, UUID accountID, String world, BigDecimal amount) {
        return deposit(pluginName, accountID, amount);
    }

    @Override
    public EconomyResponse deposit(String pluginName, UUID accountID, String world, String currency, BigDecimal amount) {
        return deposit(pluginName, accountID, amount);
    }

    private static EconomyResponse convert(net.milkbowl.vault.economy.EconomyResponse r, BigDecimal amount) {
        BigDecimal bal = BigDecimal.valueOf(r.balance);
        return r.transactionSuccess()
                ? ok(amount, bal)
                : ng(amount, bal, r.errorMessage);
    }

    // ------------------------------------------------------------------
    // 共有口座 — 使わない。hasSharedAccountSupport() が false なので
    // Towny からは呼ばれないが、インターフェースの都合で実装だけ置く。
    // ------------------------------------------------------------------

    @Override public boolean createSharedAccount(String p, UUID id, String name, UUID owner) { return false; }

    @Override public boolean isAccountOwner(String p, UUID id, UUID uuid) { return false; }

    @Override public boolean setOwner(String p, UUID id, UUID uuid) { return false; }

    @Override public boolean isAccountMember(String p, UUID id, UUID uuid) { return false; }

    @Override public boolean addAccountMember(String p, UUID id, UUID uuid) { return false; }

    @Override public boolean addAccountMember(String p, UUID id, UUID uuid, AccountPermission... perms) { return false; }

    @Override public boolean removeAccountMember(String p, UUID id, UUID uuid) { return false; }

    @Override public boolean hasAccountPermission(String p, UUID id, UUID uuid, AccountPermission perm) { return false; }

    @Override public boolean updateAccountPermission(String p, UUID id, UUID uuid, AccountPermission perm, boolean v) { return false; }
}
