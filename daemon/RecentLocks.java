package dev.forstnova.quiet;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** User 0's effective recent-task locks, including ColorOS defaults. */
final class RecentLocks {
    private static final Path FILE = Paths.get("/data/oplus/os/battery/recent_lock.xml");
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");

    static Set<String> read() throws IOException {
        return read(FILE);
    }

    static Set<String> read(Path path) throws IOException {
        try {
            BasicFileAttributes before = attributes(path);
            byte[] bytes = Files.readAllBytes(path);
            String xml = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            // PKX110 writes only an XML declaration and gs/p elements. Exclude DTDs
            // before parsing so no parser can open an external resource.
            if (xml.contains("<!")) throw new SAXException("Unexpected XML declaration");
            Locks handler = new Locks();
            SAXParserFactory.newInstance().newSAXParser()
                    .parse(new InputSource(new StringReader(xml)), handler);
            BasicFileAttributes after = attributes(path);
            if (!Objects.equals(before.fileKey(), after.fileKey())
                    || before.size() != bytes.length || after.size() != bytes.length
                    || !before.lastModifiedTime().equals(after.lastModifiedTime()))
                throw new IOException("Lock list changed during read");
            return handler.packages;
        } catch (IOException | SecurityException | ParserConfigurationException | SAXException error) {
            throw new IOException("Cannot read recent locks " + path + ": " + error.getMessage(), error);
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile()) throw new IOException("Expected a regular file");
        return attrs;
    }

    private static final class Locks extends DefaultHandler {
        final Set<String> packages = new LinkedHashSet<>();
        int depth;

        @Override public void startElement(String uri, String local, String name, Attributes attrs)
                throws SAXException {
            if (depth == 0) {
                if (!"gs".equals(name) || attrs.getLength() != 0)
                    throw new SAXException("Expected gs root with no attributes");
            } else {
                if (depth != 1 || !"p".equals(name) || attrs.getLength() != 1)
                    throw new SAXException("Expected a direct p child with one att attribute");
                String pkg = attrs.getValue("att");
                if (pkg == null || !PACKAGE.matcher(pkg).matches())
                    throw new SAXException("Invalid package in p/@att");
                if (!packages.add(pkg)) throw new SAXException("Duplicate lock for " + pkg);
            }
            depth++;
        }

        @Override public void endElement(String uri, String local, String name) {
            depth--;
        }

        @Override public void characters(char[] chars, int start, int length) throws SAXException {
            for (int i = start; i < start + length; i++)
                if (!Character.isWhitespace(chars[i])) throw new SAXException("Unexpected text in lock list");
        }

        @Override public void processingInstruction(String target, String data) throws SAXException {
            throw new SAXException("Unexpected processing instruction");
        }
    }
}
