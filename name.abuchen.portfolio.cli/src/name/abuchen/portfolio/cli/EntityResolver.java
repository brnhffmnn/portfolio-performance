package name.abuchen.portfolio.cli;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Transaction;
import name.abuchen.portfolio.model.TransactionPair;
import name.abuchen.portfolio.model.Watchlist;

/**
 * Resolves model entities by UUID or human-friendly identifiers (name, ISIN,
 * WKN, ticker symbol) while failing cleanly on ambiguity.
 */
@SuppressWarnings("nls")
public final class EntityResolver
{
    private EntityResolver()
    {
    }

    public static Account resolveAccount(Client client, String identifier)
    {
        if (identifier == null || identifier.isBlank())
            throw CliException.usage("Account identifier must not be empty");

        String query = identifier.trim();

        for (Account account : client.getAccounts())
        {
            if (query.equals(account.getUUID()))
                return account;
        }

        List<Account> matches = client.getAccounts().stream()
                        .filter(a -> a.getName() != null && a.getName().equalsIgnoreCase(query))
                        .toList();

        return requireSingle("account", query, matches, a -> a.getName() + " (" + a.getUUID() + ")");
    }

    public static Portfolio resolvePortfolio(Client client, String identifier)
    {
        if (identifier == null || identifier.isBlank())
            throw CliException.usage("Portfolio identifier must not be empty");

        String query = identifier.trim();

        for (Portfolio portfolio : client.getPortfolios())
        {
            if (query.equals(portfolio.getUUID()))
                return portfolio;
        }

        List<Portfolio> matches = client.getPortfolios().stream()
                        .filter(p -> p.getName() != null && p.getName().equalsIgnoreCase(query))
                        .toList();

        return requireSingle("portfolio", query, matches, p -> p.getName() + " (" + p.getUUID() + ")");
    }

    public static Security resolveSecurity(Client client, String identifier)
    {
        if (identifier == null || identifier.isBlank())
            throw CliException.usage("Security identifier must not be empty");

        String query = identifier.trim();

        for (Security security : client.getSecurities())
        {
            if (query.equals(security.getUUID()))
                return security;
        }

        List<Security> byIsin = client.getSecurities().stream()
                        .filter(s -> s.getIsin() != null && s.getIsin().equalsIgnoreCase(query))
                        .toList();
        if (!byIsin.isEmpty())
            return requireSingle("security", query, byIsin, EntityResolver::describeSecurity);

        List<Security> byWkn = client.getSecurities().stream()
                        .filter(s -> s.getWkn() != null && s.getWkn().equalsIgnoreCase(query))
                        .toList();
        if (!byWkn.isEmpty())
            return requireSingle("security", query, byWkn, EntityResolver::describeSecurity);

        List<Security> byTicker = client.getSecurities().stream()
                        .filter(s -> s.getTickerSymbol() != null && s.getTickerSymbol().equalsIgnoreCase(query))
                        .toList();
        if (!byTicker.isEmpty())
            return requireSingle("security", query, byTicker, EntityResolver::describeSecurity);

        List<Security> byName = client.getSecurities().stream()
                        .filter(s -> s.getName() != null && s.getName().equalsIgnoreCase(query))
                        .toList();
        return requireSingle("security", query, byName, EntityResolver::describeSecurity);
    }

    public static Watchlist resolveWatchlist(Client client, String name)
    {
        if (name == null || name.isBlank())
            throw CliException.usage("Watchlist name must not be empty");

        String query = name.trim();

        List<Watchlist> exact = client.getWatchlists().stream()
                        .filter(w -> query.equals(w.getName()))
                        .toList();
        if (exact.size() == 1)
            return exact.get(0);
        if (exact.size() > 1)
            throw CliException.ambiguous("Multiple watchlists match '" + query + "'");

        List<Watchlist> matches = client.getWatchlists().stream()
                        .filter(w -> w.getName() != null && w.getName().equalsIgnoreCase(query))
                        .toList();

        if (matches.isEmpty())
            throw CliException.notFound("No watchlist found matching '" + query + "'");

        if (matches.size() > 1)
        {
            String candidates = matches.stream().map(Watchlist::getName).collect(Collectors.joining(", "));
            throw CliException.ambiguous("Multiple watchlists match '" + query + "': " + candidates);
        }

        return matches.get(0);
    }

    public static TransactionPair<?> resolveTransaction(Client client, String uuid)
    {
        if (uuid == null || uuid.isBlank())
            throw CliException.usage("Transaction UUID must not be empty");

        String query = uuid.trim();

        for (Portfolio portfolio : client.getPortfolios())
        {
            for (var tx : portfolio.getTransactions())
            {
                if (query.equals(tx.getUUID()))
                    return new TransactionPair<>(portfolio, tx);
            }
        }

        for (Account account : client.getAccounts())
        {
            for (var tx : account.getTransactions())
            {
                if (query.equals(tx.getUUID()))
                    return new TransactionPair<>(account, tx);
            }
        }

        throw CliException.notFound("Transaction not found: " + query);
    }

    public static boolean isTransactionReferencedBySecurity(Client client, Security security)
    {
        for (Account account : client.getAccounts())
        {
            for (Transaction tx : account.getTransactions())
            {
                if (security.equals(tx.getSecurity()))
                    return true;
            }
        }
        for (Portfolio portfolio : client.getPortfolios())
        {
            for (Transaction tx : portfolio.getTransactions())
            {
                if (security.equals(tx.getSecurity()))
                    return true;
            }
        }
        return client.getPlans().stream().anyMatch(plan -> security.equals(plan.getSecurity()));
    }

    private static <T> T requireSingle(String kind, String query, List<T> matches, Function<T, String> formatter)
    {
        if (matches.isEmpty())
            throw CliException.notFound("No " + kind + " found matching '" + query + "'");

        if (matches.size() > 1)
        {
            String candidates = matches.stream().map(formatter).collect(Collectors.joining(", "));
            throw CliException.ambiguous("Multiple " + kind + "s match '" + query + "'. Specify UUID instead: "
                            + candidates);
        }

        return matches.get(0);
    }

    private static String describeSecurity(Security security)
    {
        return security.getName() + " (" + security.getUUID() + ")";
    }
}
