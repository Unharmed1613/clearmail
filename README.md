# clearmail

A plain email client for Android with several accounts. It talks only to the servers you enter. No ads, no tracking, no clearapps account, no server of our own in between.

**Status:** planning. There is no app code yet, and nothing to install.

Planned for version 1.0:

- IMAP accounts with a password or app password, one shared inbox or one per account
- Conversations, all folders, search on the phone and on the server
- Regular fetching, or push over IMAP IDLE for the accounts you choose
- HTML mail without JavaScript, remote images only when you ask for them
- Links show their real target and lose their tracking parameters
- Aliases, a signature per account, drafts, outbox and undo send
- Optional writing help from an AI provider of your choice, with your own API key
- English and German

Terms are defined in [GLOSSARY.md](GLOSSARY.md), decisions are recorded in [docs/adr](docs/adr).

## License

The source code is public so that anyone can read and review it. It is **not open source**: using, running, building, copying, modifying or distributing it requires written permission from the rights holder, Timo Genzen. Third-party code keeps its own license: the module [mail-core](mail-core) comes from Thunderbird for Android and stays under the Apache License 2.0, see [UPSTREAM.md](mail-core/UPSTREAM.md). See [LICENSE](LICENSE).
