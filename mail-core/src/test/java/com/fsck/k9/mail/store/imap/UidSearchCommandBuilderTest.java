package com.fsck.k9.mail.store.imap;

// Changed for clearmail: a test for text outside of ASCII


import java.util.Collections;

import net.thunderbird.core.common.mail.Flag;
import org.junit.Test;

import static org.junit.Assert.assertEquals;


public class UidSearchCommandBuilderTest {

    @Test
    public void build_withFullTextSearch() {
        String command = new UidSearchCommandBuilder()
                .performFullTextSearch(true)
                .requiredFlags(Collections.singleton(Flag.FLAGGED))
                .forbiddenFlags(Collections.singleton(Flag.DELETED))
                .queryString("query")
                .build();

        assertEquals("UID SEARCH TEXT \"query\" FLAGGED NOT DELETED", command);
    }

    @Test
    public void build_withoutFullTextSearch() {
        String command = new UidSearchCommandBuilder()
                .performFullTextSearch(false)
                .requiredFlags(null)
                .forbiddenFlags(Collections.singleton(Flag.DELETED))
                .queryString("query")
                .build();

        assertEquals("UID SEARCH OR OR OR OR SUBJECT \"query\" FROM \"query\" TO \"query\" CC \"query\"" +
                " BCC \"query\" NOT DELETED", command);
    }

    @Test
    public void build_withTextOutsideOfAscii() {
        String command = new UidSearchCommandBuilder()
                .performFullTextSearch(true)
                .forbiddenFlags(Collections.singleton(Flag.DELETED))
                .queryString("Müller")
                .build();

        assertEquals("UID SEARCH CHARSET UTF-8 TEXT {7}\r\nMüller NOT DELETED", command);
    }
}
