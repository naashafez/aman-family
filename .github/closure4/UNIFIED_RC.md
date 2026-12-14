# AMAN FAMILY V1.0 private RC acceptance

This commit deliberately keeps the production gate closed. No real families, provider credentials or live payments are allowed.

Changes: Android prevents input while a request is pending and waits for the rendered task/child screen; Docker asserts the actual authorized account API, persists a child and updated policy across restart and recreation; media requires the actual app status after bidirectional inbound RTP; iOS has an actual simulator UI test of focus controls and family navigation. Source checksum and fail-closed rules remain intact.

Existing success on the prior commit: server 116 tests, actual browser HTTP, PostgreSQL round-trip, iOS unsigned simulator build, Android compilation/lint. All new outcomes must be checked against this exact commit. Simulator tests cannot replace physical-device or entitlement approval. The provider checks are sandbox/mock only; production release remains blocked.

External gates: Apple signing/Family Controls approval, OS-sanctioned restrictions on physical devices, consented local area sharing on hardware, network relay acceptance, adult-authorized push sandbox and payment sandbox, secure deployment and privacy/store review. No tracking, covert audio, remote restriction bypass, production data or public publishing.
