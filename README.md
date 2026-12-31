# clearmail

A plain email client for Android with several accounts. It talks only to the servers you enter: your mail servers and, if you want, your AI provider. Images from the internet and a request to end a newsletter go out only when you ask for them. No ads, no tracking, no clearapps account, no server of our own in between.

**Status:** version 1.0 is built and about to be tested, nothing to install yet. What the app can do:

- Several IMAP accounts with a password or app password, over TLS or STARTTLS only
- One shared inbox or one per account, and all folders
- Messages stay readable offline; read and starred marks reach the server once there is a connection
- HTML mail without JavaScript, remote images only when you ask for them, light mail shown in dark colors
- Links show their real target, warn about deception and lose their tracking parameters
- Attachments can be opened, saved and shared
- Conversations: messages that reply to one another are one row in the list and one screen to read, with your own replies
- Swipe to archive or delete, select several messages, and undo; what a swipe does is up to you
- Search on the phone while you type, and on your mail servers when you ask for it
- Write, reply and forward as plain text, also offline: an outbox sends each message once, even when the app is closed
- Undo sending, drafts on the phone and the server, several sender addresses and a signature per account
- Move messages to any folder of the account
- Images of a sender you choose can always load, and very large messages are shown shortened instead of failing
- A question before sending when a message mentions an attachment but has none
- Optional help with writing and reading from an AI provider of your choice, with your own API key: suggest, correct, rephrase, translate and summarize
- Unsubscribe from newsletters, straight with the sender’s server where it allows that
- Recipients suggested from earlier mail and, only if you allow it, from the phone's contacts
- Take text and files that other apps share
- New messages every 15 minutes or so, or at once over IMAP IDLE for the accounts you choose, without Google's push service
- Notifications per account with buttons to archive, delete and mark as read, and a screen that says whether fetching works
- 17 languages: Arabic, Chinese (simplified and traditional), Dutch, English, French, German, Hindi, Indonesian, Italian, Polish, Portuguese (Brazil), Russian, Slovenian, Spanish, Turkish and Ukrainian

## Building

The project needs JDK 17 or newer and the Android SDK. Please read the license below first.

    ./gradlew test lintDebug assembleDebug

Terms are defined in [GLOSSARY.md](GLOSSARY.md), decisions are recorded in [docs/adr](docs/adr).

## License

The source code is public so that anyone can read and review it. It is **not open source**: using, running, building, copying, modifying or distributing it requires written permission from the rights holder, Timo Genzen. Third-party code keeps its own license: the module [mail-core](mail-core) comes from Thunderbird for Android and stays under the Apache License 2.0, see [UPSTREAM.md](mail-core/UPSTREAM.md). See [LICENSE](LICENSE).
