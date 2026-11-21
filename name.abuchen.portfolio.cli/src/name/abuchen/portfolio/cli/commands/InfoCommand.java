package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.TransactionPair;

@SuppressWarnings("nls")
public final class InfoCommand implements Command
{
    @Override
    public String name()
    {
        return "info";
    }

    @Override
    public String summary()
    {
        return "Inspect portfolio file format, metadata, and entity counts";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli info <file>

                        Reads a portfolio file (XML or binary, plain or encrypted) and prints
                        its format, version, base currency, entity counts, and transaction date range.
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.clientInfo(loaded));
        }
        else
        {
            Client client = loaded.client();
            int accountTx = client.getAccounts().stream().mapToInt(a -> a.getTransactions().size()).sum();
            int portfolioTx = client.getPortfolios().stream().mapToInt(p -> p.getTransactions().size()).sum();
            int prices = client.getSecurities().stream().mapToInt(s -> s.getPrices().size()).sum();
            List<TransactionPair<?>> allTx = client.getAllTransactions();

            Map<String, String> info = new LinkedHashMap<>();
            info.put("File", loaded.path().toString());
            info.put("Format", loaded.format().getCliName() + " (" + loaded.format().getDescription() + ")");
            info.put("Save Flags", loaded.saveFlags().stream().sorted(Comparator.comparing(Enum::name))
                            .map(Enum::name).collect(Collectors.joining(", ")));
            info.put("File Version", client.getFileVersionAfterRead() + " (current: " + Client.CURRENT_VERSION + ")");
            info.put("Base Currency", client.getBaseCurrency());
            info.put("Accounts", String.valueOf(client.getAccounts().size()));
            info.put("Portfolios", String.valueOf(client.getPortfolios().size()));
            info.put("Securities", String.valueOf(client.getSecurities().size()));
            info.put("Transactions", allTx.size() + " (account entries: " + accountTx + ", portfolio entries: "
                            + portfolioTx + ")");
            info.put("Historical Prices", String.valueOf(prices));
            info.put("Taxonomies", String.valueOf(client.getTaxonomies().size()));
            info.put("Watchlists", String.valueOf(client.getWatchlists().size()));
            info.put("Investment Plans", String.valueOf(client.getPlans().size()));

            if (!allTx.isEmpty())
            {
                LocalDate earliest = allTx.stream().map(tp -> tp.getTransaction().getDateTime().toLocalDate())
                                .min(LocalDate::compareTo).orElse(null);
                LocalDate latest = allTx.stream().map(tp -> tp.getTransaction().getDateTime().toLocalDate())
                                .max(LocalDate::compareTo).orElse(null);
                info.put("Date Range", earliest + " .. " + latest);
            }

            ctx.printKeyValues(info);
        }

        return CliException.EXIT_OK;
    }
}
