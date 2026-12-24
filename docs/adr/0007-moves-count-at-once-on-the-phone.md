# Moves count at once on the phone

Archiving and deleting must feel immediate and work without a connection. A move is therefore a row in `pending_moves` that says where a message shall go. The lists show the message at its target at once, while it keeps its folder and uid until the server has answered: only these two name it on the server. A target of null means deleting for good.

The row of the message survives the move. It gets its new folder and uid from the answer to `MOVE` or `COPY`, or by looking for its Message-ID in the target folder. Because its id stays the same, a move can still be undone after the server has carried it out: undoing is then simply a move back.

## Considered Options

- **Ask the server first**: always true, but every swipe waits for the network, and offline nothing works.
- **Change the folder of the message at once**: simple lists, but until the server has answered the phone would hold a uid that means another message in the new folder.
- **Delete the row and fetch the message again at its target**: no bookkeeping of uids, but text and attachments would have to load again, and nothing would be left to undo.

## Consequences

- Every action takes the ids of the messages the user saw. A reply that arrives during the swipe stays in the inbox.
- If the target folder disappears, the waiting row goes with it and the message is back in its place. It must never turn into a row without a target, because that would delete it.
- Before the server is asked, the row notes the target it is asked for. If the answer is lost and the user then undoes the move or chooses another target, clearmail first looks for the Message-ID to learn where the message lies. Otherwise an undone deletion could end in the trash without a word.
- Without `MOVE` the server copies and then deletes. If the connection breaks in between, a copy can remain in the target folder. Nothing is lost.
- clearmail never empties a folder with a plain `EXPUNGE`, which would also remove what other programs have marked as deleted. Without `UIDPLUS` a message only gets the mark, and clearmail no longer shows it.
- Deleting for good needs the known `UIDVALIDITY` of the folder. Without it the uid could mean another message by now. For a folder that was never fetched, clearmail asks for it and checks that the Message-ID still lies under the uid. If not, it does not delete, and the message comes back.
