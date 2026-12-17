/*
  This file is a part of Angry IP Scanner source code,
  see http://www.angryip.org/ for more information.
  Licensed under GPLv2.
 */

package net.azib.ipscan.config;

import net.azib.ipscan.core.ScanningResult;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.util.Properties;
import java.util.logging.Level;

/**
 * StarredConfig - persists the starred (favorite) hosts of the results table.
 *
 * Starred hosts are stored in a plain file (starred.txt) inside the program's
 * config directory, so the stars survive program restarts, updates and
 * rescans. Hosts are keyed by MAC address when known, falling back to the
 * IP address (same scheme as {@link CommentsConfig}).
 */
public class StarredConfig {
	private final File file;
	private final Properties starred = new Properties();

	public StarredConfig(Config config) {
		this(new File(config.getConfigDir(), "starred.txt"));
	}

	public StarredConfig(File file) {
		this.file = file;
		load();
	}

	private void load() {
		if (!file.exists()) return;
		try (var in = new FileInputStream(file)) {
			starred.load(in);
		}
		catch (IOException e) {
			LoggerFactory.getLogger().log(Level.WARNING, "Cannot load starred hosts from " + file, e);
		}
	}

	private void save() {
		try {
			var dir = file.getParentFile();
			if (dir != null && !dir.exists()) dir.mkdirs();
			try (var out = new FileOutputStream(file)) {
				starred.store(out, "Angry IP Scanner starred hosts");
			}
		}
		catch (IOException e) {
			LoggerFactory.getLogger().log(Level.WARNING, "Cannot save starred hosts to " + file, e);
		}
	}

	public boolean isStarred(InetAddress address, String mac) {
		if (mac != null && starred.getProperty(mac) != null) return true;
		return starred.getProperty(address.getHostAddress()) != null;
	}

	public boolean isStarred(ScanningResult result) {
		return isStarred(result.getAddress(), result.getMac());
	}

	public void setStarred(ScanningResult result, boolean starred) {
		var mac = result.getMac();
		var ip = result.getAddress().getHostAddress();

		if (starred) {
			// remove any stale IP-based entry to avoid duplicates when keying by MAC
			if (mac != null)
				this.starred.remove(ip);
			this.starred.setProperty(mac != null ? mac : ip, "1");
		}
		else {
			// remove both possible keys: the host may have been starred
			// before its MAC address was known
			this.starred.remove(ip);
			if (mac != null)
				this.starred.remove(mac);
		}

		// persist immediately so that stars are not lost on crash or restart
		save();
	}
}
