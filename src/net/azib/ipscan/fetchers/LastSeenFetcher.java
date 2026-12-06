package net.azib.ipscan.fetchers;

import net.azib.ipscan.config.Config;
import net.azib.ipscan.config.LastSeenConfig;
import net.azib.ipscan.core.ScanningResult.ResultType;
import net.azib.ipscan.core.ScanningSubject;
import net.azib.ipscan.util.TimeFormats;

/**
 * Shows when the address was last seen online.
 *
 * <p>Alive addresses are recorded with the current time, so the column shows
 * "now" for them. Dead addresses keep the time of their last successful scan,
 * which is what makes the column useful between scans.</p>
 */
public class LastSeenFetcher extends AbstractFetcher {
	public static final String ID = "fetcher.lastSeen";

	private final LastSeenConfig lastSeenConfig;

	public LastSeenFetcher(LastSeenConfig lastSeenConfig) {
		this.lastSeenConfig = lastSeenConfig;
	}

	public String getId() {
		return ID;
	}

	public Object scan(ScanningSubject subject) {
		var ip = subject.getAddress().getHostAddress();
		var type = subject.getResultType();
		if (type == ResultType.ALIVE || type == ResultType.WITH_PORTS) {
			lastSeenConfig.touch(ip, System.currentTimeMillis());
		}
		return TimeFormats.format(lastSeenConfig.get(ip), Config.getConfig().forGUI().timeFormat);
	}
}
