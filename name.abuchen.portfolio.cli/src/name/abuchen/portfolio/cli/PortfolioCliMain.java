package name.abuchen.portfolio.cli;

import java.io.Console;

/**
 * Main entry point for the standalone headless Portfolio Performance CLI.
 */
@SuppressWarnings("nls")
public final class PortfolioCliMain
{
    private PortfolioCliMain()
    {
    }

    public static void main(String[] args)
    {
        // Guarantee headless execution and avoid JDK XML attribute limits on
        // large portfolio XML files even if invoked directly without the
        // bundled launcher script.
        System.setProperty("java.awt.headless", "true");
        if (System.getProperty("jdk.xml.elementAttributeLimit") == null)
            System.setProperty("jdk.xml.elementAttributeLimit", "0");

        Console console = System.console();
        CliContext.PasswordPrompter prompter = console != null ? prompt -> console.readPassword("%s", prompt) : null;

        PortfolioCli cli = new PortfolioCli(System.out, System.err, System.in, System::getenv, prompter);
        int exitCode = cli.run(args);
        System.exit(exitCode);
    }
}
