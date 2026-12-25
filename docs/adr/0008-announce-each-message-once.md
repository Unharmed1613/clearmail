# Announce each message once

A new message in an inbox is announced exactly once, no matter who fetched it: the open app, the regular fetch or push. What has been announced is kept in a table of its own, written in the same transaction as the message. The announcer only brings the notifications of Android in step with that table.

A message counts as new if its uid is higher than the highest one of the last fetch that went through, it is unread, and it is dated no earlier than a day before that fetch. Its key is the `Message-ID`, or UIDVALIDITY and uid if it has none.

## Considered Options

- **Remembering it in the notifications themselves**: Android forgets them when the phone restarts and when the user swipes them away, so messages would be announced again.
- **Announcing right after a fetch**: if Android ends the app between storing and announcing, the message is never announced.
- **The uid as the key**: a server gives a message a new uid when it is moved, so a message put back from the archive would be announced again.

## Consequences

- With push, clearmail first listens and then fetches, never the other way round. A server reports only what changes while someone listens; whatever came before would be missed until the next fetch.
- A change is never answered by a fetch that is already running, because that one may have asked too early.
- What arrives while the app is open or while Android forbids notifications counts as announced and is not made up for later.
- Finished entries are deleted after 30 days.
