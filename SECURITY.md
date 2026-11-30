# Security policy

## Reporting a vulnerability

Use GitHub's **private vulnerability reporting** on this repository (Security tab, "Report a
vulnerability"). Do not open a public issue for a security problem and do not include real tokens,
phone numbers or message content in any report; describe the steps with synthetic values.

There is no bug bounty and no response-time guarantee; this is a small personal project.

## Scope

In scope: authorization bypass in delivery, leaks of the Telegram token or message data, unsafe update
handling (signer, hash, redirect, file scope), exported components, and backup exposure.
Out of scope: a rooted or already compromised phone, Telegram's own security, and the manufacturer's
power-management behaviour.

## Supported versions

Only the newest release is supported. See [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) for the model and
[docs/PRIVACY.md](docs/PRIVACY.md) for what the app keeps.

## Secrets

Never commit or print the Telegram bot token, the signing keystore or its passwords. CI scans the
working tree and the full history for secrets on every push.
