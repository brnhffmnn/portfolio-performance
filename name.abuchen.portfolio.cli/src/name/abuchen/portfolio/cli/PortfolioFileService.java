package name.abuchen.portfolio.cli;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Set;

import org.eclipse.core.runtime.NullProgressMonitor;

import name.abuchen.portfolio.cli.CliContext.PasswordSource;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.ClientFactory;
import name.abuchen.portfolio.model.SaveFlag;

/**
 * Handles reading, creating, converting, and atomically saving Portfolio
 * Performance files across all XML and binary (compressed &amp; encrypted)
 * formats via {@link ClientFactory}.
 */
@SuppressWarnings("nls")
public final class PortfolioFileService
{
    public record LoadedPortfolio(Client client, Path path, FileFormat format, Set<SaveFlag> saveFlags)
    {
    }

    public record SaveResult(Path path, FileFormat format, Set<SaveFlag> saveFlags, Path backupPath)
    {
    }

    private PortfolioFileService()
    {
    }

    public static LoadedPortfolio load(Path path, CliContext ctx)
    {
        Path normalized = path.toAbsolutePath().normalize();
        if (!Files.exists(normalized))
            throw CliException.io("Portfolio file not found: " + normalized);
        if (!Files.isRegularFile(normalized))
            throw CliException.io("Path is not a regular file: " + normalized);

        File file = normalized.toFile();
        boolean encrypted = ClientFactory.isEncrypted(file);
        char[] password = null;

        try
        {
            if (encrypted)
            {
                password = ctx.resolvePassword(ctx.passwordSource(), true,
                                "Password for " + normalized.getFileName() + ": ");
                if (password == null)
                {
                    throw CliException.passwordRequired("Portfolio file '" + normalized
                                    + "' is encrypted. Provide --password, --password-env, --password-file, or --password-stdin.");
                }
            }

            ctx.logVerbose("Loading portfolio file " + normalized + (encrypted ? " (encrypted)" : ""));
            Client client = ClientFactory.load(file, password, new NullProgressMonitor());
            Set<SaveFlag> flags = ClientFactory.getSaveFlags(client);
            FileFormat format = FileFormat.fromSaveFlags(flags);
            ctx.logVerbose("Loaded format=" + format.getCliName() + " flags=" + flags);
            return new LoadedPortfolio(client, normalized, format, flags);
        }
        catch (IOException e)
        {
            throw CliException.io("Failed to load portfolio file '" + normalized + "': " + e.getMessage(), e);
        }
        finally
        {
            zero(password);
        }
    }

    public static SaveResult createNew(Path path, String baseCurrency, FileFormat format, char[] password,
                    boolean force, CliContext ctx)
    {
        Client client = new Client();
        client.setBaseCurrency(baseCurrency);
        return saveNew(client, path, format, password, force, ctx);
    }

    public static SaveResult saveNew(Client client, Path path, FileFormat format, char[] password, boolean force,
                    CliContext ctx)
    {
        Path normalized = path.toAbsolutePath().normalize();
        if (Files.exists(normalized) && !force)
            throw CliException.conflict("Target file already exists: " + normalized + " (pass --force to overwrite)");

        if (format.isEncrypted() && (password == null || password.length == 0))
        {
            throw CliException.passwordRequired("Format '" + format.getCliName()
                            + "' requires a password (--password, --password-env, --password-file, or --password-stdin).");
        }

        return writeAtomic(client, normalized, format, password, false, ctx);
    }

    public static SaveResult saveModified(LoadedPortfolio loaded, ArgParser.ParsedArgs args, CliContext ctx)
    {
        Path target = args.has("output") ? Path.of(args.get("output")).toAbsolutePath().normalize() : loaded.path();
        boolean backup = args.has("backup");
        boolean explicitFormat = args.has("format");
        FileFormat targetFormat = explicitFormat ? FileFormat.parse(args.get("format")) : loaded.format();

        PasswordSource newPasswordSource = extractNewPasswordSource(args);
        char[] savePassword = null;

        try
        {
            boolean useSaveAs = explicitFormat || newPasswordSource.isConfigured();

            if (targetFormat.isEncrypted())
            {
                if (newPasswordSource.isConfigured())
                {
                    savePassword = ctx.resolvePassword(newPasswordSource, true,
                                    "New password for " + target.getFileName() + ": ");
                }
                else if (useSaveAs)
                {
                    // When explicitly converting to an encrypted format, reuse
                    // the provided password if available, or prompt.
                    savePassword = ctx.resolvePassword(ctx.passwordSource(), true,
                                    "Password for " + target.getFileName() + ": ");
                }

                if (useSaveAs && (savePassword == null || savePassword.length == 0))
                {
                    throw CliException.passwordRequired("Saving in encrypted format '" + targetFormat.getCliName()
                                    + "' requires a password (--new-password / --password).");
                }
            }

            if (useSaveAs)
            {
                return writeAtomic(loaded.client(), target, targetFormat, savePassword, backup, ctx);
            }
            else
            {
                return writeAtomicPreservingFormat(loaded.client(), target, backup, ctx);
            }
        }
        finally
        {
            zero(savePassword);
        }
    }

    public static SaveResult convert(LoadedPortfolio loaded, Path outputPath, FileFormat targetFormat,
                    PasswordSource newPasswordSource, boolean force, CliContext ctx)
    {
        Path target = outputPath.toAbsolutePath().normalize();
        if (Files.exists(target) && !force)
            throw CliException.conflict("Target file already exists: " + target + " (pass --force to overwrite)");

        char[] password = null;
        try
        {
            if (targetFormat.isEncrypted())
            {
                PasswordSource source = newPasswordSource.isConfigured() ? newPasswordSource : ctx.passwordSource();
                password = ctx.resolvePassword(source, true, "Password for " + target.getFileName() + ": ");
                if (password == null || password.length == 0)
                {
                    throw CliException.passwordRequired("Target format '" + targetFormat.getCliName()
                                    + "' requires a password (--new-password, --new-password-env, --new-password-file, or --password).");
                }
            }

            return writeAtomic(loaded.client(), target, targetFormat, password, false, ctx);
        }
        finally
        {
            zero(password);
        }
    }

    public static PasswordSource extractNewPasswordSource(ArgParser.ParsedArgs args)
    {
        return new PasswordSource(args.get("new-password"), args.get("new-password-env"),
                        args.get("new-password-file"), false);
    }

    private static SaveResult writeAtomic(Client client, Path target, FileFormat format, char[] password,
                    boolean backup, CliContext ctx)
    {
        return executeAtomicWrite(client, target, backup, ctx,
                        tempFile -> ClientFactory.saveAs(client, tempFile, password, format.getSaveFlags()));
    }

    private static SaveResult writeAtomicPreservingFormat(Client client, Path target, boolean backup, CliContext ctx)
    {
        return executeAtomicWrite(client, target, backup, ctx, tempFile -> ClientFactory.save(client, tempFile));
    }

    @FunctionalInterface
    private interface FileWriterAction
    {
        void write(File tempFile) throws IOException;
    }

    private static SaveResult executeAtomicWrite(Client client, Path target, boolean backup, CliContext ctx,
                    FileWriterAction writerAction)
    {
        Path parent = target.getParent();
        Path tempPath = null;
        try
        {
            if (parent != null)
                Files.createDirectories(parent);

            Path backupPath = null;
            if (backup && Files.exists(target))
            {
                backupPath = target.resolveSibling(target.getFileName().toString() + ".backup");
                Files.copy(target, backupPath, StandardCopyOption.REPLACE_EXISTING);
                ctx.logVerbose("Created backup at " + backupPath);
            }

            Path tempDir = parent != null ? parent : Path.of(".");
            tempPath = Files.createTempFile(tempDir, ".portfolio-cli-", ".tmp");
            writerAction.write(tempPath.toFile());

            moveReplacing(tempPath, target);
            tempPath = null;

            Set<SaveFlag> flags = ClientFactory.getSaveFlags(client);
            FileFormat format = FileFormat.fromSaveFlags(flags);
            ctx.logVerbose("Saved " + target + " format=" + format.getCliName() + " flags=" + flags);
            return new SaveResult(target, format, flags, backupPath);
        }
        catch (IOException e)
        {
            throw CliException.io("Failed to save portfolio file '" + target + "': " + e.getMessage(), e);
        }
        finally
        {
            if (tempPath != null)
            {
                try
                {
                    Files.deleteIfExists(tempPath);
                }
                catch (IOException ignore)
                {
                    // best effort cleanup
                }
            }
        }
    }

    private static void moveReplacing(Path source, Path target) throws IOException
    {
        try
        {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        catch (AtomicMoveNotSupportedException e)
        {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void zero(char[] chars)
    {
        if (chars != null)
            Arrays.fill(chars, '\0');
    }
}
