package net.azib.ipscan.config;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

public class DefaultOpenerConfigTest {
	@Test
	public void assignsAndReadsOpeners() throws Exception {
		var config = new DefaultOpenerConfig(File.createTempFile("openers", ".txt"));
		config.set("10.0.0.1", "Ping");
		assertEquals("Ping", config.get("10.0.0.1"));
		assertNull(config.get("10.0.0.2"));
	}

	@Test
	public void fallsBackToWebBrowserForUnassignedAddresses() throws Exception {
		var config = new DefaultOpenerConfig(File.createTempFile("openers", ".txt"));
		var fallback = DefaultOpenerConfig.defaultOpenerName();

		assertFalse(fallback.isEmpty());
		assertEquals(fallback, config.getOrDefault("10.0.0.2"));

		config.set("10.0.0.3", "Ping");
		assertEquals("Ping", config.getOrDefault("10.0.0.3"));
	}
}
