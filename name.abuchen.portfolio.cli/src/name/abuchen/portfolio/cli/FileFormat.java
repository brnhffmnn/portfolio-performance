package name.abuchen.portfolio.cli;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import name.abuchen.portfolio.model.ClientFileType;
import name.abuchen.portfolio.model.SaveFlag;

/**
 * Supported portfolio file formats exposed by the CLI, mapped directly onto
 * Portfolio Performance's {@link ClientFileType} and {@link SaveFlag} model.
 */
@SuppressWarnings("nls")
public enum FileFormat
{
    XML("xml", ClientFileType.XML, "Plain XML (XPath references)"),
    XML_ID("xml-id", ClientFileType.XML_ID, "Plain XML (ID references)"),
    XML_ZIP("xml-zip", ClientFileType.XML_ZIP, "ZIP-compressed XML"),
    XML_AES256("xml-aes256", ClientFileType.XML_AES256, "AES-256 encrypted XML"),
    XML_AES128("xml-aes128", ClientFileType.XML_AES128, "AES-128 encrypted XML"),
    BINARY("binary", ClientFileType.BINARY, "Compressed binary Protocol Buffers (.portfolio)"),
    BINARY_AES256("binary-aes256", ClientFileType.BINARY_AES256, "AES-256 encrypted binary Protocol Buffers (.portfolio)");

    private final String cliName;
    private final ClientFileType clientFileType;
    private final String description;

    FileFormat(String cliName, ClientFileType clientFileType, String description)
    {
        this.cliName = cliName;
        this.clientFileType = clientFileType;
        this.description = description;
    }

    public String getCliName()
    {
        return cliName;
    }

    public ClientFileType getClientFileType()
    {
        return clientFileType;
    }

    public String getDescription()
    {
        return description;
    }

    public String getDefaultExtension()
    {
        return clientFileType.getExtension();
    }

    public Set<SaveFlag> getSaveFlags()
    {
        return EnumSet.copyOf(clientFileType.getFlags());
    }

    public boolean isEncrypted()
    {
        return clientFileType.getFlags().contains(SaveFlag.ENCRYPTED);
    }

    public boolean isBinary()
    {
        return clientFileType.getFlags().contains(SaveFlag.BINARY);
    }

    public static FileFormat parse(String value)
    {
        if (value == null || value.isBlank())
            throw CliException.usage("Format must not be empty. Supported formats: " + supportedNames());

        String normalized = value.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        for (FileFormat format : values())
        {
            if (format.cliName.equals(normalized))
                return format;
        }

        // convenient aliases
        switch (normalized)
        {
            case "protobuf":
            case "pb":
            case "portfolio":
                return BINARY;
            case "binary-encrypted":
            case "encrypted":
                return BINARY_AES256;
            case "xml-encrypted":
                return XML_AES256;
            case "zip":
                return XML_ZIP;
            default:
                throw CliException.usage("Unknown format '" + value + "'. Supported formats: " + supportedNames());
        }
    }

    /**
     * Infers a target format from a file path extension when the user did not
     * specify {@code --format}.
     */
    public static FileFormat inferFromPath(Path path, boolean hasPassword)
    {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".xml"))
            return XML;
        if (name.endsWith(".zip"))
            return XML_ZIP;
        if (name.endsWith(".portfolio"))
            return hasPassword ? BINARY_AES256 : BINARY;

        throw CliException.usage("Cannot infer portfolio file format from '" + path.getFileName()
                        + "'. Use .xml, .zip, or .portfolio extension, or pass --format <" + supportedNames() + ">.");
    }

    /**
     * Identifies the canonical format corresponding to a loaded client's save
     * flags.
     */
    public static FileFormat fromSaveFlags(Set<SaveFlag> flags)
    {
        if (flags == null || flags.isEmpty())
            return XML;

        if (flags.contains(SaveFlag.BINARY))
            return flags.contains(SaveFlag.ENCRYPTED) ? BINARY_AES256 : BINARY;

        if (flags.contains(SaveFlag.ENCRYPTED))
            return flags.contains(SaveFlag.AES128) ? XML_AES128 : XML_AES256;

        if (flags.contains(SaveFlag.COMPRESSED))
            return XML_ZIP;

        if (flags.contains(SaveFlag.ID_REFERENCES))
            return XML_ID;

        return XML;
    }

    public static String supportedNames()
    {
        return java.util.Arrays.stream(values()).map(FileFormat::getCliName).collect(Collectors.joining(", "));
    }
}
