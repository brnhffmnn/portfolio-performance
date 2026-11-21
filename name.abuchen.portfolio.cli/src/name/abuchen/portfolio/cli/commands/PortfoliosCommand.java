package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonObject;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.EntityResolver;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.PortfolioFileService.SaveResult;
import name.abuchen.portfolio.cli.ValueParser;
import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.Portfolio;

@SuppressWarnings("nls")
public final class PortfoliosCommand implements Command
{
    @Override
    public String name()
    {
        return "portfolios";
    }

    @Override
    public String summary()
    {
        return "List, inspect, add, update, or delete securities portfolios";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli portfolios <subcommand> <file> [options]

                        Subcommands:
                          list <file>                     List securities portfolios
                            --include-retired             Include retired portfolios

                          get <file> <id-or-name>         Show details for one portfolio

                          add <file>                      Add a new securities portfolio
                            --name <name>                 Portfolio name (required)
                            --reference-account <id>      Reference cash account (UUID or name)
                            --note <text>                 Optional note
                            --retired <true|false>        Retired flag (default: false)

                          update <file> <id-or-name>      Update an existing portfolio
                            --name <name>                 New portfolio name
                            --reference-account <id>      New reference cash account (UUID or name)
                            --note <text> | --clear-note  Set or clear note
                            --retired <true|false>        Set retired flag

                          delete <file> <id-or-name>      Delete a portfolio
                            --force                       Allow deleting a portfolio with transactions

                        Save options (for add, update, delete):
                          -o, --output <file>             Write result to a different file
                          -f, --format <fmt>              Save in a specific format (xml, binary, ...)
                          --backup                        Create a .backup copy before overwriting
                          --new-password[-env|-file]      Password when saving encrypted
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        if (args.isEmpty())
            throw CliException.usage("Missing subcommand for 'portfolios' (expected: list, get, add, update, delete)");

        String sub = args.get(0);
        List<String> rest = args.subList(1, args.size());

        switch (sub)
        {
            case "list":
                return list(ctx, rest);
            case "get":
                return get(ctx, rest);
            case "add":
                return add(ctx, rest);
            case "update":
                return update(ctx, rest);
            case "delete":
                return delete(ctx, rest);
            default:
                throw CliException.usage("Unknown 'portfolios' subcommand: " + sub
                                + " (expected: list, get, add, update, delete)");
        }
    }

    private int list(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().flag("include-retired").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        boolean includeRetired = parsed.has("include-retired");
        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        List<Portfolio> portfolios = loaded.client().getPortfolios().stream()
                        .filter(p -> includeRetired || !p.isRetired()).toList();

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.envelope(portfolios, JsonSerializer::portfolio));
        }
        else
        {
            List<List<String>> rows = new ArrayList<>();
            for (Portfolio p : portfolios)
            {
                rows.add(List.of(
                                p.getUUID(),
                                p.getName() != null ? p.getName() : "",
                                p.getReferenceAccount() != null ? p.getReferenceAccount().getName() : "",
                                String.valueOf(p.getTransactions().size()),
                                p.isRetired() ? "retired" : "active"));
            }
            ctx.printTable(List.of("UUID", "NAME", "REFERENCE ACCOUNT", "TXS", "STATUS"), rows);
        }

        return CliException.EXIT_OK;
    }

    private int get(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String id = parsed.requirePositional(1, "id-or-name");
        parsed.rejectExtraPositionals(2);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Portfolio portfolio = EntityResolver.resolvePortfolio(loaded.client(), id);

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.portfolio(portfolio));
        }
        else
        {
            Map<String, String> info = new LinkedHashMap<>();
            info.put("UUID", portfolio.getUUID());
            info.put("Name", portfolio.getName());
            if (portfolio.getReferenceAccount() != null)
            {
                info.put("Reference Account", portfolio.getReferenceAccount().getName() + " ("
                                + portfolio.getReferenceAccount().getUUID() + ")");
            }
            info.put("Transactions", String.valueOf(portfolio.getTransactions().size()));
            info.put("Status", portfolio.isRetired() ? "retired" : "active");
            if (portfolio.getNote() != null)
                info.put("Note", portfolio.getNote());
            ctx.printKeyValues(info);
        }

        return CliException.EXIT_OK;
    }

    private int add(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("name")
                        .option("reference-account")
                        .option("note")
                        .option("retired")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        String name = parsed.require("name").trim();
        if (name.isEmpty())
            throw CliException.validation("Portfolio --name must not be blank");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Portfolio portfolio = new Portfolio(name);

        if (parsed.has("reference-account"))
        {
            Account ref = EntityResolver.resolveAccount(loaded.client(), parsed.get("reference-account"));
            portfolio.setReferenceAccount(ref);
        }
        else if (!loaded.client().getAccounts().isEmpty())
        {
            portfolio.setReferenceAccount(loaded.client().getAccounts().get(0));
        }

        if (parsed.has("note"))
            portfolio.setNote(parsed.get("note"));
        if (parsed.has("retired"))
            portfolio.setRetired(ValueParser.parseBoolean("retired", parsed.get("retired")));

        loaded.client().addPortfolio(portfolio);
        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("portfolio", JsonSerializer.portfolio(portfolio));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Added portfolio '" + portfolio.getName() + "' (" + portfolio.getUUID() + ") -> "
                            + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int update(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("name")
                        .option("reference-account")
                        .option("note")
                        .flag("clear-note")
                        .option("retired")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        String id = parsed.requirePositional(1, "id-or-name");
        parsed.rejectExtraPositionals(2);

        if (parsed.has("note") && parsed.has("clear-note"))
            throw CliException.usage("Cannot specify both --note and --clear-note");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Portfolio portfolio = EntityResolver.resolvePortfolio(loaded.client(), id);

        if (parsed.has("name"))
        {
            String name = parsed.get("name").trim();
            if (name.isEmpty())
                throw CliException.validation("Portfolio --name must not be blank");
            portfolio.setName(name);
        }

        if (parsed.has("reference-account"))
        {
            Account ref = EntityResolver.resolveAccount(loaded.client(), parsed.get("reference-account"));
            portfolio.setReferenceAccount(ref);
        }

        if (parsed.has("note"))
            portfolio.setNote(parsed.get("note"));
        if (parsed.has("clear-note"))
            portfolio.setNote(null);
        if (parsed.has("retired"))
            portfolio.setRetired(ValueParser.parseBoolean("retired", parsed.get("retired")));

        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("portfolio", JsonSerializer.portfolio(portfolio));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Updated portfolio '" + portfolio.getName() + "' (" + portfolio.getUUID() + ") -> "
                            + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int delete(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().flag("force").withSaveOptions().parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String id = parsed.requirePositional(1, "id-or-name");
        parsed.rejectExtraPositionals(2);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Portfolio portfolio = EntityResolver.resolvePortfolio(loaded.client(), id);

        if (!portfolio.getTransactions().isEmpty() && !parsed.has("force"))
        {
            throw CliException.conflict("Portfolio '" + portfolio.getName() + "' has "
                            + portfolio.getTransactions().size()
                            + " transaction(s). Pass --force to delete it along with its transactions.");
        }

        loaded.client().removePortfolio(portfolio);
        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("deletedUuid", portfolio.getUUID());
            out.addProperty("deletedName", portfolio.getName());
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Deleted portfolio '" + portfolio.getName() + "' (" + portfolio.getUUID() + ") -> "
                            + saved.path());
        }

        return CliException.EXIT_OK;
    }
}
