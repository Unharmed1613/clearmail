package com.fsck.k9.mail.store.imap;

// Changed for clearmail: text that is not ASCII goes as a literal, with its charset


import java.nio.charset.StandardCharsets;
import java.util.Set;

import net.thunderbird.core.common.mail.Flag;


class UidSearchCommandBuilder {
    private String queryString;
    private boolean performFullTextSearch;
    private Set<Flag> requiredFlags;
    private Set<Flag> forbiddenFlags;


    public UidSearchCommandBuilder queryString(String queryString) {
        this.queryString = queryString;
        return this;
    }

    public UidSearchCommandBuilder performFullTextSearch(boolean performFullTextSearch) {
        this.performFullTextSearch = performFullTextSearch;
        return this;
    }

    public UidSearchCommandBuilder requiredFlags(Set<Flag> requiredFlags) {
        this.requiredFlags = requiredFlags;
        return this;
    }

    public UidSearchCommandBuilder forbiddenFlags(Set<Flag> forbiddenFlags) {
        this.forbiddenFlags = forbiddenFlags;
        return this;
    }

    public String build() {
        StringBuilder builder = new StringBuilder(Commands.UID_SEARCH);
        if (queryString != null && !isAscii(queryString)) {
            builder.append(" CHARSET UTF-8");
        }
        addQueryString(builder);
        addFlags(builder, requiredFlags, false);
        addFlags(builder, forbiddenFlags, true);
        return builder.toString();
    }

    private static boolean isAscii(String text) {
        return text.chars().allMatch(c -> c < 128);
    }

    private void addQueryString(StringBuilder builder) {
        if (queryString == null) {
            return;
        }

        // Quoted strings may only hold ASCII. After the line break of a literal the server has to ask for the rest.
        String encodedQuery = isAscii(queryString) ? ImapUtility.encodeString(queryString)
                : "{" + queryString.getBytes(StandardCharsets.UTF_8).length + "}\r\n" + queryString;
        if (performFullTextSearch) {
            builder.append(" TEXT ").append(encodedQuery);
        } else {
            builder.append(" OR OR OR OR SUBJECT ").append(encodedQuery)
                    .append(" FROM ").append(encodedQuery)
                    .append(" TO ").append(encodedQuery)
                    .append(" CC ").append(encodedQuery)
                    .append(" BCC ").append(encodedQuery);
        }
    }

    private void addFlags(StringBuilder builder, Set<Flag> flagSet, boolean addNot) {
        if (flagSet == null || flagSet.isEmpty()) {
            return;
        }

        for (Flag flag : flagSet) {
            if (addNot) {
                builder.append(" NOT");
            }

            //noinspection EnumSwitchStatementWhichMissesCases
            switch (flag) {
                case DELETED: {
                    builder.append(" DELETED");
                    break;
                }
                case SEEN: {
                    builder.append(" SEEN");
                    break;
                }
                case ANSWERED: {
                    builder.append(" ANSWERED");
                    break;
                }
                case FLAGGED: {
                    builder.append(" FLAGGED");
                    break;
                }
                case DRAFT: {
                    builder.append(" DRAFT");
                    break;
                }
                case RECENT: {
                    builder.append(" RECENT");
                    break;
                }
                default: {
                    throw new IllegalStateException("Unsupported flag: " + flag);
                }
            }
        }
    }
}
