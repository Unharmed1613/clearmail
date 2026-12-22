# Own app with the mail core of Thunderbird for Android

clearmail has its own interface, storage and logic, but copies the protocol layer (IMAP including IDLE, SMTP, MIME) from Thunderbird for Android, formerly K-9 Mail. That code has handled odd servers and broken messages for many years, and its Apache 2.0 license allows use in an app whose own code is only source-available. No Maven artifacts are published, so the source is copied into a separate module.

## Considered Options

- **Fork Thunderbird**: nearly everything would exist at once, but 158 Gradle modules with legacy parts are hard to keep plain, and upstream changes would have to be merged for good.
- **Write the protocols ourselves**: one license and full control, but months of work on known problems.
- **Jakarta Mail / Angus Mail** (EPL 2.0 or GPL 2.0 with Classpath Exception): mature and runs on Android, but a synchronous Java API.

## Consequences

- The copied module stays under Apache 2.0, apart from our own code: keep its license text, NOTICE and copyright notices, and mark every changed file. The app shows them in its license screen.
- Record the upstream commit when copying. Security fixes have to be taken over by hand.
- "Thunderbird" and "K-9" are not used to name or advertise clearmail.
