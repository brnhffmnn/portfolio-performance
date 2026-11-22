package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.EntityResolver;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.PortfolioFileService.SaveResult;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Watchlist;

@SuppressWarnings("nls")
public final class WatchlistsCommand implements Command
{
    @Override
    public String name()
    {
        return "watchlists";
    }

    @Override
    public String summary()
    {
        return "List, create, delete watchlists and add or remove securities";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli watchlists <subcommand> <file> [options]

                        Subcommands:
                          list <file> [<watchlist>]       List all watchlists, or list securities in one watchlist

                          create <file> [<name>]          Create a new watchlist
                            --name <name>                 Watchlist name (alternative to positional <name>)
                            --security <id>               Initial security to add (repeatable; UUID, ISIN, WKN, ticker, or name)

                          delete <file> <watchlist>       Delete a watchlist (securities remain in the portfolio)

                          add <file> <watchlist> [<security>...]
                                                          Add one or more securities to a watchlist
                            --security <id>               Security to add (repeatable; alternative to positional arguments)

                          remove <file> <watchlist> [<security>...]
                                                          Remove one or more securities from a watchlist
                            --security <id>               Security to remove (repeatable; alternative to positional arguments)
                            --all                         Remove all securities from the watchlist

                        Save options (for create, delete, add, remove):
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
            throw CliException.usage(
                            "Missing subcommand for 'watchlists' (expected: list, create, delete, add, remove)");

        String sub = args.get(0);
        List<String> rest = args.subList(1, args.size());

        switch (sub)
        {
            case "list":
                return list(ctx, rest);
            case "create":
                return create(ctx, rest);
            case "delete":
                return delete(ctx, rest);
            case "add":
                return add(ctx, rest);
            case "remove":
                return remove(ctx, rest);
            default:
                throw CliException.usage("Unknown 'watchlists' subcommand: " + sub
                                + " (expected: list, create, delete, add, remove)");
        }
    }

    private int list(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(2);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);

        if (parsed.positionals().size() == 2)
        {
            Watchlist watchlist = EntityResolver.resolveWatchlist(loaded.client(), parsed.positionals().get(1));

            if (ctx.isJson())
            {
                ctx.printJson(JsonSerializer.watchlist(watchlist));
            }
            else
            {
                List<List<String>> rows = new ArrayList<>();
                for (Security s : watchlist.getSecurities())
                {
                    rows.add(List.of(
                                    s.getUUID(),
                                    s.getName() != null ? s.getName() : "",
                                    s.getCurrencyCode() != null ? s.getCurrencyCode() : "",
                                    s.getIsin() != null ? s.getIsin() : "",
                                    s.getTickerSymbol() != null ? s.getTickerSymbol() : "",
                                    s.isRetired() ? "retired" : "active"));
                }
                ctx.printTable(List.of("UUID", "NAME", "CUR", "ISIN", "TICKER", "STATUS"), rows);
            }

            return CliException.EXIT_OK;
        }

        List<Watchlist> watchlists = loaded.client().getWatchlists();

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.envelope(watchlists, JsonSerializer::watchlist));
        }
        else
        {
            List<List<String>> rows = new ArrayList<>();
            for (Watchlist w : watchlists)
            {
                String secNames = w.getSecurities().stream()
                                .map(s -> s.getName() != null ? s.getName() : s.getUUID())
                                .collect(Collectors.joining(", "));
                rows.add(List.of(
                                w.getName() != null ? w.getName() : "",
                                String.valueOf(w.getSecurities().size()),
                                secNames));
            }
            ctx.printTable(List.of("NAME", "COUNT", "SECURITIES"), rows);
        }

        return CliException.EXIT_OK;
    }

    private int create(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("name")
                        .repeatableOption("security", null)
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(2);

        boolean hasPositionalName = parsed.positionals().size() == 2;
        boolean hasOptionName = parsed.has("name");
        if (hasPositionalName && hasOptionName)
            throw CliException.usage("Specify watchlist name either as a positional argument or via --name, not both");
        if (!hasPositionalName && !hasOptionName)
            throw CliException.usage("Missing required watchlist name (pass <name> or --name <name>)");

        String name = (hasPositionalName ? parsed.positionals().get(1) : parsed.get("name")).trim();
        if (name.isEmpty())
            throw CliException.validation("Watchlist name must not be blank");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Client client = loaded.client();

        for (Watchlist existing : client.getWatchlists())
        {
            if (existing.getName() != null && existing.getName().equalsIgnoreCase(name))
                throw CliException.conflict("Watchlist '" + existing.getName() + "' already exists");
        }

        List<Security> initialSecurities = resolveSecurities(client, parsed.getAll("security"));

        Watchlist watchlist = new Watchlist();
        watchlist.setName(name);
        for (Security security : initialSecurities)
            watchlist.addSecurity(security);

        client.addWatchlist(watchlist);
        client.markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("watchlist", JsonSerializer.watchlist(watchlist));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Created watchlist '" + watchlist.getName() + "' (" + watchlist.getSecurities().size()
                            + (watchlist.getSecurities().size() == 1 ? " security" : " securities") + ") -> "
                            + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int delete(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().withSaveOptions().parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String name = parsed.requirePositional(1, "watchlist");
        parsed.rejectExtraPositionals(2);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Watchlist watchlist = EntityResolver.resolveWatchlist(loaded.client(), name);
        int securityCount = watchlist.getSecurities().size();

        loaded.client().removeWatchlist(watchlist);
        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("deletedName", watchlist.getName());
            out.addProperty("securityCount", securityCount);
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Deleted watchlist '" + watchlist.getName() + "' -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int add(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .repeatableOption("security", null)
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        String watchlistName = parsed.requirePositional(1, "watchlist");

        List<String> securityIds = collectSecurityIds(parsed);
        if (securityIds.isEmpty())
            throw CliException.usage("Specify at least one security to add (<security>... or --security <id>)");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Watchlist watchlist = EntityResolver.resolveWatchlist(loaded.client(), watchlistName);
        List<Security> resolved = resolveSecurities(loaded.client(), securityIds);

        List<Security> added = new ArrayList<>();
        for (Security security : resolved)
        {
            if (!watchlist.getSecurities().contains(security))
            {
                watchlist.addSecurity(security);
                added.add(security);
            }
        }

        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("watchlist", JsonSerializer.watchlist(watchlist));
            out.addProperty("addedCount", added.size());
            JsonArray addedUuids = new JsonArray();
            for (Security s : added)
                addedUuids.add(s.getUUID());
            out.add("addedUuids", addedUuids);
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Added " + added.size() + (added.size() == 1 ? " security" : " securities")
                            + " to watchlist '" + watchlist.getName() + "' (total: "
                            + watchlist.getSecurities().size() + ") -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int remove(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .repeatableOption("security", null)
                        .flag("all")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        String watchlistName = parsed.requirePositional(1, "watchlist");

        boolean all = parsed.has("all");
        List<String> securityIds = collectSecurityIds(parsed);

        if (all && !securityIds.isEmpty())
            throw CliException.usage("Cannot combine --all with specific securities");
        if (!all && securityIds.isEmpty())
            throw CliException.usage(
                            "Specify at least one security to remove (<security>..., --security <id>, or --all)");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Watchlist watchlist = EntityResolver.resolveWatchlist(loaded.client(), watchlistName);

        List<Security> removed = new ArrayList<>();
        if (all)
        {
            removed.addAll(watchlist.getSecurities());
            watchlist.getSecurities().clear();
        }
        else
        {
            List<Security> resolved = resolveSecurities(loaded.client(), securityIds);
            for (Security security : resolved)
            {
                if (watchlist.getSecurities().remove(security))
                    removed.add(security);
            }
        }

        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("watchlist", JsonSerializer.watchlist(watchlist));
            out.addProperty("removedCount", removed.size());
            JsonArray removedUuids = new JsonArray();
            for (Security s : removed)
                removedUuids.add(s.getUUID());
            out.add("removedUuids", removedUuids);
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Removed " + removed.size() + (removed.size() == 1 ? " security" : " securities")
                            + " from watchlist '" + watchlist.getName() + "' (remaining: "
                            + watchlist.getSecurities().size() + ") -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private static List<String> collectSecurityIds(ArgParser.ParsedArgs parsed)
    {
        List<String> ids = new ArrayList<>();
        List<String> positionals = parsed.positionals();
        for (int i = 2; i < positionals.size(); i++)
            ids.add(positionals.get(i));
        ids.addAll(parsed.getAll("security"));
        return ids;
    }

    private static List<Security> resolveSecurities(Client client, List<String> identifiers)
    {
        List<Security> resolved = new ArrayList<>(identifiers.size());
        for (String id : identifiers)
            resolved.add(EntityResolver.resolveSecurity(client, id));
        return resolved;
    }
}
