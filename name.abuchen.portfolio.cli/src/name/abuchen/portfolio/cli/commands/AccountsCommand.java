package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.time.LocalDate;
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

@SuppressWarnings("nls")
public final class AccountsCommand implements Command
{
    @Override
    public String name()
    {
        return "accounts";
    }

    @Override
    public String summary()
    {
        return "List, inspect, add, update, or delete cash accounts";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli accounts <subcommand> <file> [options]

                        Subcommands:
                          list <file>                     List cash accounts
                            --include-retired             Include retired accounts
                            --as-of <YYYY-MM-DD>          Calculate balance as of date (default: today)

                          get <file> <id-or-name>         Show details for one cash account
                            --as-of <YYYY-MM-DD>          Calculate balance as of date (default: today)

                          add <file>                      Add a new cash account
                            --name <name>                 Account name (required)
                            --currency <CUR>              Currency code (default: portfolio base currency)
                            --note <text>                 Optional note
                            --retired <true|false>        Retired flag (default: false)

                          update <file> <id-or-name>      Update an existing cash account
                            --name <name>                 New account name
                            --currency <CUR>              New currency (only if account has no transactions)
                            --note <text> | --clear-note  Set or clear note
                            --retired <true|false>        Set retired flag

                          delete <file> <id-or-name>      Delete a cash account
                            --force                       Allow deleting an account that has transactions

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
            throw CliException.usage("Missing subcommand for 'accounts' (expected: list, get, add, update, delete)");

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
                throw CliException.usage("Unknown 'accounts' subcommand: " + sub
                                + " (expected: list, get, add, update, delete)");
        }
    }

    private int list(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().flag("include-retired").option("as-of").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        boolean includeRetired = parsed.has("include-retired");
        LocalDate asOf = parsed.has("as-of") ? ValueParser.parseDate("as-of", parsed.get("as-of")) : LocalDate.now();

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        List<Account> accounts = loaded.client().getAccounts().stream()
                        .filter(a -> includeRetired || !a.isRetired()).toList();

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.envelope(accounts, a -> JsonSerializer.account(a, asOf)));
        }
        else
        {
            List<List<String>> rows = new ArrayList<>();
            for (Account a : accounts)
            {
                long balance = a.getCurrentAmount(asOf.plusDays(1).atStartOfDay());
                rows.add(List.of(
                                a.getUUID(),
                                a.getName() != null ? a.getName() : "",
                                a.getCurrencyCode(),
                                ValueParser.formatAmount(balance),
                                String.valueOf(a.getTransactions().size()),
                                a.isRetired() ? "retired" : "active"));
            }
            ctx.printTable(List.of("UUID", "NAME", "CURRENCY", "BALANCE (" + asOf + ")", "TXS", "STATUS"), rows);
        }

        return CliException.EXIT_OK;
    }

    private int get(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().option("as-of").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String id = parsed.requirePositional(1, "id-or-name");
        parsed.rejectExtraPositionals(2);

        LocalDate asOf = parsed.has("as-of") ? ValueParser.parseDate("as-of", parsed.get("as-of")) : LocalDate.now();
        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Account account = EntityResolver.resolveAccount(loaded.client(), id);

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.account(account, asOf));
        }
        else
        {
            long balance = account.getCurrentAmount(asOf.plusDays(1).atStartOfDay());
            Map<String, String> info = new LinkedHashMap<>();
            info.put("UUID", account.getUUID());
            info.put("Name", account.getName());
            info.put("Currency", account.getCurrencyCode());
            info.put("Balance (" + asOf + ")", ValueParser.formatAmount(balance) + " " + account.getCurrencyCode());
            info.put("Transactions", String.valueOf(account.getTransactions().size()));
            info.put("Status", account.isRetired() ? "retired" : "active");
            if (account.getNote() != null)
                info.put("Note", account.getNote());
            ctx.printKeyValues(info);
        }

        return CliException.EXIT_OK;
    }

    private int add(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("name")
                        .option("currency")
                        .option("note")
                        .option("retired")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        String name = parsed.require("name").trim();
        if (name.isEmpty())
            throw CliException.validation("Account --name must not be blank");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        String currency = parsed.has("currency")
                        ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                        : loaded.client().getBaseCurrency();

        Account account = new Account(name);
        account.setCurrencyCode(currency);
        if (parsed.has("note"))
            account.setNote(parsed.get("note"));
        if (parsed.has("retired"))
            account.setRetired(ValueParser.parseBoolean("retired", parsed.get("retired")));

        loaded.client().addAccount(account);
        loaded.client().markDirty();

        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("account", JsonSerializer.account(account, LocalDate.now()));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Added account '" + account.getName() + "' (" + account.getUUID() + ", "
                            + account.getCurrencyCode() + ") -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int update(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("name")
                        .option("currency")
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
        Account account = EntityResolver.resolveAccount(loaded.client(), id);

        if (parsed.has("name"))
        {
            String name = parsed.get("name").trim();
            if (name.isEmpty())
                throw CliException.validation("Account --name must not be blank");
            account.setName(name);
        }

        if (parsed.has("currency"))
        {
            String newCurrency = ValueParser.parseCurrency("currency", parsed.get("currency"));
            if (!newCurrency.equals(account.getCurrencyCode()) && !account.getTransactions().isEmpty())
            {
                throw CliException.conflict("Cannot change currency of account '" + account.getName()
                                + "' because it has " + account.getTransactions().size() + " transaction(s)");
            }
            account.setCurrencyCode(newCurrency);
        }

        if (parsed.has("note"))
            account.setNote(parsed.get("note"));
        if (parsed.has("clear-note"))
            account.setNote(null);
        if (parsed.has("retired"))
            account.setRetired(ValueParser.parseBoolean("retired", parsed.get("retired")));

        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("account", JsonSerializer.account(account, LocalDate.now()));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Updated account '" + account.getName() + "' (" + account.getUUID() + ") -> " + saved.path());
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
        Account account = EntityResolver.resolveAccount(loaded.client(), id);

        if (!account.getTransactions().isEmpty() && !parsed.has("force"))
        {
            throw CliException.conflict("Account '" + account.getName() + "' has " + account.getTransactions().size()
                            + " transaction(s). Pass --force to delete it along with its transactions.");
        }

        loaded.client().removeAccount(account);
        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("deletedUuid", account.getUUID());
            out.addProperty("deletedName", account.getName());
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Deleted account '" + account.getName() + "' (" + account.getUUID() + ") -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }
}
