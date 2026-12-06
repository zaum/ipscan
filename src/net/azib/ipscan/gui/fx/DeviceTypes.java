package net.azib.ipscan.gui.fx;

import java.util.Locale;

/**
 * Guesses the kind of a device from the data the scan already collected.
 *
 * <p>The rules are intentionally simple and ordered from the most specific to
 * the most generic one, so a device is labelled with the first matching type.
 * Every input is optional: a missing hostname, port list or vendor simply does
 * not contribute to the decision.</p>
 */
public final class DeviceTypes {
    public static final String ROUTER = "Router/DNS";
    public static final String HOME_ASSISTANT = "Home Assistant";
    public static final String PRINTER = "Printer";
    public static final String CAMERA = "Camera";
    public static final String NAS = "NAS";
    public static final String WINDOWS = "Windows";
    public static final String MOBILE = "Mobile";
    public static final String IOT = "IoT";
    public static final String LINUX = "Linux";
    public static final String UNKNOWN = "Unknown";

    private DeviceTypes() {
    }

    /**
     * @param hostname  resolved hostname, may be empty
     * @param ports     comma separated list of open ports, may be empty
     * @param macVendor vendor name resolved from the MAC address, may be empty
     */
    public static String classify(String hostname, String ports, String macVendor) {
        return classify("", hostname, ports, macVendor);
    }

    /**
     * @param ip        address of the device, may be empty
     * @param hostname  resolved hostname, may be empty
     * @param ports     comma separated list of open ports, may be empty
     * @param macVendor vendor name resolved from the MAC address, may be empty
     */
    public static String classify(String ip, String hostname, String ports, String macVendor) {
        var host = lower(hostname);
        var vendor = lower(macVendor);
        var address = ip == null ? "" : ip.trim();
        var openPorts = "," + ports.replace(" ", "") + ",";
        // the first address of a home network is almost always the router
        boolean gatewayAddress = address.endsWith(".1");

        if (openPorts.contains(",8123,") || host.contains("homeassistant") || host.contains("home-assistant") || host.contains("hassio"))
            return HOME_ASSISTANT;

        if (openPorts.contains(",53,") || gatewayAddress
            || host.contains("router") || host.contains("fritz") || host.contains("openwrt")
            || host.contains("gateway") || host.contains("dsl-") || host.contains("speedport")
            || host.contains("compal") || host.contains("technicolor") || host.contains("arris")
            || host.contains("tp-link") || host.contains("tplink") || host.contains("netgear")
            || host.contains("d-link") || host.contains("dlink") || host.contains("zte")
            || vendor.contains("compal") || vendor.contains("technicolor") || vendor.contains("arris")
            || vendor.contains("tp-link") || vendor.contains("netgear") || vendor.contains("d-link")
            || vendor.contains("sagemcom") || vendor.contains("calix"))
            return ROUTER;

        if (openPorts.contains(",9100,") || openPorts.contains(",515,") || openPorts.contains(",631,")
            || host.contains("printer") || host.contains("epson") || host.contains("brother") || host.contains("canon"))
            return PRINTER;

        if (openPorts.contains(",554,") || openPorts.contains(",34567,") || openPorts.contains(",8000,")
            || host.contains("cam") || host.contains("reolink") || host.contains("hikvision") || host.contains("dahua"))
            return CAMERA;

        if (openPorts.contains(",5000,") || openPorts.contains(",5001,") || openPorts.contains(",2049,")
            || host.contains("nas") || host.contains("synology") || host.contains("diskstation") || host.contains("qnap"))
            return NAS;

        if (openPorts.contains(",3389,") || openPorts.contains(",445,") || openPorts.contains(",135,")
            || host.contains("windows") || host.startsWith("desktop-") || host.startsWith("win-"))
            return WINDOWS;

        if (openPorts.contains(",62078,") || host.contains("iphone") || host.contains("ipad") || host.contains("android")
            || host.contains("galaxy") || host.contains("redmi") || host.contains("phone")
            || vendor.contains("apple") || vendor.contains("samsung") || vendor.contains("xiaomi")
            || vendor.contains("oneplus") || vendor.contains("huawei"))
            return MOBILE;

        if (openPorts.contains(",1883,") || openPorts.contains(",8883,") || openPorts.contains(",6668,")
            || host.contains("esp") || host.contains("tasmota") || host.contains("shelly") || host.contains("sonoff")
            || host.contains("tuya") || host.contains("sonos") || host.contains("echo") || host.contains("alexa")
            || host.contains("plug") || host.contains("bulb") || host.contains("smart")
            || vendor.contains("espressif") || vendor.contains("tuya") || vendor.contains("signify")
            || vendor.contains("philips") || vendor.contains("itead"))
            return IOT;

        if (openPorts.contains(",22,"))
            return LINUX;

        if (vendor.contains("intel") || vendor.contains("asustek") || vendor.contains("micro-star")
            || vendor.contains("dell") || vendor.contains("hewlett") || vendor.contains("lenovo"))
            return WINDOWS;

        return UNKNOWN;
    }

    /**
     * @return the css class that colours the given type
     */
    public static String styleClass(String type) {
        var slug = type == null ? "" : type.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return switch (slug) {
            case "routerdns" -> "type-router";
            case "homeassistant" -> "type-homeassistant";
            case "printer" -> "type-printer";
            case "camera" -> "type-camera";
            case "nas" -> "type-nas";
            case "windows" -> "type-windows";
            case "mobile" -> "type-mobile";
            case "iot" -> "type-iot";
            case "linux" -> "type-linux";
            default -> "type-unknown";
        };
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
