# Internal release and handset acceptance

The operator approved `com.digitaldropkick.pocket.internal`. Version code 1 starts this package's update sequence. Debug builds use `.internal.debug`. The historical dashboard and BLE previews have different application IDs. Their app-private storage stays with their original packages. The new app creates its own private archive. A Termux utility update is a separate operation shared by all dashboards.

1. Select an exact reviewed commit and the unsigned artifact from its successful integration run. Verify the commit and recorded backend fingerprint in `candidate.txt`. Copy the unsigned SHA-256 from that trusted build record. A local rebuild can have a different digest. Review and pin that build separately if using it.
2. On the owner's offline signing workstation, use Android Build Tools 34.0.0 and a compatible Java runtime. Supply only public values to the verifier. The owner creates or selects the long-lived release key outside this checkout and CI, enters passwords at interactive prompts, keeps two separately secured encrypted backups and verifies one restore before first use. Record the independently confirmed public certificate SHA-256 and key alias with the owner's recovery notes. Loss of the sole working key jeopardizes in-place updates.
3. With `unsigned` pointing to the reviewed APK and `signed` to a **new** private output file, run the following **as the owner**. Set `reviewed_sha`, `cert_sha`, `owner_keystore`, `owner_alias` and `ANDROID_BUILD_TOOLS` locally. Digests are 64 hex digits without separators. The verifier reads APKs and public fingerprints. Signing is manual.

```bash
set -e
umask 077
bash release/verify-apk.sh unsigned "$unsigned" "$reviewed_sha" 1
test ! -e "$signed"
"$ANDROID_BUILD_TOOLS/apksigner" sign --ks "$owner_keystore" --ks-key-alias "$owner_alias" \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --v4-signing-enabled false --out "$signed" "$unsigned"
bash release/verify-apk.sh signed "$signed" "$cert_sha" 1 "$unsigned"
```

Keep signed and unsigned hashes, public certificate pin, version, source revision and backend fingerprint as the release receipt. The verifier checks alignment, package, version, debuggability, modern signature, single signer and identical uncompressed entries to the reviewed input. CI receives only unsigned builds. Increment the version code for every subsequent update under this ID.

4. After separate owner approval, install side-by-side at the handset, first with the existing backend. Exercise view/import/export, return to dashboard and refusal of mismatched direct commands using synthetic reports. Approve and review a backed-up Termux update separately before radio tests. Validate a higher-version same-signer update retaining a synthetic archive row before operational reliance. Record only public build metadata and test outcomes.
5. For rollback, return to the existing preview from the launcher. Preserve the Internal installation and its private archive. If a backend replacement was separately authorized, use the installer's specific backup to restore only replaced scripts. A package uninstall erases that package's private data. A lower version code is unsuitable for routine in-place rollback; use the reviewed prior code in a higher version signed by the owner.

Android's signing tool documents signature schemes and verification. [Android apksigner](https://developer.android.com/tools/apksigner) · [Android app signing](https://developer.android.com/studio/publish/app-signing)
