package townbank;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Town;
import net.milkbowl.vault2.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

/**
 * Towny の町・国の口座だけを引き受ける vault2 経済を登録する。
 *
 * <p>登録は <b>Towny より先</b>に行わなければならない（plugin.yml の loadbefore）。
 * Towny は onEnable の setupEconomy で vault2 のサービスを1回だけ探しに来るので、
 * その時点で登録されていないと拾われず、黙って Vault へ落ちる。
 */
public final class TownBankMain extends JavaPlugin {

    private AccountStore store;
    private Vault2Bridge bridge;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        FileConfiguration c = getConfig();

        // 委譲先の vault1 経済（ExcellentEconomy）。これが無ければ何もできない。
        RegisteredServiceProvider<net.milkbowl.vault.economy.Economy> rsp =
                getServer().getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
        if (rsp == null || rsp.getProvider() == null) {
            getLogger().severe("vault1 の経済が見つかりません。プレイヤーの口座を委譲できないので無効化します");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        net.milkbowl.vault.economy.Economy legacy = rsp.getProvider();
        getLogger().info("委譲先の経済: " + legacy.getName());

        String host = c.getString("database.host", "");
        if (host.isBlank()) {
            getLogger().severe("config.yml の database.host が空です。無効化します");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.store = new AccountStore(
                getLogger(), host, c.getInt("database.port", 3306),
                c.getString("database.database", ""), c.getString("database.username", ""),
                c.getString("database.password", ""), c.getString("database.table", "townbank_accounts"));
        try {
            this.store.init();
        } catch (SQLException e) {
            getLogger().severe("口座テーブルを用意できません: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.bridge = new Vault2Bridge(
                getLogger(), this.store, legacy,
                c.getString("accounts.town-prefix", "town-"),
                c.getString("accounts.nation-prefix", "nation-"),
                c.getBoolean("logging.transactions", true));

        getServer().getServicesManager().register(Economy.class, this.bridge, this, ServicePriority.Normal);
        getLogger().info("vault2 の経済として登録しました（町・国の口座のみ担当）");

        if (c.getBoolean("accounts.preload-from-towny", true)) {
            // Towny はまだ有効化されていない（loadbefore なので）。
            // 全プラグインが揃う最初のティックまで待ってから読む。
            getServer().getScheduler().runTask(this, this::preload);
        }
    }

    /**
     * Towny の全町・全国の口座を先に登録しておく。
     *
     * <p>{@code deposit} には口座名が渡ってこないので、UUID だけで
     * 「町の口座か、プレイヤーか」を判断しなければならない。
     * 先に登録しておけば、Towny が createAccount を呼ばずにいきなり
     * 入出金してきても取り違えない。
     */
    private void preload() {
        if (getServer().getPluginManager().getPlugin("Towny") == null) {
            getLogger().warning("Towny が居ないので事前読み込みを飛ばします");
            return;
        }
        String tp = getConfig().getString("accounts.town-prefix", "town-");
        String np = getConfig().getString("accounts.nation-prefix", "nation-");
        int n = 0;
        for (Town t : TownyAPI.getInstance().getTowns()) {
            if (this.store.create(t.getUUID(), tp + t.getName())) {
                n++;
            }
        }
        for (Nation na : TownyAPI.getInstance().getNations()) {
            if (this.store.create(na.getUUID(), np + na.getName())) {
                n++;
            }
        }
        getLogger().info("Towny から口座を事前登録: 新規 " + n + " 件 / 合計 " + this.store.all().size() + " 件");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (this.store == null) {
            sender.sendMessage("townbank は無効です");
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase() : "status";
        switch (sub) {
            case "status" -> {
                sender.sendMessage("口座 " + this.store.all().size() + " 件");
                RegisteredServiceProvider<Economy> me =
                        getServer().getServicesManager().getRegistration(Economy.class);
                sender.sendMessage("vault2 の現提供者: "
                        + (me != null ? me.getProvider().getName() : "（無し）"));
            }
            case "list" -> {
                int shown = 0;
                for (Map.Entry<UUID, String> e : this.store.all().entrySet()) {
                    BigDecimal b = this.store.balance(e.getKey());
                    if (b.signum() == 0) {
                        continue;
                    }
                    sender.sendMessage("  " + e.getValue() + " : " + b);
                    if (++shown >= 40) {
                        sender.sendMessage("  … 以下略");
                        break;
                    }
                }
                if (shown == 0) {
                    sender.sendMessage("残高のある口座はありません");
                }
            }
            default -> sender.sendMessage("/townbank <status|list>");
        }
        return true;
    }
}
