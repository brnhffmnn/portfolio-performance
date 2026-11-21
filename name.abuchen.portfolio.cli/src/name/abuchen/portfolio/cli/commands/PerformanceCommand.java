package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.ValueParser;
import name.abuchen.portfolio.model.CostMethod;
import name.abuchen.portfolio.money.CurrencyConverterImpl;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot;
import name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.CategoryType;
import name.abuchen.portfolio.snapshot.PerformanceIndex;
import name.abuchen.portfolio.util.Interval;

@SuppressWarnings("nls")
public final class PerformanceCommand implements Command
{
    @Override
    public String name()
    {
        return "performance";
    }

    @Override
    public String summary()
    {
        return "Calculate TTWROR, IRR, and performance value breakdown for a period";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli performance <file> [options]

                        Calculates portfolio performance (TTWROR, IRR, realized/unrealized gains,
                        earnings, fees, taxes, currency gains, and net transfers) between two dates.

                        Options:
                          --from <YYYY-MM-DD>       Opening valuation date (default: 1 year before --to)
                          --to <YYYY-MM-DD>         Closing valuation date (default: today)
                          --currency <CUR>          Reporting currency (default: portfolio base currency)
                          --cost-method <method>    Cost basis method: fifo or moving-average (default: fifo)
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("from")
                        .option("to")
                        .option("currency")
                        .option("cost-method")
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        LocalDate to = parsed.has("to") ? ValueParser.parseDate("to", parsed.get("to")) : LocalDate.now();
        LocalDate from = parsed.has("from") ? ValueParser.parseDate("from", parsed.get("from")) : to.minusYears(1);
        if (!from.isBefore(to))
            throw CliException.validation("--to (" + to + ") must be after --from (" + from + ")");

        CostMethod costMethod = parseCostMethod(parsed.getOrDefault("cost-method", "fifo"));

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        String currency = parsed.has("currency")
                        ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                        : client.getBaseCurrency();

        var factory = new ExchangeRateProviderFactory(client);
        var converter = new CurrencyConverterImpl(factory, currency);
        var interval = Interval.of(from, to);

        var snapshot = new ClientPerformanceSnapshot(client, converter, interval, costMethod.useFifo());
        double ttwror = PerformanceIndex.forClient(client, converter, interval, new ArrayList<>())
                        .getFinalAccumulatedPercentage();
        double irr = snapshot.getPerformanceIRR();

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.performance(from, to, currency, costMethod, ttwror, irr, snapshot));
        }
        else
        {
            Map<String, String> summary = new LinkedHashMap<>();
            summary.put("Period", from + " .. " + to);
            summary.put("Reporting Currency", currency);
            summary.put("Cost Method", costMethod == CostMethod.FIFO ? "fifo" : "moving-average");
            summary.put("TTWROR", formatPercent(ttwror));
            summary.put("IRR", formatPercent(irr));
            summary.put("Opening Value", formatMoney(snapshot.getValue(CategoryType.INITIAL_VALUE)));
            summary.put("Realized Gains", formatMoney(snapshot.getValue(CategoryType.REALIZED_CAPITAL_GAINS)));
            summary.put("Unrealized Gains", formatMoney(snapshot.getValue(CategoryType.CAPITAL_GAINS)));
            summary.put("Earnings", formatMoney(snapshot.getValue(CategoryType.EARNINGS)));
            summary.put("Fees", formatMoney(snapshot.getValue(CategoryType.FEES)));
            summary.put("Taxes", formatMoney(snapshot.getValue(CategoryType.TAXES)));
            summary.put("Currency Gains", formatMoney(snapshot.getValue(CategoryType.CURRENCY_GAINS)));
            summary.put("Net Transfers", formatMoney(snapshot.getValue(CategoryType.TRANSFERS)));
            summary.put("Closing Value", formatMoney(snapshot.getValue(CategoryType.FINAL_VALUE)));
            ctx.printKeyValues(summary);
        }

        return CliException.EXIT_OK;
    }

    static CostMethod parseCostMethod(String value)
    {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        switch (normalized)
        {
            case "fifo":
                return CostMethod.FIFO;
            case "moving-average":
            case "moving_average":
                return CostMethod.MOVING_AVERAGE;
            default:
                throw CliException.usage("Invalid --cost-method '" + value + "' (expected: fifo or moving-average)");
        }
    }

    private static String formatMoney(Money m)
    {
        return ValueParser.formatAmount(m.getAmount()) + " " + m.getCurrencyCode();
    }

    private static String formatPercent(double value)
    {
        if (!Double.isFinite(value))
            return "n/a";
        double normalized = Math.abs(value) < 1e-9 ? 0d : value;
        return String.format(Locale.ROOT, "%.2f%%", normalized * 100d);
    }
}
