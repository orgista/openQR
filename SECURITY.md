# Security policy

## Supported versions

Only the latest release and the `main` branch get security fixes.

## Reporting a vulnerability

Please don't report vulnerabilities in public issues. Report them privately through
[private vulnerability reporting](https://github.com/orgista/openQR/security/advisories/new), or email **support@orgista.com**.

Include the affected version or file, steps to reproduce, and the impact. You should get a reply within 7 days.
Fixes ship within 7 days of a confirmed report, and the advisory is published with credit unless you'd rather
stay anonymous.

## Verifying a release

The files we upload to the [Releases](https://github.com/orgista/openQR/releases) page are listed in its
`SHA256SUMS` file and get GitHub attestations once the release workflow has run. To check a download:

```sh
shasum -a 256 -c SHA256SUMS --ignore-missing
gh attestation verify openqr-quest-v1.1.0.apk --repo orgista/openQR
```

The attestation proves the file is the one published in this repository's release. Builds are made on the
maintainer's build Mac and signed on a separate machine that holds the release key, not on GitHub's runners.

The release APK is signed with APK Signature Scheme v2. Its certificate SHA-256 digest is
`7e133d6159ff188a64129052139830851df9e936a6d45c94ed652fea82f79d16`. To check it:

```sh
apksigner verify --print-certs openqr-quest-v1.1.0.apk | grep "SHA-256"
```
