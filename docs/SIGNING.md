# Signing and secrets

Every build that reaches a phone is signed. The signature decides whether an
update can install over the previous one: same key installs cleanly, a
different key is refused and needs an uninstall.

## Current release key

| | |
|---|---|
| Alias | `melodia` |
| Keystore type | PKCS12 (`melodia-release.jks`) |
| Certificate subject / issuer | `CN=Lampo, O=Melodia, C=EG` (self-signed) |
| Certificate SHA-256 | `4B:38:4A:72:C1:DD:3D:FB:E4:DF:55:27:E4:3C:6A:80:96:88:B6:71:57:E3:74:FF:50:E9:98:B2:AC:D0:F8:D0` |
| Certificate SHA-1 | `CC:4A:0A:07:87:10:A7:A2:C5:67:0E:E7:F6:BB:1F:6E:98:62:4C:32` |
| Valid | 2026-12-04 to 2054-04-21 |
| Created | 2026-12-04 |

Check any APK against that fingerprint:

```
apksigner verify --print-certs -v melodia.apk
```

The build reads the key from the environment, never from the repo:

```
RELEASE_KEYSTORE=/path/to/melodia-release.jks \
RELEASE_STORE_PASSWORD=... RELEASE_KEY_ALIAS=melodia \
./gradlew assembleRelease
```

With none of those set the release build is signed with the debug key, which is
fine for a test build and wrong for anything published.

## Retired key (lost)

The key behind 1.7 (`CN=Lampo, O=Melodia, C=EG`, SHA-256
`CE:90:E4:3C:BC:90:DC:9C:06:E7:FF:C1:67:75:EF:73:FF:97:D3:03:1D:E2:88:D2:FB:A7:E0:D2:00:8E:CC:01`,
created and lost on 2026-12-04) existed for four hours in a sandbox and died
with it. Nothing can be signed to install over a build made with it, so the
first install of a build signed with the current key is a clean reinstall.
From then on every update installs over the last.

## Where the secrets live

The durable home is the vault. A file in a sandbox is not a home: sandboxes are
reset, and twice in one morning a credential died with one.

| Secret | Durable copy | What happens without it |
|---|---|---|
| Release keystore (`melodia-release.jks`, PKCS12, base64) | vault entry `Melodia release keystore (base64 of melodia-release.jks, PKCS12, alias melodia)` | no release can ever be signed for the phones that already have the app; every user needs a clean reinstall |
| Release keystore password | vault entry `Melodia release keystore password` | the keystore is unreadable |
| GitHub token for `omegalampo7-ops` | vault entry `GitHub omegalampo7-ops token` | cannot push or publish |
| AcoustID key | not needed: `ACOUSTID_KEY` is compiled as an empty string, the app identifies nothing by fingerprint today | no change |

Neither the keystore nor its password belongs in this repo, in a workflow, in a
release note or in a message. Only the fingerprints above are public.

## Rebuilding the signing setup after a reset

1. Copy the base64 keystore out of the vault and decode it to a file.
2. Copy the password out of the vault into a file readable only by you.
3. Export `RELEASE_KEYSTORE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS=melodia`.
4. Build, then run `apksigner verify --print-certs` and compare the SHA-256 with
   the table above before publishing anything.

## Verified

2026-12-04: two builds in a row, each from a wiped build directory, each
decoding the keystore out of the vault at build time and deleting it in the
same command. Both verify with certificate SHA-256
`4B:38:4A:72:...:D0`. The APK hashes differ between the two runs
(`cf73bb8f...`, `3d48b211...`) because signing embeds a timestamp; the
certificate is the part that must stay fixed, and it did.
