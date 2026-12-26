# Fork release identity and private signing

This community fork uses the Android application ID **io.github.l610128078.foodrecords**,
with a separate **.debug** application ID for development builds. Do not uninstall
the upstream application (lying.fengfeng.foodrecords). Export a CSV in the upstream
app, keep that backup, install the independent community release alongside it, and
import the CSV. The import validates the entire backup and refuses duplicates
without overwriting existing inventory. Current import limits: 32 MiB CSV, 5 MiB per
image and 5,000 records. Larger exports should be backed up and handled separately;
never delete the original before confirming transfer.

## Release candidate

The CI workflow runs unit tests and builds a debug APK and an **unsigned** release
APK. The unsigned artifact contains the built APK, the upstream Apache 2.0 LICENSE,
and the fork NOTICE. No signing credentials are present in the repository, workflow
or publicly downloadable artifact. The release APK's package ID, code, version and
license assets are checked in CI. The first fork test version is 2.2.11-beta.1, code 25.

For publication, an authorized release coordinator must create and preserve a dedicated
PKCS#12 key (alias foodrecords), with a strong random password and at least 25-year
certificate validity, using private storage. Back up both key and password separately;
restrict access to the owner. Never include private keys, passwords, signed download
links or other secrets in source, public artifacts, GitHub Issues/releases or logs.
If the key already exists, reuse it; never regenerate a key for the same application ID.

Download the exact verified CI artifact, check the unsigned APK bytes and package/version,
then zipalign-check (and align only if necessary) with the corresponding Android SDK build
tools, sign using Android apksigner from private key material with password provided
through a restricted file, and verify apksigner verify --verbose --print-certs.
Compare the signer SHA-256 fingerprint with the durable private handoff (public
certificate fingerprint is not a secret). Keep the fingerprint and exact APK SHA-256,
size and signing verification with the release record. Sign subsequent updates with
that same certificate and strictly increasing versionCode; test an upgrade rather than
uninstall/reinstall. Debug signatures are disposable and must never sign release APKs.
Do not publish until review accepts the exact source SHA and expected certificate.

Publish releases only with a verified APK asset named FoodRecords-<version>.apk,
e.g. FoodRecords-2.2.11-beta.1.apk, under the matching v<version> tag. The update
checker accepts only matching uploaded, nonempty assets. Prereleases must be marked
as GitHub prereleases. Keep LICENSE, NOTICE, SHA256SUMS and release notes alongside
the signed APK. The first signed fork upgrade cannot replace an official upstream
app or ephemeral debug installation; maintain parallel IDs and CSV migration instead.
