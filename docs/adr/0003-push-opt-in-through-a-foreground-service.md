# Push is opt-in and runs in a foreground service

New accounts fetch mail about every 15 minutes. The user can turn on push per account, for the inbox only. clearmail then holds an IMAP IDLE connection in a foreground service of type `specialUse`, with a silent permanent notification. Fetching continues as a safety net, since vendor battery saving and poor networks can break push.

## Considered Options

- **Google's push service (FCM)**, as the Gmail app uses: saves battery and needs no permanent notification, but would need a server of ours that holds the users' mail credentials.
- **Service type `dataSync`**: Android 15 limits it to 6 hours a day for apps that target it.
- **Fetching only**: simplest, but mail arrives late.
- **Push on by default**: every new user would get the permanent notification and higher battery use.

## Consequences

- The service runs only while at least one account uses push.
- Google Play requires a justification for `specialUse` and may refuse it. Fetching must therefore work well on its own.
