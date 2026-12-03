# Internal release and handset acceptance

The operator approved `com.digitaldropkick.pocket.internal`. The reviewed RC1 begins the update sequence at code 1. This UI candidate is 0.6.0-rc2, code 2. Use the helper from the same candidate checkout as the APK. Debug builds use `.internal.debug`. The historical dashboard and BLE previews have different application IDs. Their app-private storage stays with their original packages. The new app creates its own private archive. A Termux utility update is a separate operation shared by all dashboards.

## Short path for the owner

With a backed-up owner key, the reviewed unsigned SHA-256 and the independently recorded public certificate SHA-256, run one command in your private terminal from the candidate checkout. The helper asks for the keystore path and alias. Android's signer prompts for passwords locally.

```bash
bash release/sign-local.sh "$unsigned" "$reviewed_sha" "$cert_sha" "$signed"
```

For a first key, run `keytool -genkeypair -keystore "$owner_keystore" -alias dd-pocket -keyalg RSA -keysize 4096 -validity 10000` yourself on the signing workstation and back it up. Read the **public** SHA-256 using `keytool -list -v -keystore "$owner_keystore" -alias dd-pocket`. Remove the colon separators for the helper. Set `ANDROID_HOME` or `ANDROID_BUILD_TOOLS` to the installed SDK. Keep passwords out of shell arguments and the repository.

When you authorize the physical install, transfer only the verified signed APK over your normal trusted local path, open it in Files on the OnePlus and choose **Install** for **DD Pocket Internal**. The earlier previews keep their own packages and data. First launch can exercise the BLE archive and saved reports on its own. Updating Termux is a separate acceptance step.

## Verification and recovery details

1. Select an exact reviewed commit and the unsigned artifact from its successful integration run. Verify the commit and recorded backend fingerprint in `candidate.txt`. Copy the unsigned SHA-256 from that trusted build record. A local rebuild can have a different digest. Review and pin that build separately if using it.
2. On the owner's offline signing workstation, use Android Build Tools 34.0.0 and a compatible Java runtime. Supply only public values to the verifier. The owner creates or selects the long-lived release key outside this checkout and CI, enters passwords at interactive prompts, keeps two separately secured encrypted backups and verifies one restore before first use. Record the independently confirmed public certificate SHA-256 and key alias with the owner's recovery notes. Loss of the sole working key jeopardizes in-place updates.
3. With `unsigned` pointing to the reviewed APK and `signed` to a **new** private output file, run the following **as the owner**. Set `reviewed_sha`, `cert_sha`, `owner_keystore`, `owner_alias` and `ANDROID_BUILD_TOOLS` locally. Digests are 64 hex digits without separators. The verifier reads APKs and public fingerprints. Signing is manual.

```bash
set -e
umask 077
bash release/verify-apk.sh unsigned "$unsigned" "$reviewed_sha" 2
test ! -e "$signed"
"$ANDROID_BUILD_TOOLS/apksigner" sign --ks "$owner_keystore" --ks-key-alias "$owner_alias" \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --v4-signing-enabled false --out "$signed" "$unsigned"
bash release/verify-apk.sh signed "$signed" "$cert_sha" 2 "$unsigned"
```

Keep signed and unsigned hashes, public certificate pin, version, source revision and backend fingerprint as the release receipt. The verifier checks alignment, package, version, debuggability, modern signature, single signer and identical uncompressed entries to the reviewed input. CI receives only unsigned builds. Increment the version code for every subsequent update under this ID.

4. After separate owner approval, install side-by-side at the handset, first with the existing backend. Exercise view/import/export, return to dashboard and refusal of mismatched direct commands using synthetic reports. Approve and review a backed-up Termux update separately before radio tests. Validate a higher-version same-signer update retaining a synthetic archive row before operational reliance. Record only public build metadata and test outcomes.
5. For rollback, return to the existing preview from the launcher. Preserve the Internal installation and its private archive. If a backend replacement was separately authorized, use the installer's specific backup to restore only replaced scripts. A package uninstall erases that package's private data. A lower version code is unsuitable for routine in-place rollback; use the reviewed prior code in a higher version signed by the owner.

Android's signing tool documents signature schemes and verification. [Android apksigner](https://developer.android.com/tools/apksigner) · [Android app signing](https://developer.android.com/studio/publish/app-signing)
