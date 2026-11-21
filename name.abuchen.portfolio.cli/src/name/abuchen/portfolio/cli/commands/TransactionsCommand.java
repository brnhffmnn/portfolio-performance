package name.abuchen.portfolio.cli.commands;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.AccountTransferEntry;
import name.abuchen.portfolio.model.BuySellEntry;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.PortfolioTransferEntry;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Transaction;
import name.abuchen.portfolio.model.Transaction.Unit;
import name.abuchen.portfolio.model.TransactionOwner;
import name.abuchen.portfolio.model.TransactionPair;
import name.abuchen.portfolio.money.Money;

@SuppressWarnings("nls")
public final class TransactionsCommand implements Command
{
    @Override
    public String name()
    {
        return "transactions";
    }

    @Override
    public String summary()
    {
        return "List, add, transfer, or delete account and portfolio transactions";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli transactions <subcommand> <file> [options]

                        Subcommands:
                          list <file>                     List transactions (sorted by date)
                            --account <id>                Filter by cash account (UUID or name)
                            --portfolio <id>              Filter by portfolio (UUID or name)
                            --security <id>               Filter by security (UUID, ISIN, WKN, ticker, or name)
                            --type <TYPE>                 Filter by transaction type (e.g. BUY, DEPOSIT, DIVIDENDS)
                            --from <YYYY-MM-DD>           Include transactions on or after date
                            --to <YYYY-MM-DD>             Include transactions on or before date
                            --limit <N>                   Show only the most recent N matching transactions

                          add-account <file>              Record a cash account transaction
                            --account <id>                Target cash account (required)
                            --type <TYPE>                 DEPOSIT, REMOVAL, INTEREST, INTEREST_CHARGE,
                                                          DIVIDENDS, FEES, FEES_REFUND, TAXES, TAX_REFUND (required)
                            --date <ISO-DATE-OR-DT>       Date or datetime (required)
                            --amount <decimal>            Net transaction amount (required)
                            --currency <CUR>              Currency (default: account currency; must match account)
                            --security <id>               Related security (required for DIVIDENDS)
                            --shares <decimal>            Related shares (optional, e.g. for DIVIDENDS)
                            --fees <decimal>              Fee amount in transaction currency (optional)
                            --taxes <decimal>             Tax amount in transaction currency (optional)
                            --ex-date <YYYY-MM-DD>        Optional ex-dividend date
                            --note <text>                 Optional note
                            --source <text>               Optional source tag

                          add-portfolio <file>            Record a portfolio transaction (BUY, SELL, DELIVERY_*)
                            --portfolio <id>              Target securities portfolio (required)
                            --type <TYPE>                 BUY, SELL, DELIVERY_INBOUND, DELIVERY_OUTBOUND (required)
                            --security <id>               Security (required)
                            --date <ISO-DATE-OR-DT>       Date or datetime (required)
                            --shares <decimal>            Number of shares (required)
                            --amount <decimal>            Total net transaction amount (required)
                            --account <id>                Counterparty cash account for BUY/SELL
                                                          (default: portfolio's reference account)
                            --currency <CUR>              Currency (default: account or security currency)
                            --fees <decimal>              Fee amount in transaction currency (optional)
                            --taxes <decimal>             Tax amount in transaction currency (optional)
                            --forex-currency <CUR>        Foreign gross currency (with --forex-amount & --exchange-rate)
                            --forex-amount <decimal>      Gross value in foreign currency
                            --exchange-rate <decimal>     Exchange rate (1 forex unit -> transaction currency)
                            --note <text>                 Optional note
                            --source <text>               Optional source tag

                          transfer-account <file>         Transfer cash between two cash accounts
                            --from <account>              Source cash account (required)
                            --to <account>                Target cash account (required)
                            --date <ISO-DATE-OR-DT>       Date or datetime (required)
                            --amount <decimal>            Amount in source account currency (required)
                            --to-amount <decimal>         Amount in target currency (required if currencies differ)
                            --note <text>                 Optional note

                          transfer-portfolio <file>       Transfer securities between two portfolios
                            --from <portfolio>            Source portfolio (required)
                            --to <portfolio>              Target portfolio (required)
                            --security <id>               Security (required)
                            --date <ISO-DATE-OR-DT>       Date or datetime (required)
                            --shares <decimal>            Number of shares (required)
                            --amount <decimal>            Valuation amount (required)
                            --currency <CUR>              Currency (default: security or base currency)
                            --note <text>                 Optional note

                          delete <file> <uuid>            Delete a transaction (and its cross-entry if linked)

                        Save options (for add-*, transfer-*, delete):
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
        {
            throw CliException.usage("Missing subcommand for 'transactions' "
                            + "(expected: list, add-account, add-portfolio, transfer-account, transfer-portfolio, delete)");
        }

        String sub = args.get(0);
        List<String> rest = args.subList(1, args.size());

        switch (sub)
        {
            case "list":
                return list(ctx, rest);
            case "add-account":
                return addAccountTransaction(ctx, rest);
            case "add-portfolio":
                return addPortfolioTransaction(ctx, rest);
            case "transfer-account":
                return transferAccount(ctx, rest);
            case "transfer-portfolio":
                return transferPortfolio(ctx, rest);
            case "delete":
                return delete(ctx, rest);
            default:
                throw CliException.usage("Unknown 'transactions' subcommand: " + sub
                                + " (expected: list, add-account, add-portfolio, transfer-account, transfer-portfolio, delete)");
        }
    }

    private int list(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("account")
                        .option("portfolio")
                        .option("security")
                        .option("type")
                        .option("from")
                        .option("to")
                        .option("limit")
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        if (parsed.has("account") && parsed.has("portfolio"))
            throw CliException.usage("Specify either --account or --portfolio, not both");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        Account filterAccount = parsed.has("account")
                        ? EntityResolver.resolveAccount(client, parsed.get("account"))
                        : null;
        Portfolio filterPortfolio = parsed.has("portfolio")
                        ? EntityResolver.resolvePortfolio(client, parsed.get("portfolio"))
                        : null;
        Security filterSecurity = parsed.has("security")
                        ? EntityResolver.resolveSecurity(client, parsed.get("security"))
                        : null;
        String filterType = parsed.has("type") ? parsed.get("type").trim().toUpperCase(Locale.ROOT) : null;
        LocalDate from = parsed.has("from") ? ValueParser.parseDate("from", parsed.get("from")) : null;
        LocalDate to = parsed.has("to") ? ValueParser.parseDate("to", parsed.get("to")) : null;
        Integer limit = parsed.has("limit") ? ValueParser.parsePositiveInt("limit", parsed.get("limit")) : null;

        List<TransactionPair<?>> candidates = new ArrayList<>();
        if (filterAccount != null)
        {
            for (AccountTransaction t : filterAccount.getTransactions())
                candidates.add(new TransactionPair<>(filterAccount, t));
        }
        else if (filterPortfolio != null)
        {
            for (PortfolioTransaction t : filterPortfolio.getTransactions())
                candidates.add(new TransactionPair<>(filterPortfolio, t));
        }
        else
        {
            candidates.addAll(client.getAllTransactions());
        }

        List<TransactionPair<?>> filtered = candidates.stream()
                        .filter(tp -> filterSecurity == null || filterSecurity.equals(tp.getTransaction().getSecurity()))
                        .filter(tp -> filterType == null || typeName(tp.getTransaction()).equals(filterType))
                        .filter(tp -> from == null || !tp.getTransaction().getDateTime().toLocalDate().isBefore(from))
                        .filter(tp -> to == null || !tp.getTransaction().getDateTime().toLocalDate().isAfter(to))
                        .sorted((a, b) -> Transaction.BY_DATE.compare(a.getTransaction(), b.getTransaction()))
                        .toList();

        if (limit != null && filtered.size() > limit)
            filtered = filtered.subList(filtered.size() - limit, filtered.size());

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.envelope(filtered, JsonSerializer::transaction));
        }
        else
        {
            List<List<String>> rows = new ArrayList<>();
            for (TransactionPair<?> tp : filtered)
            {
                Transaction tx = tp.getTransaction();
                rows.add(List.of(
                                tx.getUUID(),
                                tx.getDateTime().toLocalDate().toString(),
                                typeName(tx),
                                tp.getOwner().toString(),
                                ValueParser.formatAmount(tx.getAmount()) + " " + tx.getCurrencyCode(),
                                tx.getShares() != 0 ? ValueParser.formatShares(tx.getShares()) : "",
                                tx.getSecurity() != null ? tx.getSecurity().getName() : "",
                                tx.getNote() != null ? tx.getNote() : ""));
            }
            ctx.printTable(List.of("UUID", "DATE", "TYPE", "OWNER", "AMOUNT", "SHARES", "SECURITY", "NOTE"), rows);
        }

        return CliException.EXIT_OK;
    }

    private int addAccountTransaction(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("account")
                        .option("type")
                        .option("date")
                        .option("amount")
                        .option("currency")
                        .option("security")
                        .option("shares")
                        .option("fees")
                        .option("taxes")
                        .option("ex-date")
                        .option("note")
                        .option("source")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        AccountTransaction.Type type = parseAccountTxType(parsed.require("type"));
        LocalDateTime dateTime = ValueParser.parseDateTime("date", parsed.require("date"));
        long amount = ValueParser.parseAmount("amount", parsed.require("amount"), true);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        Account account = EntityResolver.resolveAccount(client, parsed.require("account"));
        String currency = parsed.has("currency")
                        ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                        : account.getCurrencyCode();
        if (!account.getCurrencyCode().equals(currency))
        {
            throw CliException.validation("Transaction currency '" + currency + "' does not match account '"
                            + account.getName() + "' currency '" + account.getCurrencyCode() + "'");
        }

        Security security = parsed.has("security")
                        ? EntityResolver.resolveSecurity(client, parsed.get("security"))
                        : null;
        if (type == AccountTransaction.Type.DIVIDENDS && security == null)
            throw CliException.usage("DIVIDENDS transactions require --security");

        AccountTransaction tx = new AccountTransaction();
        tx.setType(type);
        tx.setDateTime(dateTime);
        tx.setCurrencyCode(currency);
        tx.setAmount(amount);
        if (security != null)
            tx.setSecurity(security);
        if (parsed.has("shares"))
            tx.setShares(ValueParser.parseShares("shares", parsed.get("shares"), true));
        if (parsed.has("ex-date"))
            tx.setExDate(ValueParser.parseDateTime("ex-date", parsed.get("ex-date")));
        if (parsed.has("fees"))
        {
            long fees = ValueParser.parseAmount("fees", parsed.get("fees"), true);
            if (fees > 0)
                tx.addUnit(new Unit(Unit.Type.FEE, Money.of(currency, fees)));
        }
        if (parsed.has("taxes"))
        {
            long taxes = ValueParser.parseAmount("taxes", parsed.get("taxes"), true);
            if (taxes > 0)
                tx.addUnit(new Unit(Unit.Type.TAX, Money.of(currency, taxes)));
        }
        if (parsed.has("note"))
            tx.setNote(parsed.get("note"));
        if (parsed.has("source"))
            tx.setSource(parsed.get("source"));

        account.addTransaction(tx);
        client.markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        TransactionPair<AccountTransaction> pair = new TransactionPair<>(account, tx);
        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("transaction", JsonSerializer.transaction(pair));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Added " + type.name() + " (" + tx.getUUID() + ") on account '" + account.getName()
                            + "' for " + ValueParser.formatAmount(amount) + " " + currency + " -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int addPortfolioTransaction(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("portfolio")
                        .option("account")
                        .option("type")
                        .option("security")
                        .option("date")
                        .option("shares")
                        .option("amount")
                        .option("currency")
                        .option("fees")
                        .option("taxes")
                        .option("forex-currency")
                        .option("forex-amount")
                        .option("exchange-rate")
                        .option("note")
                        .option("source")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        PortfolioTransaction.Type type = parsePortfolioTxType(parsed.require("type"));
        LocalDateTime dateTime = ValueParser.parseDateTime("date", parsed.require("date"));
        long shares = ValueParser.parseShares("shares", parsed.require("shares"), false);
        long amount = ValueParser.parseAmount("amount", parsed.require("amount"), true);
        long fees = parsed.has("fees") ? ValueParser.parseAmount("fees", parsed.get("fees"), true) : 0L;
        long taxes = parsed.has("taxes") ? ValueParser.parseAmount("taxes", parsed.get("taxes"), true) : 0L;

        if (type.isPurchase() && fees + taxes > amount)
        {
            throw CliException.validation("Sum of fees and taxes (" + ValueParser.formatAmount(fees + taxes)
                            + ") cannot exceed total net amount (" + ValueParser.formatAmount(amount) + ")");
        }

        boolean hasForex = parsed.has("forex-currency") || parsed.has("forex-amount") || parsed.has("exchange-rate");
        if (hasForex && (!parsed.has("forex-currency") || !parsed.has("forex-amount") || !parsed.has("exchange-rate")))
        {
            throw CliException.usage(
                            "Forex gross value requires all three options: --forex-currency, --forex-amount, and --exchange-rate");
        }

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        Portfolio portfolio = EntityResolver.resolvePortfolio(client, parsed.require("portfolio"));
        Security security = EntityResolver.resolveSecurity(client, parsed.require("security"));

        PortfolioTransaction ptx;
        if (type == PortfolioTransaction.Type.BUY || type == PortfolioTransaction.Type.SELL)
        {
            Account account = parsed.has("account")
                            ? EntityResolver.resolveAccount(client, parsed.get("account"))
                            : portfolio.getReferenceAccount();
            if (account == null)
            {
                throw CliException.usage("Portfolio '" + portfolio.getName()
                                + "' has no reference account. Specify --account <id-or-name>.");
            }

            String currency = parsed.has("currency")
                            ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                            : account.getCurrencyCode();
            if (!account.getCurrencyCode().equals(currency))
            {
                throw CliException.validation("Transaction currency '" + currency + "' does not match account '"
                                + account.getName() + "' currency '" + account.getCurrencyCode() + "'");
            }

            BuySellEntry entry = new BuySellEntry(portfolio, account);
            entry.setType(type);
            entry.setDate(dateTime);
            entry.setSecurity(security);
            entry.setShares(shares);
            entry.setCurrencyCode(currency);
            entry.setAmount(amount);
            if (parsed.has("note"))
                entry.setNote(parsed.get("note"));
            if (parsed.has("source"))
                entry.setSource(parsed.get("source"));

            ptx = entry.getPortfolioTransaction();
            attachUnits(ptx, currency, fees, taxes, hasForex, parsed);
            entry.insert();
        }
        else
        {
            String defaultCurrency = security.getCurrencyCode() != null ? security.getCurrencyCode()
                            : client.getBaseCurrency();
            String currency = parsed.has("currency")
                            ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                            : defaultCurrency;

            ptx = new PortfolioTransaction();
            ptx.setType(type);
            ptx.setDateTime(dateTime);
            ptx.setSecurity(security);
            ptx.setShares(shares);
            ptx.setCurrencyCode(currency);
            ptx.setAmount(amount);
            if (parsed.has("note"))
                ptx.setNote(parsed.get("note"));
            if (parsed.has("source"))
                ptx.setSource(parsed.get("source"));

            attachUnits(ptx, currency, fees, taxes, hasForex, parsed);
            portfolio.addTransaction(ptx);
        }

        client.markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        TransactionPair<PortfolioTransaction> pair = new TransactionPair<>(portfolio, ptx);
        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("transaction", JsonSerializer.transaction(pair));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Added " + type.name() + " (" + ptx.getUUID() + ") on portfolio '" + portfolio.getName()
                            + "' for " + ValueParser.formatShares(shares) + " x " + security.getName() + " ("
                            + ValueParser.formatAmount(amount) + " " + ptx.getCurrencyCode() + ") -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int transferAccount(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("from")
                        .option("to")
                        .option("date")
                        .option("amount")
                        .option("to-amount")
                        .option("note")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        LocalDateTime dateTime = ValueParser.parseDateTime("date", parsed.require("date"));
        long fromAmount = ValueParser.parseAmount("amount", parsed.require("amount"), false);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        Account fromAccount = EntityResolver.resolveAccount(client, parsed.require("from"));
        Account toAccount = EntityResolver.resolveAccount(client, parsed.require("to"));

        if (fromAccount.equals(toAccount))
            throw CliException.validation("Source and target accounts must be different");

        boolean sameCurrency = fromAccount.getCurrencyCode().equals(toAccount.getCurrencyCode());
        long toAmount;
        if (sameCurrency)
        {
            toAmount = parsed.has("to-amount")
                            ? ValueParser.parseAmount("to-amount", parsed.get("to-amount"), false)
                            : fromAmount;
            if (toAmount != fromAmount)
                throw CliException.validation("--to-amount must equal --amount for same-currency transfers");
        }
        else
        {
            if (!parsed.has("to-amount"))
            {
                throw CliException.usage("Cross-currency account transfer (" + fromAccount.getCurrencyCode() + " -> "
                                + toAccount.getCurrencyCode() + ") requires --to-amount");
            }
            toAmount = ValueParser.parseAmount("to-amount", parsed.get("to-amount"), false);
        }

        AccountTransferEntry entry = new AccountTransferEntry(fromAccount, toAccount);
        entry.setDate(dateTime);
        entry.getSourceTransaction().setCurrencyCode(fromAccount.getCurrencyCode());
        entry.getSourceTransaction().setAmount(fromAmount);
        entry.getTargetTransaction().setCurrencyCode(toAccount.getCurrencyCode());
        entry.getTargetTransaction().setAmount(toAmount);
        if (!sameCurrency)
        {
            BigDecimal rate = BigDecimal.valueOf(fromAmount).divide(BigDecimal.valueOf(toAmount),
                            name.abuchen.portfolio.money.Values.MC);
            entry.getSourceTransaction().addUnit(new Unit(Unit.Type.GROSS_VALUE,
                            Money.of(fromAccount.getCurrencyCode(), fromAmount),
                            Money.of(toAccount.getCurrencyCode(), toAmount), rate));
        }
        if (parsed.has("note"))
            entry.setNote(parsed.get("note"));

        entry.insert();
        client.markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        TransactionPair<AccountTransaction> pair = new TransactionPair<>(fromAccount, entry.getSourceTransaction());
        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("transaction", JsonSerializer.transaction(pair));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Transferred " + ValueParser.formatAmount(fromAmount) + " " + fromAccount.getCurrencyCode()
                            + " from '" + fromAccount.getName() + "' to '" + toAccount.getName() + "' ("
                            + ValueParser.formatAmount(toAmount) + " " + toAccount.getCurrencyCode() + ") -> "
                            + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int transferPortfolio(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("from")
                        .option("to")
                        .option("security")
                        .option("date")
                        .option("shares")
                        .option("amount")
                        .option("currency")
                        .option("note")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        LocalDateTime dateTime = ValueParser.parseDateTime("date", parsed.require("date"));
        long shares = ValueParser.parseShares("shares", parsed.require("shares"), false);
        long amount = ValueParser.parseAmount("amount", parsed.require("amount"), true);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        Portfolio fromPortfolio = EntityResolver.resolvePortfolio(client, parsed.require("from"));
        Portfolio toPortfolio = EntityResolver.resolvePortfolio(client, parsed.require("to"));
        if (fromPortfolio.equals(toPortfolio))
            throw CliException.validation("Source and target portfolios must be different");

        Security security = EntityResolver.resolveSecurity(client, parsed.require("security"));
        String defaultCurrency = security.getCurrencyCode() != null ? security.getCurrencyCode()
                        : client.getBaseCurrency();
        String currency = parsed.has("currency")
                        ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                        : defaultCurrency;

        PortfolioTransferEntry entry = new PortfolioTransferEntry(fromPortfolio, toPortfolio);
        entry.setDate(dateTime);
        entry.setSecurity(security);
        entry.setShares(shares);
        entry.setCurrencyCode(currency);
        entry.setAmount(amount);
        if (parsed.has("note"))
            entry.setNote(parsed.get("note"));

        entry.insert();
        client.markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        TransactionPair<PortfolioTransaction> pair = new TransactionPair<>(fromPortfolio, entry.getSourceTransaction());
        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("transaction", JsonSerializer.transaction(pair));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Transferred " + ValueParser.formatShares(shares) + " x '" + security.getName()
                            + "' from '" + fromPortfolio.getName() + "' to '" + toPortfolio.getName() + "' -> "
                            + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int delete(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().withSaveOptions().parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String uuid = parsed.requirePositional(1, "uuid");
        parsed.rejectExtraPositionals(2);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        var client = loaded.client();

        TransactionPair<?> pair = EntityResolver.resolveTransaction(client, uuid);
        String crossUuid = pair.getTransaction().getCrossEntry() != null
                        ? pair.getTransaction().getCrossEntry().getCrossTransaction(pair.getTransaction()).getUUID()
                        : null;

        deletePair(pair, client);
        client.markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("deletedUuid", pair.getTransaction().getUUID());
            if (crossUuid != null)
                out.addProperty("deletedCounterpartyUuid", crossUuid);
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            String extra = crossUuid != null ? " (and linked cross-entry " + crossUuid + ")" : "";
            ctx.printLine("Deleted transaction " + pair.getTransaction().getUUID() + extra + " -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Transaction> void deletePair(TransactionPair<T> pair,
                    name.abuchen.portfolio.model.Client client)
    {
        TransactionOwner<T> owner = (TransactionOwner<T>) pair.getOwner();
        owner.deleteTransaction(pair.getTransaction(), client);
    }

    private static void attachUnits(PortfolioTransaction ptx, String currency, long fees, long taxes, boolean hasForex,
                    ArgParser.ParsedArgs parsed)
    {
        if (fees > 0)
            ptx.addUnit(new Unit(Unit.Type.FEE, Money.of(currency, fees)));
        if (taxes > 0)
            ptx.addUnit(new Unit(Unit.Type.TAX, Money.of(currency, taxes)));

        if (hasForex)
        {
            String forexCurrency = ValueParser.parseCurrency("forex-currency", parsed.get("forex-currency"));
            long forexAmount = ValueParser.parseAmount("forex-amount", parsed.get("forex-amount"), false);
            BigDecimal rate = ValueParser.parsePositiveDecimal("exchange-rate", parsed.get("exchange-rate"));
            Money grossValue = ptx.getGrossValue();
            try
            {
                ptx.addUnit(new Unit(Unit.Type.GROSS_VALUE, grossValue, Money.of(forexCurrency, forexAmount), rate));
            }
            catch (IllegalArgumentException e)
            {
                throw CliException.validation("Invalid forex gross value: " + e.getMessage());
            }
        }
    }

    private static AccountTransaction.Type parseAccountTxType(String value)
    {
        String normalized = value.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try
        {
            AccountTransaction.Type type = AccountTransaction.Type.valueOf(normalized);
            switch (type)
            {
                case BUY:
                case SELL:
                    throw CliException.usage("Use 'transactions add-portfolio' to record " + type.name()
                                    + " transactions");
                case TRANSFER_IN:
                case TRANSFER_OUT:
                    throw CliException.usage("Use 'transactions transfer-account' to record account transfers");
                default:
                    return type;
            }
        }
        catch (IllegalArgumentException e)
        {
            throw CliException.usage("Invalid account transaction type '" + value
                            + "'. Valid types: DEPOSIT, REMOVAL, INTEREST, INTEREST_CHARGE, DIVIDENDS, FEES, FEES_REFUND, TAXES, TAX_REFUND");
        }
    }

    private static PortfolioTransaction.Type parsePortfolioTxType(String value)
    {
        String normalized = value.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try
        {
            PortfolioTransaction.Type type = PortfolioTransaction.Type.valueOf(normalized);
            switch (type)
            {
                case TRANSFER_IN:
                case TRANSFER_OUT:
                    throw CliException.usage("Use 'transactions transfer-portfolio' to record portfolio transfers");
                default:
                    return type;
            }
        }
        catch (IllegalArgumentException e)
        {
            throw CliException.usage("Invalid portfolio transaction type '" + value
                            + "'. Valid types: BUY, SELL, DELIVERY_INBOUND, DELIVERY_OUTBOUND");
        }
    }

    private static String typeName(Transaction tx)
    {
        if (tx instanceof PortfolioTransaction ptx)
            return ptx.getType().name();
        if (tx instanceof AccountTransaction atx)
            return atx.getType().name();
        return "";
    }
}
