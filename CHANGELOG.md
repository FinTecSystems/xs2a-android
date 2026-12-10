# Changelog

## Unreleased

### Added

- `enableTelemetry` parameter for `XS2AWizard` and `XS2AWizardFragment`. Telemetry events are only sent when it is `true`; the default is `false`.

### Changed

- Requests (`/jsonp`) and telemetry events (`/event`) are now encrypted in the "v2" hybrid format: AES-256-GCM for the payload, RSA-OAEP (SHA-256) for the wrapped key. The legacy format (AES-256-CBC via `aes-everywhere`, RSA PKCS#1 v1.5) is no longer produced.
- `/jsonp` requests now contain `__xs2a_random`.

### Removed

- Dependency on `aes-everywhere-java`.
