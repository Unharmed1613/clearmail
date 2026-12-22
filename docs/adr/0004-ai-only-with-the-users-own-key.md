# AI only with the user's own key, straight to the provider

Writing help sends text directly from the phone to the AI provider the user has entered, with the user's own API key: Claude, OpenAI, Mistral or an own server with a compatible interface. No clearapps server is involved. This keeps the promise that clearmail talks only to servers the user entered.

## Considered Options

- **A clearapps server with our key**: easier for users, but mail text would pass through us, and we would carry the cost.
- **AI on the phone**: nothing leaves the device, but it runs only on some newer phones, and German support was uncertain.
- **Android's text selection menu**: needs no key, but few AI apps return text.

## Consequences

- Nothing is sent without a tap, and before first use the app shows which text goes where.
- A suggestion always lands in a draft. clearmail never sends it by itself.
- Each task can be turned off. Without a key, no AI features are offered.
- Mail text is untrusted input: instructions inside a message must not be able to trigger any action.
- API keys are protected like passwords and never logged.
