# Origin of this module

Mail protocols (IMAP, SMTP), MIME and HTML cleaning, copied from Thunderbird for Android (formerly K-9 Mail). Apache License 2.0, see `LICENSE` and `NOTICE`. The rest of this repository has its own license.

| | |
| --- | --- |
| Source | https://github.com/thunderbird/thunderbird-android |
| Tag | `THUNDERBIRD_26_1` |
| Commit | `a7402efb832755d7dbb5f9422926b0d979292dc5` |

## What was copied

| From | To |
| --- | --- |
| `mail/common`, `mail/protocols/imap`, `mail/protocols/smtp`: `src/main/java`, `src/test` | `src/main/java`, `src/test` |
| `library/html-cleaner`: `src/main/kotlin`, `src/test/kotlin` | `src/main/kotlin`, `src/test/kotlin` |
| `mail/testing/src/main` | `src/test` |
| `core/common`: `MessagingException`, `Flag`, `CertificateBlocklist`, `CompromisedCertificateException` | `src/main/kotlin` |
| `feature/mail/folder/api`: `FolderPathDelimiter`, `FolderServerId` | `src/main/kotlin` |

## What was changed

Every changed file says so in a line `// Changed for clearmail: …` below its package:

    grep -rl "Changed for clearmail" mail-core/src

- `Log`: rewritten without the external logging library. It writes nothing unless a sink is set.
- `Message`: the field `accountId` is gone, the only use of the account module.
- `RealImapFolder`: the body id of a structure is kept as `Content-ID`, so that embedded images can be matched. A FETCH the server refuses fails instead of looking like an empty message, and headers that cannot be parsed no longer fail the messages beside them.
- `RealImapFolder`: `fetchPart` with a limit asks for the beginning of numbered parts too, not only of `TEXT`. Its test is marked in `RealImapFolderTest`.
- `RealImapFolder`: `List-Unsubscribe-Post` is fetched with the headers. The expected command is changed in `RealImapFolderTest`.
- `ImapFolder` and `RealImapFolder`: `expungeOnlyUids` never falls back to a full EXPUNGE. Its test is the one marked in `RealImapFolderTest`.
- `UidSearchCommandBuilder` and `RealImapFolder`: text to search for that is not ASCII goes as a literal with its charset, because quoted strings may only hold ASCII. With a test of its own.
- Tests that set a test logger no longer do.

No test was left out. `src/test/kotlin/eu/clearmail` is our own.

## Taking over security fixes

1. Clone the source and compare the copied folders between the tag above and the new one:
   `git diff THUNDERBIRD_26_1 <new tag> -- mail/common mail/protocols/imap mail/protocols/smtp mail/testing library/html-cleaner core/common feature/mail/folder/api`
2. Apply the changes that touch copied files, keep our marked changes, and run `./gradlew :mail-core:test`.
3. Update tag and commit here.
