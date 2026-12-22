# Password accounts first, OAuth later

Version 1.0 supports IMAP accounts with a password or app password only. That covers most providers, including Gmail with an app password, without registering clearmail anywhere. Outlook.com accepts only OAuth and follows after 1.0, because registering with Microsoft is free. Gmail OAuth comes last.

## Considered Options

- **Gmail OAuth from the start**: full mail access is a restricted scope that Google has to verify. A yearly security assessment (CASA) starts at about 540 USD at one lab. Until verified, an app is limited to 100 users in total. Whether the assessment applies to an app that keeps all data on the device is unclear and has to be settled with Google first.

## Consequences

- Outlook.com accounts cannot be added in 1.0, and Gmail needs 2-Step Verification plus an app password. Account setup has to say so plainly.
- Sign-in is modelled so that a token can take the place of a password later.
