package name.abuchen.portfolio.cli;

@SuppressWarnings("nls")
public class CliException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    public static final int EXIT_OK = 0;
    public static final int EXIT_ERROR = 1;
    public static final int EXIT_USAGE = 2;

    private final int exitCode;
    private final String errorCode;

    public CliException(int exitCode, String errorCode, String message)
    {
        super(message);
        this.exitCode = exitCode;
        this.errorCode = errorCode;
    }

    public CliException(int exitCode, String errorCode, String message, Throwable cause)
    {
        super(message, cause);
        this.exitCode = exitCode;
        this.errorCode = errorCode;
    }

    public int getExitCode()
    {
        return exitCode;
    }

    public String getErrorCode()
    {
        return errorCode;
    }

    public static CliException usage(String message)
    {
        return new CliException(EXIT_USAGE, "usage-error", message);
    }

    public static CliException validation(String message)
    {
        return new CliException(EXIT_USAGE, "validation-error", message);
    }

    public static CliException notFound(String message)
    {
        return new CliException(EXIT_ERROR, "not-found", message);
    }

    public static CliException ambiguous(String message)
    {
        return new CliException(EXIT_ERROR, "ambiguous", message);
    }

    public static CliException conflict(String message)
    {
        return new CliException(EXIT_ERROR, "conflict", message);
    }

    public static CliException passwordRequired(String message)
    {
        return new CliException(EXIT_USAGE, "password-required", message);
    }

    public static CliException io(String message, Throwable cause)
    {
        return new CliException(EXIT_ERROR, "io-error", message, cause);
    }

    public static CliException io(String message)
    {
        return new CliException(EXIT_ERROR, "io-error", message);
    }
}
