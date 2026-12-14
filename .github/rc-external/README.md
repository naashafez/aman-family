# External acceptance — private RC
Accepted baseline: run 49384254744 (7/7), encrypted recovery run 49390113470. Do not treat these as production approval.

## New reproducible checks
Copy provider_lifecycle.py to source/aman, subscription_trial.py to source/scripts and test_provider_lifecycle.py to source/tests after preparing the accepted archive. Tests validate eight sandbox subscription states and reject mismatched checkout, price, quantity, or live key. The CLI reads an already completed sandbox checkout using privately supplied AMAN_STRIPE_TEST_KEY, AMAN_STRIPE_TEST_CHECKOUT and AMAN_STRIPE_TEST_PRICE. No account entitlements are modified. Never share keys, sessions, device tokens or signing files in chat or Git. Provider acceptance is not delivery.

Relay test is confined to a disposable GitHub runner, loopback coturn, synthetic tone, no microphone. It is not an external network test or application TURN configuration. Real cross-network voice requires a separately provisioned authenticated relay, privacy review and approved private test endpoints.

## Device and production acceptance (manual, not passed)
- Android: on owned test device, grant Usage Access explicitly, inspect local screen-interval estimate and coverage, revoke access and confirm it stops. No remote enforcement of third-party apps or sites in this RC.
- iOS: obtain Family Controls capability approval, sign development build, on owned adult device authorize individual controls, select one nonessential app/site locally, verify expiry and removal on withdrawal. Reject unexpected restrictions. No remote control.
- Location: on an opted-in test device, request a local region suggestion, independently choose to share only the area name, revoke it, test denied permissions and stale suggestion. No exact coordinates retained or background tracking.
- FCM/APNs: run existing scripts/push_trial.py in validation/sandbox mode using an adult-owned test device and its opted-in token. Confirm visible receipt manually; never use child tokens. No silent notifications.
- Stripe: complete a sandbox checkout manually, query subscription with new read-only CLI, inspect signed test events and replay behavior. No real payment or subscription grants.
- Voice: independent consenting adult test endpoints on two networks with a configured approved private relay; check bidirectional audio, hangup, mute, permission denial and cleanup. Do not publish staging.
- VPS: private loopback-only PostgreSQL Compose; use authenticated SSH forwarding. Confirm host access and backup recovery. No production launch, public ports or real family records until release gate, TLS, secrets, security and monitoring are reviewed.
- Signing/store review: account owner performs Apple/Google signing and capability approvals; document actual data flows, age/guardian consent, rights, retention, deletion, notification and payment providers; require independent privacy/store review and physical-device results before production.

No actual provider requests, public server changes, production keys, device approvals or store submissions are performed by the automated rehearsal. Preserve all previous acceptance results.
