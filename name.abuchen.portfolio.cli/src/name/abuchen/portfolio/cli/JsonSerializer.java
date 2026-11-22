package name.abuchen.portfolio.cli;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import name.abuchen.portfolio.checks.Issue;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.PortfolioFileService.SaveResult;
import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.CostMethod;
import name.abuchen.portfolio.model.LatestSecurityPrice;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.SaveFlag;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.Transaction;
import name.abuchen.portfolio.model.TransactionPair;
import name.abuchen.portfolio.model.Watchlist;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.snapshot.AssetPosition;
import name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot;
import name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.CategoryType;
import name.abuchen.portfolio.snapshot.ClientSnapshot;
import name.abuchen.portfolio.snapshot.trades.Trade;

/**
 * Deterministic JSON serializers for Portfolio Performance domain objects and
 * calculation outputs.
 */
@SuppressWarnings("nls")
public final class JsonSerializer
{
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private JsonSerializer()
    {
    }

    public static <T> JsonObject envelope(Collection<T> items, Function<T, JsonElement> mapper)
    {
        JsonArray array = new JsonArray();
        for (T item : items)
            array.add(mapper.apply(item));
        JsonObject root = new JsonObject();
        root.add("items", array);
        return root;
    }

    public static JsonObject money(Money money)
    {
        JsonObject json = new JsonObject();
        json.addProperty("value", ValueParser.toDecimal(money.getAmount(), Values.Money.precision()));
        json.addProperty("currency", money.getCurrencyCode());
        return json;
    }

    public static JsonObject money(long amount, String currencyCode)
    {
        return money(Money.of(currencyCode, amount));
    }

    public static JsonElement decimal(long scaled, int precision)
    {
        BigDecimal bd = BigDecimal.valueOf(scaled, precision).stripTrailingZeros();
        if (bd.scale() < 0)
            bd = bd.setScale(0, RoundingMode.UNNECESSARY);
        return new JsonPrimitive(bd);
    }

    public static JsonElement ratio(double value)
    {
        if (!Double.isFinite(value))
            return JsonNull.INSTANCE;
        double normalized = Math.abs(value) < 1e-12 ? 0d : value;
        return new JsonPrimitive(BigDecimal.valueOf(normalized));
    }

    public static JsonObject saveResult(SaveResult result)
    {
        JsonObject json = new JsonObject();
        json.addProperty("file", result.path().toString());
        json.addProperty("format", result.format().getCliName());
        json.add("saveFlags", saveFlags(result.saveFlags()));
        if (result.backupPath() != null)
            json.addProperty("backupFile", result.backupPath().toString());
        return json;
    }

    public static JsonArray saveFlags(Set<SaveFlag> flags)
    {
        JsonArray arr = new JsonArray();
        flags.stream().sorted(Comparator.comparing(Enum::name)).forEach(f -> arr.add(f.name()));
        return arr;
    }

    public static JsonObject clientInfo(LoadedPortfolio loaded)
    {
        Client client = loaded.client();
        JsonObject json = new JsonObject();
        json.addProperty("file", loaded.path().toString());
        json.addProperty("format", loaded.format().getCliName());
        json.addProperty("binary", loaded.format().isBinary());
        json.addProperty("encrypted", loaded.format().isEncrypted());
        json.add("saveFlags", saveFlags(loaded.saveFlags()));
        json.addProperty("fileVersion", client.getFileVersionAfterRead());
        json.addProperty("currentVersion", Client.CURRENT_VERSION);
        json.addProperty("baseCurrency", client.getBaseCurrency());

        int accountTxCount = client.getAccounts().stream().mapToInt(a -> a.getTransactions().size()).sum();
        int portfolioTxCount = client.getPortfolios().stream().mapToInt(p -> p.getTransactions().size()).sum();
        int totalPrices = client.getSecurities().stream().mapToInt(s -> s.getPrices().size()).sum();

        JsonObject counts = new JsonObject();
        counts.addProperty("accounts", client.getAccounts().size());
        counts.addProperty("portfolios", client.getPortfolios().size());
        counts.addProperty("securities", client.getSecurities().size());
        counts.addProperty("accountTransactions", accountTxCount);
        counts.addProperty("portfolioTransactions", portfolioTxCount);
        counts.addProperty("deduplicatedTransactions", client.getAllTransactions().size());
        counts.addProperty("historicalPrices", totalPrices);
        counts.addProperty("taxonomies", client.getTaxonomies().size());
        counts.addProperty("watchlists", client.getWatchlists().size());
        counts.addProperty("investmentPlans", client.getPlans().size());
        counts.addProperty("dashboards", client.getDashboards().count());
        json.add("counts", counts);

        List<TransactionPair<?>> allTx = client.getAllTransactions();
        if (!allTx.isEmpty())
        {
            LocalDate earliest = allTx.stream().map(tp -> tp.getTransaction().getDateTime().toLocalDate())
                            .min(LocalDate::compareTo).orElse(null);
            LocalDate latest = allTx.stream().map(tp -> tp.getTransaction().getDateTime().toLocalDate())
                            .max(LocalDate::compareTo).orElse(null);
            JsonObject range = new JsonObject();
            if (earliest != null)
                range.addProperty("earliestTransaction", earliest.toString());
            if (latest != null)
                range.addProperty("latestTransaction", latest.toString());
            json.add("dateRange", range);
        }

        return json;
    }

    public static JsonObject account(Account account, LocalDate asOfDate)
    {
        JsonObject json = new JsonObject();
        json.addProperty("uuid", account.getUUID());
        json.addProperty("name", account.getName());
        json.addProperty("currencyCode", account.getCurrencyCode());
        json.addProperty("retired", account.isRetired());
        if (account.getNote() != null)
            json.addProperty("note", account.getNote());
        json.addProperty("transactionCount", account.getTransactions().size());
        if (asOfDate != null)
        {
            long balance = account.getCurrentAmount(asOfDate.plusDays(1).atStartOfDay());
            json.add("balance", money(balance, account.getCurrencyCode()));
            json.addProperty("balanceDate", asOfDate.toString());
        }
        return json;
    }

    public static JsonObject portfolio(Portfolio portfolio)
    {
        JsonObject json = new JsonObject();
        json.addProperty("uuid", portfolio.getUUID());
        json.addProperty("name", portfolio.getName());
        json.addProperty("retired", portfolio.isRetired());
        if (portfolio.getReferenceAccount() != null)
        {
            json.addProperty("referenceAccountUuid", portfolio.getReferenceAccount().getUUID());
            json.addProperty("referenceAccountName", portfolio.getReferenceAccount().getName());
        }
        if (portfolio.getNote() != null)
            json.addProperty("note", portfolio.getNote());
        json.addProperty("transactionCount", portfolio.getTransactions().size());
        return json;
    }

    public static JsonObject security(Security security)
    {
        JsonObject json = new JsonObject();
        json.addProperty("uuid", security.getUUID());
        json.addProperty("name", security.getName());
        if (security.getCurrencyCode() != null)
            json.addProperty("currencyCode", security.getCurrencyCode());
        if (security.getTargetCurrencyCode() != null)
            json.addProperty("targetCurrencyCode", security.getTargetCurrencyCode());
        if (security.getIsin() != null)
            json.addProperty("isin", security.getIsin());
        if (security.getWkn() != null)
            json.addProperty("wkn", security.getWkn());
        if (security.getTickerSymbol() != null)
            json.addProperty("tickerSymbol", security.getTickerSymbol());
        if (security.getNote() != null)
            json.addProperty("note", security.getNote());
        if (security.getFeed() != null)
            json.addProperty("feed", security.getFeed());
        if (security.getFeedURL() != null)
            json.addProperty("feedUrl", security.getFeedURL());
        json.addProperty("retired", security.isRetired());
        json.addProperty("priceCount", security.getPrices().size());

        LatestSecurityPrice latest = security.getLatest();
        if (latest != null && latest.getDate() != null)
        {
            json.add("latestPrice", price(latest, security.getCurrencyCode()));
        }
        else if (!security.getPrices().isEmpty())
        {
            SecurityPrice last = security.getPrices().get(security.getPrices().size() - 1);
            json.add("lastHistoricalPrice", price(last, security.getCurrencyCode()));
        }

        return json;
    }

    public static JsonObject watchlist(Watchlist watchlist)
    {
        JsonObject json = new JsonObject();
        json.addProperty("name", watchlist.getName());
        json.addProperty("securityCount", watchlist.getSecurities().size());

        JsonArray secUuids = new JsonArray();
        JsonArray securities = new JsonArray();
        for (Security s : watchlist.getSecurities())
        {
            secUuids.add(s.getUUID());
            JsonObject sj = new JsonObject();
            sj.addProperty("uuid", s.getUUID());
            sj.addProperty("name", s.getName());
            if (s.getCurrencyCode() != null)
                sj.addProperty("currencyCode", s.getCurrencyCode());
            if (s.getIsin() != null)
                sj.addProperty("isin", s.getIsin());
            if (s.getWkn() != null)
                sj.addProperty("wkn", s.getWkn());
            if (s.getTickerSymbol() != null)
                sj.addProperty("tickerSymbol", s.getTickerSymbol());
            sj.addProperty("retired", s.isRetired());
            securities.add(sj);
        }
        json.add("securityUuids", secUuids);
        json.add("securities", securities);
        return json;
    }

    public static JsonObject price(SecurityPrice price, String currencyCode)
    {
        JsonObject json = new JsonObject();
        if (price.getDate() != null)
            json.addProperty("date", price.getDate().toString());
        json.add("value", decimal(price.getValue(), Values.Quote.precision()));
        if (currencyCode != null)
            json.addProperty("currency", currencyCode);
        if (price instanceof LatestSecurityPrice latest)
        {
            if (latest.getHigh() != LatestSecurityPrice.NOT_AVAILABLE)
                json.add("high", decimal(latest.getHigh(), Values.Quote.precision()));
            if (latest.getLow() != LatestSecurityPrice.NOT_AVAILABLE)
                json.add("low", decimal(latest.getLow(), Values.Quote.precision()));
            if (latest.getVolume() != LatestSecurityPrice.NOT_AVAILABLE)
                json.addProperty("volume", latest.getVolume());
        }
        return json;
    }

    public static JsonObject transaction(TransactionPair<?> pair)
    {
        Transaction tx = pair.getTransaction();
        JsonObject json = new JsonObject();
        json.addProperty("uuid", tx.getUUID());
        json.addProperty("dateTime", tx.getDateTime().format(DATE_TIME));

        if (pair.getOwner() instanceof Portfolio p && tx instanceof PortfolioTransaction ptx)
        {
            json.addProperty("ownerType", "portfolio");
            json.addProperty("ownerUuid", p.getUUID());
            json.addProperty("ownerName", p.getName());
            json.addProperty("type", ptx.getType().name());
        }
        else if (pair.getOwner() instanceof Account a && tx instanceof AccountTransaction atx)
        {
            json.addProperty("ownerType", "account");
            json.addProperty("ownerUuid", a.getUUID());
            json.addProperty("ownerName", a.getName());
            json.addProperty("type", atx.getType().name());
            if (atx.getExDate() != null)
                json.addProperty("exDate", atx.getExDate().format(DATE_TIME));
        }

        json.add("amount", money(tx.getAmount(), tx.getCurrencyCode()));

        if (tx.getShares() != 0)
            json.add("shares", decimal(tx.getShares(), Values.Share.precision()));

        if (tx.getSecurity() != null)
        {
            json.addProperty("securityUuid", tx.getSecurity().getUUID());
            json.addProperty("securityName", tx.getSecurity().getName());
            if (tx.getSecurity().getIsin() != null)
                json.addProperty("securityIsin", tx.getSecurity().getIsin());
        }

        if (tx.getCrossEntry() != null)
        {
            var crossOwner = tx.getCrossEntry().getCrossOwner(tx);
            var crossTx = tx.getCrossEntry().getCrossTransaction(tx);
            if (crossOwner != null)
            {
                json.addProperty("counterpartyUuid", crossOwner.getUUID());
                json.addProperty("counterpartyName", crossOwner.toString());
            }
            if (crossTx != null)
                json.addProperty("counterpartyTransactionUuid", crossTx.getUUID());
        }

        JsonArray units = new JsonArray();
        tx.getUnits().forEach(unit -> {
            JsonObject u = new JsonObject();
            u.addProperty("type", unit.getType().name());
            u.add("amount", money(unit.getAmount()));
            if (unit.getForex() != null)
                u.add("forex", money(unit.getForex()));
            if (unit.getExchangeRate() != null)
                u.add("exchangeRate", new JsonPrimitive(unit.getExchangeRate()));
            units.add(u);
        });
        if (!units.isEmpty())
            json.add("units", units);

        if (tx.getNote() != null)
            json.addProperty("note", tx.getNote());
        if (tx.getSource() != null)
            json.addProperty("source", tx.getSource());

        return json;
    }

    public static JsonObject holdings(ClientSnapshot snapshot, String reportingCurrency)
    {
        Money total = snapshot.getMonetaryAssets();

        JsonObject json = new JsonObject();
        json.addProperty("date", snapshot.getTime().toString());
        json.addProperty("reportingCurrency", reportingCurrency);
        json.add("totalAssets", money(total));

        JsonArray items = new JsonArray();
        snapshot.getAssetPositions().sorted(new AssetPosition.ByDescription()).forEach(pos -> {
            JsonObject item = new JsonObject();
            Security sec = pos.getSecurity();
            var vehicle = pos.getInvestmentVehicle();
            item.addProperty("type", sec != null ? "security" : "account");
            item.addProperty("uuid", vehicle.getUUID());
            item.addProperty("name", vehicle.getName());
            if (sec != null)
            {
                if (sec.getIsin() != null)
                    item.addProperty("isin", sec.getIsin());
                item.add("shares", decimal(pos.getPosition().getShares(), Values.Share.precision()));
                SecurityPrice sp = pos.getPosition().getPrice();
                JsonObject p = new JsonObject();
                p.add("value", decimal(sp.getValue(), Values.Quote.precision()));
                p.addProperty("currency", sec.getCurrencyCode());
                if (sp.getDate() != null)
                    p.addProperty("date", sp.getDate().toString());
                item.add("price", p);
            }
            item.add("valuation", money(pos.getValuation()));
            item.add("weight", ratio(total.isZero() ? 0d : pos.getShare()));
            Money local = pos.getPosition().calculateValue();
            if (!local.getCurrencyCode().equals(pos.getValuation().getCurrencyCode()))
                item.add("localValuation", money(local));
            items.add(item);
        });
        json.add("items", items);
        return json;
    }

    public static JsonObject performance(LocalDate from, LocalDate to, String reportingCurrency, CostMethod costMethod,
                    double ttwror, double irr, ClientPerformanceSnapshot snapshot)
    {
        JsonObject json = new JsonObject();
        json.addProperty("from", from.toString());
        json.addProperty("to", to.toString());
        json.addProperty("reportingCurrency", reportingCurrency);
        json.addProperty("costMethod", costMethod == CostMethod.FIFO ? "fifo" : "moving-average");
        json.add("ttwror", ratio(ttwror));
        json.add("irr", ratio(irr));
        json.add("openingValue", money(snapshot.getValue(CategoryType.INITIAL_VALUE)));
        json.add("closingValue", money(snapshot.getValue(CategoryType.FINAL_VALUE)));
        json.add("realizedCapitalGains", money(snapshot.getValue(CategoryType.REALIZED_CAPITAL_GAINS)));
        json.add("unrealizedCapitalGains", money(snapshot.getValue(CategoryType.CAPITAL_GAINS)));
        json.add("earnings", money(snapshot.getValue(CategoryType.EARNINGS)));
        json.add("fees", money(snapshot.getValue(CategoryType.FEES)));
        json.add("taxes", money(snapshot.getValue(CategoryType.TAXES)));
        json.add("currencyGains", money(snapshot.getValue(CategoryType.CURRENCY_GAINS)));
        json.add("netTransfers", money(snapshot.getValue(CategoryType.TRANSFERS)));
        return json;
    }

    public static JsonObject trade(Trade trade, CostMethod costMethod)
    {
        JsonObject json = new JsonObject();
        json.addProperty("securityUuid", trade.getSecurity().getUUID());
        json.addProperty("securityName", trade.getSecurity().getName());
        if (trade.getPortfolio() != null)
        {
            json.addProperty("portfolioUuid", trade.getPortfolio().getUUID());
            json.addProperty("portfolioName", trade.getPortfolio().getName());
        }
        json.addProperty("status", trade.isClosed() ? "closed" : "open");
        json.addProperty("start", trade.getStart().format(DATE_TIME));
        trade.getEnd().ifPresent(end -> json.addProperty("end", end.format(DATE_TIME)));
        json.add("shares", decimal(trade.getShares(), Values.Share.precision()));

        Money entryVal = costMethod == CostMethod.MOVING_AVERAGE ? trade.getEntryValueMovingAverage()
                        : trade.getEntryValue();
        Money profitLoss = costMethod == CostMethod.MOVING_AVERAGE ? trade.getProfitLossMovingAverage()
                        : trade.getProfitLoss();
        double ret = costMethod == CostMethod.MOVING_AVERAGE ? trade.getReturnMovingAverage() : trade.getReturn();

        if (entryVal != null)
            json.add("entryValue", money(entryVal));
        else
            json.add("entryValue", JsonNull.INSTANCE);

        json.add("exitValue", money(trade.getExitValue()));

        if (profitLoss != null)
            json.add("profitLoss", money(profitLoss));
        else
            json.add("profitLoss", JsonNull.INSTANCE);

        json.add("return", ratio(ret));
        json.add("irr", ratio(trade.getIRR()));
        json.addProperty("holdingPeriodDays", trade.getHoldingPeriod());
        return json;
    }

    public static JsonObject issue(Issue issue)
    {
        JsonObject json = new JsonObject();
        if (issue.getDate() != null)
            json.addProperty("date", issue.getDate().toString());
        if (issue.getEntity() != null)
            json.addProperty("entity", issue.getEntity().toString());
        if (issue.getAmount() != null)
            json.addProperty("amount", ValueParser.toDecimal(issue.getAmount(), Values.Amount.precision()));
        json.addProperty("label", issue.getLabel());
        return json;
    }

    public static JsonObject fullExport(LoadedPortfolio loaded)
    {
        Client client = loaded.client();
        JsonObject root = new JsonObject();
        root.add("info", clientInfo(loaded));

        JsonArray accounts = new JsonArray();
        for (Account a : client.getAccounts())
            accounts.add(account(a, LocalDate.now()));
        root.add("accounts", accounts);

        JsonArray portfolios = new JsonArray();
        for (Portfolio p : client.getPortfolios())
            portfolios.add(portfolio(p));
        root.add("portfolios", portfolios);

        JsonArray securities = new JsonArray();
        for (Security s : client.getSecurities())
            securities.add(security(s));
        root.add("securities", securities);

        JsonArray transactions = new JsonArray();
        client.getAllTransactions().stream()
                        .sorted((a, b) -> Transaction.BY_DATE.compare(a.getTransaction(), b.getTransaction()))
                        .forEach(tp -> transactions.add(transaction(tp)));
        root.add("transactions", transactions);

        JsonArray watchlists = new JsonArray();
        for (Watchlist w : client.getWatchlists())
        {
            JsonObject wj = new JsonObject();
            wj.addProperty("name", w.getName());
            JsonArray secIds = new JsonArray();
            for (Security s : w.getSecurities())
                secIds.add(s.getUUID());
            wj.add("securityUuids", secIds);
            watchlists.add(wj);
        }
        root.add("watchlists", watchlists);

        JsonArray taxonomies = new JsonArray();
        for (Taxonomy t : client.getTaxonomies())
        {
            JsonObject tj = new JsonObject();
            tj.addProperty("id", t.getId());
            tj.addProperty("name", t.getName());
            taxonomies.add(tj);
        }
        root.add("taxonomies", taxonomies);

        return root;
    }

    public static JsonObject error(CliException ex)
    {
        JsonObject json = new JsonObject();
        json.addProperty("error", ex.getErrorCode());
        json.addProperty("message", ex.getMessage());
        json.addProperty("exitCode", ex.getExitCode());
        return json;
    }
}
