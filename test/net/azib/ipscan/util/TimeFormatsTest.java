package net.azib.ipscan.util;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.Assert.assertEquals;

public class TimeFormatsTest {
	@Test
	public void smartFormatUsesRelativeUnits() {
		long now = System.currentTimeMillis();
		assertEquals("now", TimeFormats.format(now - 1000, "smart"));
		assertEquals("30 sec", TimeFormats.format(now - 30_000, "smart"));
		assertEquals("5 min", TimeFormats.format(now - 5 * 60_000, "smart"));
		assertEquals("2 hours", TimeFormats.format(now - 2 * 3_600_000L, "smart"));
		assertEquals("3 days", TimeFormats.format(now - 3 * 86_400_000L, "smart"));
	}

	@Test
	public void customPatternIsUsed() {
		long millis = LocalDateTime.of(2020, 1, 2, 3, 4, 5)
			.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
		assertEquals("03:04:05", TimeFormats.format(millis, "HH:mm:ss"));
	}

	@Test
	public void emptyForUnknownTime() {
		assertEquals("", TimeFormats.format(0, "smart"));
	}
}
