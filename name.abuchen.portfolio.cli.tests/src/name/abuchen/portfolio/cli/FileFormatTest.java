package name.abuchen.portfolio.cli;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;

import java.nio.file.Path;
import java.util.EnumSet;

import org.junit.Test;

import name.abuchen.portfolio.model.SaveFlag;

@SuppressWarnings("nls")
public class FileFormatTest
{
    @Test
    public void testParseCanonicalNamesAndAliases()
    {
        assertThat(FileFormat.parse("xml"), is(FileFormat.XML));
        assertThat(FileFormat.parse("xml-id"), is(FileFormat.XML_ID));
        assertThat(FileFormat.parse("xml_id"), is(FileFormat.XML_ID));
        assertThat(FileFormat.parse("xml-zip"), is(FileFormat.XML_ZIP));
        assertThat(FileFormat.parse("xml-aes256"), is(FileFormat.XML_AES256));
        assertThat(FileFormat.parse("xml-aes128"), is(FileFormat.XML_AES128));
        assertThat(FileFormat.parse("binary"), is(FileFormat.BINARY));
        assertThat(FileFormat.parse("protobuf"), is(FileFormat.BINARY));
        assertThat(FileFormat.parse("binary-aes256"), is(FileFormat.BINARY_AES256));
        assertThat(FileFormat.parse("encrypted"), is(FileFormat.BINARY_AES256));

        assertThrows(CliException.class, () -> FileFormat.parse("yaml"));
    }

    @Test
    public void testInferFromPath()
    {
        assertThat(FileFormat.inferFromPath(Path.of("test.xml"), false), is(FileFormat.XML));
        assertThat(FileFormat.inferFromPath(Path.of("test.zip"), false), is(FileFormat.XML_ZIP));
        assertThat(FileFormat.inferFromPath(Path.of("test.portfolio"), false), is(FileFormat.BINARY));
        assertThat(FileFormat.inferFromPath(Path.of("test.portfolio"), true), is(FileFormat.BINARY_AES256));

        assertThrows(CliException.class, () -> FileFormat.inferFromPath(Path.of("test.dat"), false));
    }

    @Test
    public void testFromSaveFlags()
    {
        assertThat(FileFormat.fromSaveFlags(EnumSet.of(SaveFlag.XML)), is(FileFormat.XML));
        assertThat(FileFormat.fromSaveFlags(EnumSet.of(SaveFlag.XML, SaveFlag.ID_REFERENCES)), is(FileFormat.XML_ID));
        assertThat(FileFormat.fromSaveFlags(EnumSet.of(SaveFlag.XML, SaveFlag.COMPRESSED)), is(FileFormat.XML_ZIP));
        assertThat(FileFormat.fromSaveFlags(EnumSet.of(SaveFlag.XML, SaveFlag.ENCRYPTED, SaveFlag.AES256)),
                        is(FileFormat.XML_AES256));
        assertThat(FileFormat.fromSaveFlags(EnumSet.of(SaveFlag.XML, SaveFlag.ENCRYPTED, SaveFlag.AES128)),
                        is(FileFormat.XML_AES128));
        assertThat(FileFormat.fromSaveFlags(EnumSet.of(SaveFlag.BINARY, SaveFlag.COMPRESSED)), is(FileFormat.BINARY));
        assertThat(FileFormat.fromSaveFlags(EnumSet.of(SaveFlag.BINARY, SaveFlag.ENCRYPTED, SaveFlag.AES256)),
                        is(FileFormat.BINARY_AES256));
    }
}
