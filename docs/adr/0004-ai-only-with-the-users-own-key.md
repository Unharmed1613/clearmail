# AI only with the user's own key, straight to the provider

Help with writing and reading sends text directly from the phone to the AI provider the user has entered, with the user's own API key: Claude, OpenAI, Mistral or an own server with a compatible interface. No clearapps server is involved. This keeps the promise that clearmail talks only to servers the user entered.

## Considered Options

- **A clearapps server with our key**: easier for users, but mail text would pass through us, and we would carry the cost.
- **AI on the phone**: nothing leaves the device, but it runs only on some newer phones, and German support was uncertain.
- **Android's text selection menu**: needs no key, but few AI apps return text.

## Consequences

- Nothing is sent without a tap, and before first use the app shows which text goes where.
- What the AI writes lands in a draft or is only shown, never stored or sent by itself. A summary or translation of a message is plain text without links, because the message can try to put words into it.
- Each task can be turned off. Without a key, no AI features are offered.
- Mail text is untrusted input: instructions inside a message must not be able to trigger any action.
- Each answer comes from one single request without tools. Whatever a message says, the answer is only text, and the text only reaches the draft or a sheet above the message.
- clearmail speaks the two interfaces (Claude, and the chat interface of OpenAI that Mistral and own servers share) with the HTTP client it has anyway. An SDK for each provider would bring much code for two calls. Changes of the interfaces have to be followed by hand.
- API keys are protected like passwords and never logged. What a provider writes about an error is not shown either, because it can contain parts of the key.
- A key belongs to the address it was entered for. Redirects are not followed, and a changed address needs the key again. Otherwise a wrong or taken-over address could collect the key and the mail text.
- An own server needs `https` with a valid certificate, so an AI on one's own computer without a certificate does not work.
