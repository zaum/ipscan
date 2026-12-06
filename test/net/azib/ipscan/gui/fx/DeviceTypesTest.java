package net.azib.ipscan.gui.fx;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DeviceTypesTest {
	@Test
	public void detectsHomeAssistantByPort() {
		assertEquals(DeviceTypes.HOME_ASSISTANT, DeviceTypes.classify("", "80,8123", ""));
		assertEquals(DeviceTypes.HOME_ASSISTANT, DeviceTypes.classify("homeassistant.local", "", ""));
	}

	@Test
	public void detectsRouterByDnsPort() {
		assertEquals(DeviceTypes.ROUTER, DeviceTypes.classify("router.lan", "53,80,443", ""));
	}

	@Test
	public void detectsWindowsBySmbPort() {
		assertEquals(DeviceTypes.WINDOWS, DeviceTypes.classify("", "445", ""));
		assertEquals(DeviceTypes.WINDOWS, DeviceTypes.classify("DESKTOP-ABC", "", ""));
	}

	@Test
	public void detectsMobileByVendor() {
		assertEquals(DeviceTypes.MOBILE, DeviceTypes.classify("", "", "Apple, Inc."));
		assertEquals(DeviceTypes.MOBILE, DeviceTypes.classify("", "62078", ""));
	}

	@Test
	public void detectsIotByVendor() {
		assertEquals(DeviceTypes.IOT, DeviceTypes.classify("", "", "Espressif Inc."));
		assertEquals(DeviceTypes.IOT, DeviceTypes.classify("tasmota-plug", "", ""));
	}

	@Test
	public void fallsBackToLinuxThenUnknown() {
		assertEquals(DeviceTypes.LINUX, DeviceTypes.classify("server", "22", ""));
		assertEquals(DeviceTypes.UNKNOWN, DeviceTypes.classify("unknown-host", "8080", ""));
		assertEquals(DeviceTypes.UNKNOWN, DeviceTypes.classify("", "", ""));
	}

	@Test
	public void firstAddressOfTheNetworkIsARouter() {
		assertEquals(DeviceTypes.ROUTER, DeviceTypes.classify("192.168.0.1", "compalhub.home", "80", ""));
		assertEquals(DeviceTypes.UNKNOWN, DeviceTypes.classify("192.168.0.10", "", "80", ""));
	}

	@Test
	public void routerVendorWins() {
		assertEquals(DeviceTypes.ROUTER, DeviceTypes.classify("10.0.0.2", "", "", "Compal Broadband Networks"));
	}

	@Test
	public void styleClassFollowsType() {
		assertEquals("type-router", DeviceTypes.styleClass(DeviceTypes.ROUTER));
		assertEquals("type-homeassistant", DeviceTypes.styleClass(DeviceTypes.HOME_ASSISTANT));
		assertEquals("type-iot", DeviceTypes.styleClass(DeviceTypes.IOT));
		assertEquals("type-unknown", DeviceTypes.styleClass(DeviceTypes.UNKNOWN));
	}
}
