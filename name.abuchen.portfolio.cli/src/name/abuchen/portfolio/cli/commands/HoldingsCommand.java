package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.ValueParser;
import name.abuchen.portfolio.money.CurrencyConverterImpl;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.snapshot.AssetPosition;
import name.abuchen.portfolio.snapshot.ClientSnapshot;

@SuppressWarnings("nls")
public final class HoldingsCommand implements Command
{
    @Override
    public String name()
    {
        return "holdings";
    }

    @Override
    public String summary()
    {
        return "Calculate Statement of Assets (all cash and security holdings)";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli holdings <file> [options]

                        Computes the portfolio valuation (Statement of Assets) on a given date.

                        Options:
                          --date <YYYY-MM-DD>       Valuation date (default: today)
                          --currency <CUR>          Reporting currency (default: portfolio base currency)
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().option("date").option("currency").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        LocalDate date = parsed.has("date") ? ValueParser.parseDate("date", parsed.get("date")) : LocalDate.now();
        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        String currency = parsed.has("currency")
                        ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                        : client.getBaseCurrency();

        var factory = new ExchangeRateProviderFactory(client);
        var converter = new CurrencyConverterImpl(factory, currency);
        ClientSnapshot snapshot = ClientSnapshot.create(client, converter, date);

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.holdings(snapshot, currency));
        }
        else
        {
            Money total = snapshot.getMonetaryAssets();
            ctx.printLine("Holdings as of " + date + " (" + currency + ") - Total: "
                            + ValueParser.formatAmount(total.getAmount()) + " " + total.getCurrencyCode());
            ctx.printLine("");

            List<List<String>> rows = new ArrayList<>();
            snapshot.getAssetPositions().sorted(new AssetPosition.ByDescription()).forEach(pos -> {
                var sec = pos.getSecurity();
                String type = sec != null ? "security" : "account";
                String shares = sec != null ? ValueParser.formatShares(pos.getPosition().getShares()) : "";
                String quote = sec != null
                                ? ValueParser.formatQuote(pos.getPosition().getPrice().getValue()) + " "
                                                + sec.getCurrencyCode()
                                : "";
                String weight = String.format(Locale.ROOT, "%.2f%%", (total.isZero() ? 0d : pos.getShare()) * 100d);
                rows.add(List.of(
                                type,
                                pos.getInvestmentVehicle().getName(),
                                shares,
                                quote,
                                ValueParser.formatAmount(pos.getValuation().getAmount()) + " "
                                                + pos.getValuation().getCurrencyCode(),
                                weight));
            });

            ctx.printTable(List.of("TYPE", "NAME", "SHARES", "PRICE", "VALUATION", "WEIGHT"), rows);
        }

        return CliException.EXIT_OK;
    }
}
