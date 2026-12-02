package com.digitaldropkick.pocket;

import java.util.Map;
import static java.util.Map.entry;

// Factual subset of Bluetooth SIG Assigned Numbers. See docs/bluetooth-validation.md.
final class AssignedNumbers {
    static final String REVISION = "785389415fdf85b76d7f239cf9e9a41ab6e3ea24";
    static final String SOURCE = "https://bitbucket.org/bluetooth-SIG/public/src/" + REVISION + "/assigned_numbers/";
    static final String MESH = "6ba1b218-15a8-461f-9fa8-5dcae273eafd";
    static final Map<Integer,String> COMPANIES = Map.ofEntries(
        entry(0, "Ericsson AB"),
        entry(2, "Intel Corp."),
        entry(6, "Microsoft"),
        entry(9, "Infineon Technologies AG"),
        entry(10, "Qualcomm Technologies International, Ltd. (QTIL)"),
        entry(13, "Texas Instruments Inc."),
        entry(15, "Broadcom Corporation"),
        entry(29, "Qualcomm"),
        entry(48, "ST Microelectronics"),
        entry(57, "Integrated System Solution Corp."),
        entry(76, "Apple, Inc."),
        entry(87, "Harman International Industries, Inc."),
        entry(89, "Nordic Semiconductor ASA"),
        entry(93, "Realtek Semiconductor Corporation"),
        entry(101, "HP, Inc."),
        entry(117, "Samsung Electronics Co. Ltd."),
        entry(135, "Garmin International, Inc."),
        entry(158, "Bose Corporation"),
        entry(224, "Google"),
        entry(305, "Cypress Semiconductor"),
        entry(369, "Amazon.com Services LLC"),
        entry(474, "Logitech International SA"),
        entry(529, "Telink Semiconductor Co. Ltd"),
        entry(741, "Espressif Systems (Shanghai) Co., Ltd."),
        entry(767, "Silicon Laboratories"),
        entry(911, "Xiaomi Inc."),
        entry(1363, "Nintendo Co., Ltd."),
        entry(1660, "Tile, Inc."),
        entry(4160, "Raspberry Pi"));
    static final Map<String,String> SERVICES = Map.ofEntries(
        entry("00001800-0000-1000-8000-00805f9b34fb", "GAP"),
        entry("00001801-0000-1000-8000-00805f9b34fb", "GATT"),
        entry("00001802-0000-1000-8000-00805f9b34fb", "Immediate Alert"),
        entry("00001803-0000-1000-8000-00805f9b34fb", "Link Loss"),
        entry("00001804-0000-1000-8000-00805f9b34fb", "Tx Power"),
        entry("00001805-0000-1000-8000-00805f9b34fb", "Current Time"),
        entry("00001806-0000-1000-8000-00805f9b34fb", "Reference Time Update"),
        entry("00001807-0000-1000-8000-00805f9b34fb", "Next DST Change"),
        entry("00001808-0000-1000-8000-00805f9b34fb", "Glucose"),
        entry("00001809-0000-1000-8000-00805f9b34fb", "Health Thermometer"),
        entry("0000180a-0000-1000-8000-00805f9b34fb", "Device Information"),
        entry("0000180d-0000-1000-8000-00805f9b34fb", "Heart Rate"),
        entry("0000180e-0000-1000-8000-00805f9b34fb", "Phone Alert Status"),
        entry("0000180f-0000-1000-8000-00805f9b34fb", "Battery"),
        entry("00001810-0000-1000-8000-00805f9b34fb", "Blood Pressure"),
        entry("00001811-0000-1000-8000-00805f9b34fb", "Alert Notification"),
        entry("00001812-0000-1000-8000-00805f9b34fb", "Human Interface Device"),
        entry("00001813-0000-1000-8000-00805f9b34fb", "Scan Parameters"),
        entry("00001814-0000-1000-8000-00805f9b34fb", "Running Speed and Cadence"),
        entry("00001815-0000-1000-8000-00805f9b34fb", "Automation IO"),
        entry("00001816-0000-1000-8000-00805f9b34fb", "Cycling Speed and Cadence"),
        entry("00001818-0000-1000-8000-00805f9b34fb", "Cycling Power"),
        entry("00001819-0000-1000-8000-00805f9b34fb", "Location and Navigation"),
        entry("0000181a-0000-1000-8000-00805f9b34fb", "Environmental Sensing"),
        entry("0000181b-0000-1000-8000-00805f9b34fb", "Body Composition"),
        entry("0000181c-0000-1000-8000-00805f9b34fb", "User Data"),
        entry("0000181d-0000-1000-8000-00805f9b34fb", "Weight Scale"),
        entry("0000181e-0000-1000-8000-00805f9b34fb", "Bond Management"),
        entry("0000181f-0000-1000-8000-00805f9b34fb", "Continuous Glucose Monitoring"),
        entry("00001820-0000-1000-8000-00805f9b34fb", "Internet Protocol Support"),
        entry("00001821-0000-1000-8000-00805f9b34fb", "Indoor Positioning"),
        entry("00001822-0000-1000-8000-00805f9b34fb", "Pulse Oximeter"),
        entry("00001823-0000-1000-8000-00805f9b34fb", "HTTP Proxy"),
        entry("00001824-0000-1000-8000-00805f9b34fb", "Transport Discovery"),
        entry("00001825-0000-1000-8000-00805f9b34fb", "Object Transfer"),
        entry("00001826-0000-1000-8000-00805f9b34fb", "Fitness Machine"),
        entry("00001827-0000-1000-8000-00805f9b34fb", "Mesh Provisioning"),
        entry("00001828-0000-1000-8000-00805f9b34fb", "Mesh Proxy"),
        entry("00001829-0000-1000-8000-00805f9b34fb", "Reconnection Configuration"),
        entry(MESH, "Meshtastic"));
    private AssignedNumbers() {}
}
