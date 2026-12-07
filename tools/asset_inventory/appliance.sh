# Portable reduced coverage collector. Only named public device and network properties.
line() {
    # Remove line and field delimiters in device-provided strings.
    printf '%s' "$1"
    shift
    for value do printf '\t%s' "$(printf '%s' "$value" | tr '\t\r\n' '   ')"; done
    printf '\n'
}
line time "$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
if command -v getprop >/dev/null 2>&1 && [ -n "$(getprop ro.build.version.sdk)" ]; then
    line host "$(getprop ro.product.model)" Android "$(getprop ro.product.manufacturer)" "$(getprop ro.product.model)" "$(getprop ro.build.version.release)"
    if command -v termux-wifi-connectioninfo >/dev/null 2>&1; then
        info=$(timeout 5 termux-wifi-connectioninfo 2>/dev/null)
        if [ -n "$info" ] && command -v python >/dev/null 2>&1; then
            printf '%s' "$info" | python -c 'import json,sys; d=json.load(sys.stdin); print("wifi\t"+"\t".join(str(d.get(k,"")).replace("\t"," ").replace("\n"," ") for k in ("ssid","bssid","mac_address","ip")))' 2>/dev/null
        fi
    fi
    line limit "Android application sandbox limits controller, bond and interface visibility. Saved pairing evidence is separate."
else
    model=$(getcfg System Model -f /etc/config/uLinux.conf 2>/dev/null)
    line host "$(hostname)" "$(uname -s)" "$(cat /sys/class/dmi/id/sys_vendor 2>/dev/null)" "$model" "$(uname -r)"
    line limit "Portable appliance collector has no BlueZ property adapter. Bluetooth coverage unknown."
fi
for n in /sys/class/net/*; do
    [ -e "$n" ] || continue
    name=$(basename "$n")
    [ "$name" != lo ] || continue
    medium=virtual
    [ -e "$n/device" ] && [ "$(cat "$n/type" 2>/dev/null)" = 1 ] && medium=ethernet
    { [ -d "$n/wireless" ] || [ -e "$n/phy80211" ] || [ "$name" = wlan0 ]; } && medium=wifi
    addr=$(cat "$n/address" 2>/dev/null)
    kind=$(cat "$n/addr_assign_type" 2>/dev/null)
    perm=$(ethtool -P "$name" 2>/dev/null | sed -n 's/^Permanent address: //p')
    [ -z "$perm" ] && [ "$kind" = 0 ] && [ "$medium" != virtual ] && perm=$addr
    ipv4=$(ip -4 -o addr show dev "$name" 2>/dev/null | awk '{split($4,a,"/"); print a[1]}' | head -1)
    line iface "$name" "$medium" "$addr" "$perm" "$kind" "$ipv4" "$(cat "$n/operstate" 2>/dev/null)"
done
ip -4 neigh show 2>/dev/null | awk '$2=="dev" && $4=="lladdr" {printf "neighbor\t%s\t%s\t%s\t%s\n",$1,$5,$3,$6}'
for n in /sys/bus/usb/devices/*; do
    [ -r "$n/idVendor" ] || continue
    v=$(cat "$n/idVendor")
    p=$(cat "$n/product" 2>/dev/null)
    case "$v:$p" in 046d:*|*Bluetooth*|*Receiver*|*Meshtastic*) line usb "$v" "$(cat "$n/idProduct")" "$p";; esac
done
