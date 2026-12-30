# Unsubscribe straight with the sender's server

A newsletter can name a way to end it in its header. Where it allows a single request without a page (RFC 8058), clearmail sends that request from the phone. This connects to a server the user has not entered, so it happens only after a question that names the server.

## Considered Options

- **Through a service of clearapps**: the sender would not see the phone, but we would learn who reads what.
- **Looking for the link in the text of the message**: finds more, but anyone can write anything there.
- **Only opening the page or a draft**: no connection of our own, but most senders make it tedious on purpose.

## Consequences

- Nothing is sent without a tap and a yes. The question says that the sender learns that the message was opened.
- In the spam folder nothing is offered: there it would only confirm the address.
- The request goes only to `https` on the usual port of a name on the internet, never to an IP address or a name of the home network. Otherwise a message could make the phone talk to the devices around it. Redirects are not followed for the same reason.
- The request carries no cookie and nothing about the user. The answer is not read, only its status counts, and it is not repeated.
- If the server does not confirm, clearmail offers the next way: a draft the user sends, or the page in the browser. That address is opened unchanged, because its parameters can belong to the request.
- DKIM is not checked, although RFC 8058 asks for it: the phone does not have the whole message as it was signed. The question with the name of the server takes its place.
