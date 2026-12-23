# One boundary to the mail core

The app talks to mail servers only through the interfaces `MailServer` and `MailSender` with its own types. Just eight files may import from the copied mail core: `ImapMailServer`, `SmtpMailSender`, `MimeBuilder`, `TlsSocketFactory` and `MailErrors` in `mail`, `AccountChecker` in `setup`, `MailRenderer` in `reader`, and `Graph`, which puts everything together. The core brings its own model of folders, flags and errors, made for another app. If it spread through ours, every security fix taken over from Thunderbird could touch the interface and the storage.

## Considered Options

- **Use the types of the core everywhere**: less code at first, but the database and the screens would depend on a foreign model.
- **A separate module for the boundary**: the build would enforce the rule, at the price of a third module for a few files.

## Consequences

- Errors of the core become one of our own kinds at the boundary. Text from a server is shown only while an account is checked and when a server refuses a message, and never logged.
- Fetching and all screens are tested against a fake `MailServer` and `MailSender`, without a network. The boundary itself is tested against real mail servers that run in the test.
- What we need from the core has to be added to the interface first. That is on purpose.
- The rule is kept by review. This command must list only the eight files: `grep -rlE "^import (com.fsck.k9|net.thunderbird|app.k9mail)" app/src/main`
