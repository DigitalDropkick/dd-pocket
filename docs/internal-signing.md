# Internal release and handset acceptance

The OnePlus 9 runs the owner-signed `com.digitaldropkick.pocket.internal`, version `0.6.0-rc4.21.1`, code 26. The engineering log records the installed APK digest, verified signature and source revision. Select the handoff kit for the release you intend to install. [Engineering log](ENGINEERING_LOG.md)

## Check the existing signed APK

On the Acer, this command checks the reviewed unsigned build, the existing signed APK and the public certificate pin. It can be run repeatedly without signing credentials.

```bash
(
  set -e
  cd "$HOME/Desktop/DD-Pocket-RC4.21.1-Owner-Kit"
  export ANDROID_BUILD_TOOLS="$PWD/tools"
  unsigned=./DD-Pocket-0.6.0-rc4.21.1-unsigned.apk
  signed=./DD-Pocket-0.6.0-rc4.21.1-signed.apk
  bash ./verify-apk.sh unsigned "$unsigned" 2514488b3cbba248a138d411d4a81682f637220115b2b9c187fbda8721b20be2 26
  bash ./verify-apk.sh signed "$signed" "$(cat installed-public-cert.sha256)" 26 "$unsigned"
)
```

`Verified signed internal APK, version code 26` confirms the existing file is ready for installation. The code 26 installer reads `DD-Pocket-0.6.0-rc4.21.1-signed.apk`. Android retains the package and its original installation time during an in-place update. [Handset record](../DEVICE.md)

## First signing for this candidate

When the signed output is absent, the owner runs the release-specific wrapper in a private terminal.

```bash
bash "$HOME/Desktop/DD-Pocket-RC4.21.1-Owner-Kit/sign-rc4.21.1.sh"
```

Enter the absolute keystore path at **Owner keystore path**, then `dd-pocket` at **Owner key alias**. Enter the password when Android's signer prompts. If the path is left blank, the signer reports `FileNotFoundException` with an empty filename. The wrapper's `Choose a new output filename` message means it found an existing output path. Use the public verification command above before doing anything else.

With a backed-up owner key, the reviewed unsigned SHA-256 and the independently recorded public certificate SHA-256, run one command in your private terminal from the candidate checkout. The helper asks for the keystore path and alias. Android's signer prompts for passwords locally.

```bash
bash release/sign-local.sh "$unsigned" "$reviewed_sha" "$cert_sha" "$signed"
```

Use the backed-up owner key and independently confirmed public certificate fingerprint. Set `ANDROID_HOME` or `ANDROID_BUILD_TOOLS` to the reviewed Android Build Tools 34.0.0. The Acer owner kit configures its local tools when available. [RC3 acceptance and rollback](rc3/acceptance.md)

When you authorize the physical install, transfer only the verified signed APK over your normal trusted local path, open it in Files on the OnePlus and choose **Update** for an existing DD Pocket Internal installation or **Install** for its first installation. The earlier previews keep their own packages and data. First launch can exercise the BLE archive and saved reports on its own. Updating Termux is a separate acceptance step.

## Verification and recovery details

1. Select an exact reviewed commit and the unsigned artifact from its successful integration run. Verify the commit and recorded backend fingerprint in `candidate.txt`. Copy the unsigned SHA-256 from that trusted build record. A local rebuild can have a different digest. Review and pin that build separately if using it.
2. On the owner's offline signing workstation, use Android Build Tools 34.0.0 and a compatible Java runtime. Supply only public values to the verifier. The owner creates or selects the long-lived release key outside this checkout and CI, enters passwords at interactive prompts, keeps two separately secured encrypted backups and verifies one restore before first use. Record the independently confirmed public certificate SHA-256 and key alias with the owner's recovery notes. Loss of the sole working key jeopardizes in-place updates.
3. With `unsigned` pointing to the reviewed APK and `signed` to a **new** private output file, run the following **as the owner**. Set `reviewed_sha`, `cert_sha`, `owner_keystore`, `owner_alias` and `ANDROID_BUILD_TOOLS` locally. Digests are 64 hex digits without separators. The verifier reads APKs and public fingerprints. Signing is manual.

```bash
set -e
umask 077
version_code=26
bash release/verify-apk.sh unsigned "$unsigned" "$reviewed_sha" "$version_code"
test ! -e "$signed"
"$ANDROID_BUILD_TOOLS/apksigner" sign --ks "$owner_keystore" --ks-key-alias "$owner_alias" \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --v4-signing-enabled false --out "$signed" "$unsigned"
bash release/verify-apk.sh signed "$signed" "$cert_sha" "$version_code" "$unsigned"
```

Keep signed and unsigned hashes, public certificate pin, version, source revision and backend fingerprint as the release receipt. The verifier checks alignment, package, version, debuggability, modern signature, single signer and identical uncompressed entries to the reviewed input. CI receives only unsigned builds. Increment the version code for every subsequent update under this ID.

4. After owner approval, update the Internal package in place or install it alongside the older previews, initially with the existing backend. Exercise view/import/export, return to dashboard and refusal of mismatched direct commands using synthetic reports. Approve and review a backed-up Termux update separately before radio tests. Validate a higher-version same-signer update retaining a synthetic archive row before operational reliance. Record only public build metadata and test outcomes.
5. For rollback, an existing preview is available from the launcher. Preserve the Internal installation and its private archive. To restore previous behavior in place after RC4.21.1, retain schema 13, its journals, analysis ordinals and privacy-specific cursors and use a higher version code with the same owner signature. Uninstalling erases the package's private data. A separately replaced backend has its own dated installer backup.

Android's signing tool documents signature schemes and verification. [Android apksigner](https://developer.android.com/tools/apksigner) · [Android app signing](https://developer.android.com/studio/publish/app-signing)
