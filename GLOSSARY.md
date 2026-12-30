# clearmail

A plain Android email client. It reads and writes mail in several mailboxes and talks only to servers the user has entered.

## Accounts

**Account**:
One mailbox at a mail provider that the user has added to clearmail, with its servers and sign-in.
_Avoid_: profile, login, clearapps account (there is none)

**Identity**:
A sender address with a name that an **Account** may send from. Every **Account** has at least one.
_Avoid_: alias (in the code), sender, persona

**Signature**:
The text clearmail adds below a new message. It belongs to an **Account**.
_Avoid_: footer

**App password**:
A separate password that a provider issues for one app, used instead of the main password.
_Avoid_: API key, token

## Mail

**Message**:
One email, received or sent.
_Avoid_: conversation, item

**Conversation**:
**Messages** that reply to one another, shown together.
_Avoid_: thread, chat

**Folder**:
A named place on the mail server that holds **Messages**. Gmail labels appear as folders.
_Avoid_: label, category, mailbox

**Shared inbox**:
One list with the inboxes of all **Accounts**. It exists only in clearmail, not on any server.
_Avoid_: unified inbox, all mail

**Archive**:
Moving a **Message** out of the inbox into the archive **Folder** of its **Account**, without deleting it.
_Avoid_: hide, done

## Receiving

**Fetch**:
Asking the server for new **Messages** at intervals or when the user pulls down.
_Avoid_: poll, sync, push

**Push**:
Keeping a connection open so that the server announces new **Messages** at once. The user turns it on per **Account**, and it covers the inbox only.
_Avoid_: notification (that is what the user sees), fetch

**Announcement**:
What tells the user about one new **Message**, once, whether a **Fetch** or **Push** has brought it. On the phone it appears as a notification of Android.
_Avoid_: notification (Android's word for anything it shows, also for the silent one while **Push** runs), alert

**Pending change**:
Something the user did to a **Message** on the phone, such as marking it as read, archiving or deleting it, that the server does not know yet. It is sent as soon as there is a connection.
_Avoid_: outbox (that holds messages), dirty flag

**Search**:
Looking for **Messages** in all **Accounts**: on the phone while the user types, on the mail servers only when the user asks for it.
_Avoid_: filter, query

**Found message**:
A **Message** that only a **Search** on the server has brought to the phone. It lies outside the part of its **Folder** the phone keeps in step, so the list of the folder does not show it.
_Avoid_: old message, cached message

**Remote content**:
Images and other parts of a **Message** that would be loaded from the internet. clearmail loads them only on request, or always for a sender the user has chosen.
_Avoid_: attachment, inline image

**Clean link**:
A link without its tracking parameters, shown with its real target before it opens.
_Avoid_: safe link (clearmail does not check whether the target is safe)

**Newsletter**:
A **Message** whose sender names a way to end the subscription.
_Avoid_: spam, mailing

**Unsubscribe**:
Telling the sender to stop. Where the sender allows it clearmail does that directly, otherwise with a **Draft** or a web page.
_Avoid_: block, delete

## Sending

**Draft**:
A **Message** the user is still writing.
_Avoid_: outbox message

**Outbox**:
The place on the phone where finished **Messages** wait until they have been sent.
_Avoid_: sent folder, drafts

**Undo send**:
Taking a **Message** back out of the **Outbox** during the few seconds before it leaves the phone.
_Avoid_: recall (a sent message cannot be recalled)

**Correspondent**:
Someone the user has written to from an **Account**. clearmail suggests them first when the user enters a recipient.
_Avoid_: contact (that is an entry in the Android contacts), recipient (that belongs to one message)

## Writing help

**AI provider**:
The service or own server the user has entered for help with writing and reading, used with the user's own key.
_Avoid_: clearapps AI, assistant

**Suggestion**:
Text from the **AI provider** that goes into a **Draft**, new or in place of the user's own. It is never sent by itself.
_Avoid_: reply, message

**Reading aid**:
A summary or translation of a **Message** from the **AI provider**. It is only shown and gone when the message is closed.
_Avoid_: suggestion (that lands in a **Draft**)
