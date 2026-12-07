# Run locally in Windows PowerShell 5.1 or stream through authenticated SSH.
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$limits = [Collections.Generic.List[string]]::new()
$ifaces = @()
$usb = @()
$controllers = @()
$peripherals = @()
$neighbors = @()
try {
    $system = Get-CimInstance Win32_ComputerSystem
    $os = (Get-CimInstance Win32_OperatingSystem).Caption
} catch { $limits.Add('Computer model unavailable') }
try {
    $ips = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue)
    foreach ($n in (Get-NetAdapter -IncludeHidden)) {
        $medium = 'virtual'
        if ($n.HardwareInterface) {
            switch ([int]$n.NdisPhysicalMedium) {
                1 { $medium = 'wifi' }
                9 { $medium = 'wifi' }
                14 { $medium = 'ethernet' }
                default { $medium = 'other' }
            }
        }
        $ifaces += [ordered]@{name=$n.Name;medium=$medium;current=("$($n.MacAddress)" -replace '-',':');
            permanent=("$($n.PermanentAddress)" -replace '-',':');state="$($n.Status)";
            ipv4=@($ips | Where-Object InterfaceIndex -eq $n.ifIndex | ForEach-Object IPAddress)}
    }
    $wlan = @(netsh wlan show interfaces)
    $name = ''; $ssid = ''; $bssid = ''
    foreach ($line in ($wlan + @(' END'))) {
        if ($line -match '^\s*Name\s*:\s*(.+)$' -or $line -eq ' END') {
            foreach ($item in $ifaces) {
                if ($name -and $item.name -eq $name -and $bssid) { $item.bssid=$bssid; $item.ssid=$ssid }
            }
            $name=$matches[1]; $ssid=''; $bssid=''
        } elseif ($line -match '^\s*(?:AP\s+)?BSSID\s*:\s*([0-9a-f:]{17})') { $bssid=$matches[1].ToUpper() }
        elseif ($line -match '^\s*SSID\s*:\s*(.+)$') { $ssid=$matches[1] }
    }
    if (!@($ifaces | Where-Object { $_.bssid }).Count) { $limits.Add('No readable associated BSSID; WLAN may be disconnected, localized or permission limited') }
} catch { $limits.Add('Network interface enumeration incomplete') }
try {
    $neighbors = @(Get-NetNeighbor -AddressFamily IPv4 | Where-Object { $_.LinkLayerAddress -and $_.State -in 'Reachable','Stale','Delay','Probe' } |
        ForEach-Object { @{ip=$_.IPAddress;address=($_.LinkLayerAddress -replace '-',':');interface=$_.InterfaceAlias;state="$($_.State)"} })
} catch { $limits.Add('Local neighbor cache unavailable') }
function DeviceProp($id,$key) {
    try { (Get-PnpDeviceProperty -InstanceId $id -KeyName $key -ErrorAction Stop).Data } catch { $null }
}
function FormatAddress($s) {
    $a = ("$s" -replace '[:-]','')
    if ($a -match '^[0-9a-f]{12}$') { return (($a.ToUpper() -split '(?<=\G..)(?!$)') -join ':') }
    return ''
}
try {
    $serviceByContainer = @{}
    $btDevices = @(Get-PnpDevice -Class Bluetooth)
    foreach ($service in $btDevices) {
        if ($service.InstanceId -match '^BTHENUM\\\{([0-9A-F-]{36})\}') {
            $uuid = $matches[1].ToLower()
            $container = "$(DeviceProp $service.InstanceId 'DEVPKEY_Device_ContainerId')"
            if ($container -and $container -notmatch '^\{?0{8}-') { $serviceByContainer[$container] = @($serviceByContainer[$container] | Where-Object { $_ }) + $uuid }
        }
    }
    foreach ($d in $btDevices) {
        if ($d.InstanceId -match '^(BTHENUM|BTHLE)\\DEV_([A-F0-9]{12})(?:\\|$)') {
            $kind = if ($matches[1] -eq 'BTHLE') {'ble'} else {'classic'}
            $addr = FormatAddress $matches[2]
            $container = "$(DeviceProp $d.InstanceId 'DEVPKEY_Device_ContainerId')"
            $services=@($serviceByContainer[$container] | Where-Object { $_ } | Sort-Object -Unique)
            $peripherals += @{Address=$addr;Name=$d.FriendlyName;transport=$kind;source='PnP historical device record';UUIDs=$services}
        } elseif ($d.InstanceId -match '^(USB|PCI|UART|ACPI)\\') {
            $a = DeviceProp $d.InstanceId 'DEVPKEY_Bluetooth_RadioAddress'
            $controllers += @{Name=$d.FriendlyName;Address=(FormatAddress $a);source='local PnP Bluetooth radio';state="$($d.Status)"}
        }
    }
    foreach ($d in (Get-PnpDevice -PresentOnly | Where-Object { $_.InstanceId -match '^USB\\VID_([0-9A-F]{4})&PID_([0-9A-F]{4})' -and ($_.InstanceId -like 'USB\VID_046D*' -or $_.FriendlyName -match 'Bluetooth|Receiver|Meshtastic') })) {
        if ($d.InstanceId -match '^USB\\VID_([0-9A-F]{4})&PID_([0-9A-F]{4})') { $usb += @{vendor=$matches[1];product_id=$matches[2];product=$d.FriendlyName} }
    }
} catch { $limits.Add('PnP device records incomplete') }
try {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $di = [Windows.Devices.Enumeration.DeviceInformation,Windows.Devices.Enumeration,ContentType=WindowsRuntime]
    $classic = [Windows.Devices.Bluetooth.BluetoothDevice,Windows.Devices.Bluetooth,ContentType=WindowsRuntime]
    $le = [Windows.Devices.Bluetooth.BluetoothLEDevice,Windows.Devices.Bluetooth,ContentType=WindowsRuntime]
    $collection = [Windows.Devices.Enumeration.DeviceInformationCollection,Windows.Devices.Enumeration,ContentType=WindowsRuntime]
    $async = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
        $_.Name -eq 'AsTask' -and $_.IsGenericMethod -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation'+[char]96+'1'
    } | Select-Object -First 1
    try {
        $atype = [Windows.Devices.Bluetooth.BluetoothAdapter,Windows.Devices.Bluetooth,ContentType=WindowsRuntime]
        $radioTask = $async.MakeGenericMethod($atype).Invoke($null,@($atype::GetDefaultAsync()))
        if ($radioTask.Wait(4000) -and $radioTask.Result) {
            $radio = $radioTask.Result
            $controllers += @{Address=(FormatAddress ('{0:X12}' -f $radio.BluetoothAddress)); source='WinRT default local controller';
                Classic=$radio.IsClassicSupported; LE=$radio.IsLowEnergySupported; Central=$radio.IsCentralRoleSupported; Peripheral=$radio.IsPeripheralRoleSupported}
        }
    } catch { $limits.Add('Default controller address unavailable to WinRT') }
    [string[]]$props = @('System.Devices.Aep.DeviceAddress','System.Devices.Aep.IsConnected','System.Devices.Aep.Bluetooth.Le.AddressType')
    foreach ($kind in 'classic','ble') {
        $select = if ($kind -eq 'ble') { $le::GetDeviceSelectorFromPairingState($true) } else { $classic::GetDeviceSelectorFromPairingState($true) }
        $op = $di::FindAllAsync($select,$props)
        $task = $async.MakeGenericMethod($collection).Invoke($null,@($op))
        if (!$task.Wait(5000)) { throw 'WinRT timeout' }
        foreach ($r in $task.Result) {
            $addr=FormatAddress $r.Properties[$props[0]]
            if ($addr) { $peripherals += @{Address=$addr;Name=$r.Name;transport=$kind;Paired=$true;Connected=$r.Properties[$props[1]];AddressType=$r.Properties[$props[2]];source='WinRT paired selector'} }
        }
    }
} catch { $limits.Add('WinRT paired metadata incomplete in this session; rerun from signed-in desktop') }
$limits.Add('PnP records can be historical. UUIDs reflect locally registered services only. Per-adapter capabilities are limited to properties exposed to this session.')
[ordered]@{schema='dd-pocket-host-v1';collected_at=[DateTimeOffset]::UtcNow.ToString('o');hostname=$env:COMPUTERNAME;configured_name=$env:COMPUTERNAME;
    os=$os;model=$system.Model;manufacturer=$system.Manufacturer;interfaces=@($ifaces);controllers=@($controllers);
    peripherals=@($peripherals);usb=@($usb);neighbors=@($neighbors);limitations=@($limits)} | ConvertTo-Json -Depth 6 -Compress
