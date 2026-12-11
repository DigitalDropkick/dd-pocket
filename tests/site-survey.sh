#!/usr/bin/env bash
# Exercise site workflow without root, network access or a physical radio.
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd)
fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
export HOME="$fixture/home"
export DD_BEACON_FIXTURE="$here/e2e/beacon_fixture.py"
export PATH="$fixture/bin:$PATH"
mkdir -p "$HOME" "$fixture/bin"
cp "$here/../scripts/monscan" "$fixture/bin/"
for name in monreport moninventory iw tcpdump; do
    printf "#!/usr/bin/env bash\nexit 0\n" > "$fixture/bin/$name"
done
cat > "$fixture/bin/dd-pocket-radio-common" <<'MOCK'
sleep() { :; }
dd_begin() { :; }
dd_check_recovery_path() {
    if [[ ${MOCK_PEER:-ok} == lost_after_first && ! -s "$HOME/dwell-commands" ]]; then return 0; fi
    [[ ${MOCK_PEER:-ok} == ok ]]
}
dd_pending_health() { :; }
dd_restore() { [[ "${MOCK_RECOVERY:-ok}" == ok ]]; }
dd_root_capture() { dd_root "$@"; }
dd_root() {
    case "$1" in
        *"cmd wifi status") echo "Wifi is disabled" ;;
        *"dev wlan0 info") echo "type monitor" ;;
        *"set freq "*) [[ "${MOCK_TUNE:-ok}" == ok ]] ;;
        *"type mgt subtype beacon"*) printf '%s\n' "$1" >> "$HOME/dwell-commands"; python3 "$DD_BEACON_FIXTURE" 2412; return 124 ;;
        *) : ;;
    esac
}
MOCK
cat > "$fixture/bin/monreport" <<'MOCK'
#!/usr/bin/env bash
case "$1" in
    --field-channel) printf '%s %s\n' "$2" "$3" >> "$HOME/dwells";;
    --field-end) printf '%s %s\n' "$2" "$3" > "$HOME/terminal";;
    *) printf '%s\n' "$1" > "$HOME/reported";;
esac
MOCK
cat > "$fixture/bin/moninventory" <<'MOCK'
#!/usr/bin/env bash
printf "%s\n" "$*" >> "$HOME/imported"
if [[ "$1" == import ]]; then [[ "$3" == "$(cat "$HOME/reported")" ]]; fi
MOCK
chmod +x "$fixture/bin/"*
run() { bash "$fixture/bin/monscan" "$@"; }
if run --authorized --site "invalid site"; then exit 1; fi
[[ ! -e "$HOME/.local/share/dd-pocket/rf-surveys" ]]
if run --authorized --profile invalid; then exit 1; fi
run --authorized --profile quick
[[ $(wc -l < "$(cat "$HOME/reported")/coverage.csv") == 3 ]]
for plan in dual-10 dual-15; do
    : > "$HOME/dwell-commands"
    run --authorized --profile "$plan"
    [[ $(wc -l < "$(cat "$HOME/reported")/coverage.csv") == 13 ]]
    [[ $(grep -c -- "-k 3 ${plan#dual-} " "$HOME/dwell-commands") == 12 ]]
done
: > "$HOME/dwell-commands"
if MOCK_PEER=lost_after_first run --authorized --profile dual-15 --site lab; then exit 1; fi
[[ $(wc -l < "$HOME/dwell-commands") == 1 ]]
[[ $(wc -l < "$(cat "$HOME/reported")/coverage.csv") == 2 ]]
grep -Fxq "$(cat "$HOME/reported") partial" "$HOME/terminal"
[[ ! -e "$HOME/imported" ]]
if MOCK_PEER=lost run --authorized --profile quick; then exit 1; fi
run --authorized
[[ ! -e "$HOME/imported" ]]
run --authorized --site lab
grep -Fxq "import lab $(cat "$HOME/reported")" "$HOME/imported"
grep -Fxq "compare lab" "$HOME/imported"
grep -Fxq "$(cat "$HOME/reported") complete" "$HOME/terminal"
grep -Fxq "$(cat "$HOME/reported") 2412" "$HOME/dwells"
rm "$HOME/imported"
if MOCK_TUNE=fail run --authorized --site lab; then exit 1; fi
[[ ! -e "$HOME/imported" ]]
if MOCK_RECOVERY=fail run --authorized --site lab; then exit 1; fi
[[ ! -e "$HOME/imported" ]]
[[ -s "$(cat "$HOME/reported")/coverage.csv" ]]
grep -Fxq "$(cat "$HOME/reported") recovery_unverified" "$HOME/terminal"
echo "PASS: explicit site, exact survey path, no import on failed tuning/recovery, standalone mode"
