package net.azib.ipscan.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Stores when an IP address was last seen online.
 *
 * <p>Kept in a plain file inside the program's config directory, so the values
 * survive program restarts and updates. Writes are throttled: during a scan
 * many addresses are seen, but the file is written at most every few seconds.</p>
 */
public class LastSeenConfig {
	static final long SAVE_INTERVAL_MS = 3000;

	private final File file;
	private final Map<String, Long> seen = new ConcurrentHashMap<>();
	private volatile boolean dirty;
	private volatile long lastSave;

	public LastSeenConfig(Config config) {
		this(new File(config.getConfigDir(), "last-seen.txt"));
	}

	public LastSeenConfig(File file) {
		this.file = file;
		load();
	}

	private void load() {
		if (!file.exists()) return;
		var properties = new Properties();
		try (var in = new FileInputStream(file)) {
			properties.load(in);
		}
		catch (IOException e) {
			LoggerFactory.getLogger().log(Level.WARNING, "Cannot load last seen times from " + file, e);
			return;
		}
		for (var name : properties.stringPropertyNames()) {
			try {
				seen.put(name, Long.parseLong(properties.getProperty(name)));
			}
			catch (NumberFormatException ignored) {
			}
		}
	}

	/**
	 * @return the last time the address was seen, or 0 if it was never seen
	 */
	public long get(String ip) {
		var millis = seen.get(ip);
		return millis == null ? 0 : millis;
	}

	/**
	 * Remembers that the address was online at the given time.
	 */
	public void touch(String ip, long millis) {
		seen.put(ip, millis);
		dirty = true;
		saveIfDue();
	}

	private void saveIfDue() {
		var now = System.currentTimeMillis();
		if (now - lastSave < SAVE_INTERVAL_MS) return;
		save();
	}

	public synchronized void save() {
		if (!dirty) return;
		var properties = new Properties();
		for (var entry : seen.entrySet()) {
			properties.setProperty(entry.getKey(), String.valueOf(entry.getValue()));
		}
		try {
			var dir = file.getParentFile();
			if (dir != null && !dir.exists()) dir.mkdirs();
			try (var out = new FileOutputStream(file)) {
				properties.store(out, "Angry IP Scanner last seen times");
			}
			dirty = false;
			lastSave = System.currentTimeMillis();
		}
		catch (IOException e) {
			LoggerFactory.getLogger().log(Level.WARNING, "Cannot save last seen times to " + file, e);
		}
	}
}
