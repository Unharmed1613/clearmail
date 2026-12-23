# Never send twice on our own

When the connection breaks after the last byte of a message, or Android ends the app at that moment, nobody knows whether the server took the message. clearmail then marks it as `UNCLEAR` and does not send it again by itself. It looks for the message in the folder "Sent", because some providers keep a copy themselves, and otherwise asks the user. A message that arrives twice is embarrassing and cannot be taken back; one that waits visibly in the outbox can still be sent.

## Considered Options

- **Send again until the server confirms**: no question to the user, but some messages arrive twice. The same Message-ID on both does not help, as most programs show both.
- **Treat it as sent**: no question either, but some messages would be lost without a word.

## Consequences

- Each message is a row in `outgoing` and moves through fixed states: `DRAFT`, `WAITING`, `SENDING`, `FILING`, then it is deleted. Each step is one statement that names the state it expects, so two workers cannot take the same step.
- What is still in `SENDING` when the app starts becomes `UNCLEAR`.
- The Message-ID is given once, when the user sends, and stays the same for every attempt.
- After sending only the copy for "Sent" is still to be done. If that fails, only the copy is tried again.
- A rejected password stops the outbox of the account after one attempt, until the user enters a new one.
