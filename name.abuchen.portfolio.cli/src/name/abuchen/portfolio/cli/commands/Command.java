package name.abuchen.portfolio.cli.commands;

import java.util.List;

import name.abuchen.portfolio.cli.CliContext;

public interface Command
{
    String name();

    String summary();

    String usage();

    int execute(CliContext ctx, List<String> args);
}
