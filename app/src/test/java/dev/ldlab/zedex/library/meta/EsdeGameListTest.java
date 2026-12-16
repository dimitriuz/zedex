package dev.ldlab.zedex.library.meta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;
import org.xml.sax.SAXParseException;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * A gamelist somebody has edited by hand (#52): the link said it could not
 * read ES-DE's list, and reinstalling changed nothing because the file is
 * ES-DE's, not ours. What an editor or another scraper leaves behind must not
 * be taken for a file with no games in it.
 */
public class EsdeGameListTest {

    private static final String GAME =
            "<gameList><game><path>./Cabal.tap</path><name>Cabal</name>"
            + "<desc>%s</desc></game></gameList>";

    private static List<Meta> parse(String text) throws Exception {
        return EsdeLink.parseGameList(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void anOrdinaryListReads() throws Exception {
        assertEquals("Cabal", parse("<?xml version=\"1.0\"?>" + String.format(GAME, "x")).get(0).name);
    }

    @Test
    public void aByteOrderMarkInFrontIsForgiven() throws Exception {
        assertEquals(1, parse("﻿<?xml version=\"1.0\"?>" + String.format(GAME, "x")).size());
    }

    @Test
    public void blankLinesBeforeTheDeclarationAreForgiven() throws Exception {
        assertEquals(1, parse("\n\n  <?xml version=\"1.0\"?>" + String.format(GAME, "x")).size());
    }

    @Test
    public void aControlCharacterInADescriptionIsForgiven() throws Exception {
        assertEquals(1, parse("<?xml version=\"1.0\"?>" + String.format(GAME, "tape\u0001")).size());
    }

    @Test
    public void aRealSyntaxErrorStillFailsAndSaysWhere() throws Exception {
        try {
            parse("<?xml version=\"1.0\"?>\n<gameList>\n<game><path>a</path><name>Tom & Jerry</name></game>\n</gameList>");
            fail("an unescaped ampersand is not XML");
        } catch (SAXParseException e) {
            assertEquals(3, e.getLineNumber());
        }
    }
}
