package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.EntityResolver;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.ValueParser;
import name.abuchen.portfolio.model.CostMethod;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.money.CurrencyConverterImpl;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.snapshot.security.SnapshotCache;
import name.abuchen.portfolio.snapshot.trades.Trade;
import name.abuchen.portfolio.snapshot.trades.TradeCollector;
import name.abuchen.portfolio.snapshot.trades.TradeCollectorException;
import name.abuchen.portfolio.snapshot.trades.TradeGrouping;
import name.abuchen.portfolio.util.TextUtil;

@SuppressWarnings("nls")
public final class TradesCommand implements Command
{
    @Override
    public String name()
    {
        return "trades";
    }

    @Override
    public String summary()
    {
        return "Calculate matched open and closed security trades";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli trades <file> [options]

                        Computes matched trades across all securities or a single security.

                        Options:
                          --security <id>           Limit to a single security (UUID, ISIN, WKN, ticker, or name)
                          --status <status>         Filter by status: open, closed, or all (default: all)
                          --grouping <mode>         Trade grouping: combined or per-lot (default: combined)
                          --cost-method <method>    Cost basis method: fifo or moving-average (default: fifo)
                          --currency <CUR>          Reporting currency (default: portfolio base currency)
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("security")
                        .option("status")
                        .option("grouping")
                        .option("cost-method")
                        .option("currency")
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        String status = parsed.getOrDefault("status", "all").trim().toLowerCase(Locale.ROOT);
        if (!"all".equals(status) && !"open".equals(status) && !"closed".equals(status))
            throw CliException.usage("Invalid --status '" + status + "' (expected: open, closed, or all)");

        TradeGrouping grouping = parseGrouping(parsed.getOrDefault("grouping", "combined"));
        CostMethod costMethod = PerformanceCommand.parseCostMethod(parsed.getOrDefault("cost-method", "fifo"));

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        String currency = parsed.has("currency")
                        ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                        : client.getBaseCurrency();

        List<Security> securities = parsed.has("security")
                        ? List.of(EntityResolver.resolveSecurity(client, parsed.get("security")))
                        : client.getSecurities();

        var factory = new ExchangeRateProviderFactory(client);
        var converter = new CurrencyConverterImpl(factory, currency);
        var collector = new TradeCollector(client, converter, grouping, new SnapshotCache());

        List<Trade> trades = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        for (Security sec : securities)
        {
            try
            {
                for (Trade t : collector.collect(sec))
                {
                    if ("all".equals(status)
                                    || ("open".equals(status) && !t.isClosed())
                                    || ("closed".equals(status) && t.isClosed()))
                    {
                        trades.add(t);
                    }
                }
            }
            catch (TradeCollectorException e)
            {
                warnings.add(sec.getName() + ": " + e.getReason().name());
            }
        }

        trades.sort(Comparator.comparing((Trade t) -> t.getSecurity().getName(), TextUtil::compare)
                        .thenComparing(Trade::getStart));

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("reportingCurrency", currency);
            out.addProperty("costMethod", costMethod == CostMethod.FIFO ? "fifo" : "moving-average");
            out.addProperty("grouping", grouping == TradeGrouping.PER_LOT ? "per-lot" : "combined");
            JsonArray warnArr = new JsonArray();
            for (String w : warnings)
                warnArr.add(w);
            out.add("warnings", warnArr);
            JsonArray items = new JsonArray();
            for (Trade t : trades)
                items.add(JsonSerializer.trade(t, costMethod));
            out.add("items", items);
            ctx.printJson(out);
        }
        else
        {
            for (String w : warnings)
                ctx.err().println("Warning: " + w);

            List<List<String>> rows = new ArrayList<>();
            for (Trade t : trades)
            {
                Money entryVal = costMethod == CostMethod.MOVING_AVERAGE ? t.getEntryValueMovingAverage()
                                : t.getEntryValue();
                Money pl = costMethod == CostMethod.MOVING_AVERAGE ? t.getProfitLossMovingAverage()
                                : t.getProfitLoss();
                rows.add(List.of(
                                t.getSecurity().getName(),
                                t.isClosed() ? "closed" : "open",
                                t.getStart().toLocalDate().toString(),
                                t.getEnd().map(e -> e.toLocalDate().toString()).orElse(""),
                                ValueParser.formatShares(t.getShares()),
                                entryVal != null ? ValueParser.formatAmount(entryVal.getAmount()) + " "
                                                + entryVal.getCurrencyCode() : "n/a",
                                ValueParser.formatAmount(t.getExitValue().getAmount()) + " "
                                                + t.getExitValue().getCurrencyCode(),
                                pl != null ? ValueParser.formatAmount(pl.getAmount()) + " " + pl.getCurrencyCode()
                                                : "n/a",
                                String.valueOf(t.getHoldingPeriod())));
            }
            ctx.printTable(List.of("SECURITY", "STATUS", "START", "END", "SHARES", "ENTRY", "EXIT", "P/L", "DAYS"),
                            rows);
        }

        return CliException.EXIT_OK;
    }

    private static TradeGrouping parseGrouping(String value)
    {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        switch (normalized)
        {
            case "combined":
                return TradeGrouping.COMBINED;
            case "per-lot":
            case "per_lot":
                return TradeGrouping.PER_LOT;
            default:
                throw CliException.usage("Invalid --grouping '" + value + "' (expected: combined or per-lot)");
        }
    }
}
