# clearmail

A plain email client for Android with several accounts. It talks only to the servers you enter. No ads, no tracking, no clearapps account, no server of our own in between.

**Status:** in development, nothing to install yet. The app can already read mail:

- Several IMAP accounts with a password or app password, over TLS or STARTTLS only
- One shared inbox or one per account, and all folders
- Messages stay readable offline; read and starred marks reach the server once there is a connection
- HTML mail without JavaScript, remote images only when you ask for them, light mail shown in dark colors
- Links show their real target, warn about deception and lose their tracking parameters
- Attachments can be opened, saved and shared
- English and German

Still planned for version 1.0:

- Archiving, deleting, conversations, and search on the phone and on the server
- Regular fetching, or push over IMAP IDLE for the accounts you choose
- Aliases, a signature per account, drafts, outbox and undo send
- Optional writing help from an AI provider of your choice, with your own API key

## Building

The project needs JDK 17 or newer and the Android SDK. Please read the license below first.

    ./gradlew test lintDebug assembleDebug

Terms are defined in [GLOSSARY.md](GLOSSARY.md), decisions are recorded in [docs/adr](docs/adr).

## License

The source code is public so that anyone can read and review it. It is **not open source**: using, running, building, copying, modifying or distributing it requires written permission from the rights holder, Timo Genzen. Third-party code keeps its own license: the module [mail-core](mail-core) comes from Thunderbird for Android and stays under the Apache License 2.0, see [UPSTREAM.md](mail-core/UPSTREAM.md). See [LICENSE](LICENSE).
