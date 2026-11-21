package name.abuchen.portfolio.cli.commands;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.EntityResolver;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.OutputFormatter;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.datatransfer.csv.exporter.CSVExporter;
import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Transaction;

@SuppressWarnings("nls")
public final class ExportCommand implements Command
{
    @Override
    public String name()
    {
        return "export";
    }

    @Override
    public String summary()
    {
        return "Export transactions, securities, prices (CSV), or full portfolio data (JSON)";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli export <subcommand> <file> [options]

                        Subcommands:
                          transactions <file> -o <out.csv>    Export transactions to CSV
                            --account <id>                    Export only transactions of one cash account
                            --portfolio <id>                  Export only transactions of one portfolio

                          securities <file> -o <out.csv>      Export security master data to CSV

                          prices <file> <security> -o <out.csv>
                                                              Export historical prices of one security to CSV

                          json <file> [-o <out.json>]         Export full portfolio summary & data as JSON
                                                              (prints to stdout if -o is omitted)
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        if (args.isEmpty())
            throw CliException.usage("Missing subcommand for 'export' (expected: transactions, securities, prices, json)");

        String sub = args.get(0);
        List<String> rest = args.subList(1, args.size());

        switch (sub)
        {
            case "transactions":
                return exportTransactions(ctx, rest);
            case "securities":
                return exportSecurities(ctx, rest);
            case "prices":
                return exportPrices(ctx, rest);
            case "json":
                return exportJson(ctx, rest);
            default:
                throw CliException.usage("Unknown 'export' subcommand: " + sub
                                + " (expected: transactions, securities, prices, json)");
        }
    }

    private int exportTransactions(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("output", "o")
                        .option("account")
                        .option("portfolio")
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        if (parsed.has("account") && parsed.has("portfolio"))
            throw CliException.usage("Specify either --account or --portfolio, not both");

        Path outFile = Path.of(parsed.require("output")).toAbsolutePath().normalize();
        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        List<Transaction> txs = new ArrayList<>();
        if (parsed.has("account"))
        {
            Account account = EntityResolver.resolveAccount(client, parsed.get("account"));
            txs.addAll(account.getTransactions());
        }
        else if (parsed.has("portfolio"))
        {
            Portfolio portfolio = EntityResolver.resolvePortfolio(client, parsed.get("portfolio"));
            txs.addAll(portfolio.getTransactions());
        }
        else
        {
            client.getAllTransactions().forEach(tp -> txs.add(tp.getTransaction()));
        }

        try
        {
            ensureParentDirectory(outFile);
            new CSVExporter().exportTransactions(outFile.toFile(), txs);
        }
        catch (IOException e)
        {
            throw CliException.io("Failed to export transactions to '" + outFile + "': " + e.getMessage(), e);
        }

        reportExport(ctx, outFile, "transactions", txs.size());
        return CliException.EXIT_OK;
    }

    private int exportSecurities(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().option("output", "o").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        Path outFile = Path.of(parsed.require("output")).toAbsolutePath().normalize();
        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        try
        {
            ensureParentDirectory(outFile);
            new CSVExporter().exportSecurityMasterData(client, outFile.toFile(), client.getSecurities());
        }
        catch (IOException e)
        {
            throw CliException.io("Failed to export securities to '" + outFile + "': " + e.getMessage(), e);
        }

        reportExport(ctx, outFile, "securities", client.getSecurities().size());
        return CliException.EXIT_OK;
    }

    private int exportPrices(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().option("output", "o").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String secId = parsed.requirePositional(1, "security");
        parsed.rejectExtraPositionals(2);

        Path outFile = Path.of(parsed.require("output")).toAbsolutePath().normalize();
        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Security security = EntityResolver.resolveSecurity(loaded.client(), secId);

        try
        {
            ensureParentDirectory(outFile);
            new CSVExporter().exportSecurityPrices(outFile.toFile(), security);
        }
        catch (IOException e)
        {
            throw CliException.io("Failed to export prices to '" + outFile + "': " + e.getMessage(), e);
        }

        reportExport(ctx, outFile, "prices", security.getPrices().size());
        return CliException.EXIT_OK;
    }

    private int exportJson(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().option("output", "o").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        JsonObject payload = JsonSerializer.fullExport(loaded);

        if (parsed.has("output"))
        {
            Path outFile = Path.of(parsed.get("output")).toAbsolutePath().normalize();
            try
            {
                ensureParentDirectory(outFile);
                String serialized = new OutputFormatter(ctx.isCompact()).toJson(payload) + System.lineSeparator();
                Files.writeString(outFile, serialized, StandardCharsets.UTF_8);
            }
            catch (IOException e)
            {
                throw CliException.io("Failed to export JSON to '" + outFile + "': " + e.getMessage(), e);
            }

            reportExport(ctx, outFile, "json", 1);
        }
        else
        {
            ctx.printJson(payload);
        }

        return CliException.EXIT_OK;
    }

    private static void ensureParentDirectory(Path outFile) throws IOException
    {
        Path parent = outFile.getParent();
        if (parent != null)
            Files.createDirectories(parent);
    }

    private static void reportExport(CliContext ctx, Path outFile, String kind, int count)
    {
        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("output", outFile.toString());
            out.addProperty("kind", kind);
            out.addProperty("count", count);
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Exported " + count + " " + kind + " -> " + outFile);
        }
    }
}
