/*
  This file is a part of Angry IP Scanner source code,
  see http://www.angryip.org/ for more information.
  Licensed under GPLv2.
 */
package net.azib.ipscan.config;

import net.azib.ipscan.fetchers.Fetcher;
import net.azib.ipscan.fetchers.HostnameFetcher;
import net.azib.ipscan.fetchers.IPFetcher;
import net.azib.ipscan.fetchers.PingFetcher;

import java.util.prefs.Preferences;

public class GUIConfig {
	private Preferences preferences;
	
	public boolean isFirstRun;
	public boolean versionCheckEnabled;
	public String lastRunVersion;
	public long lastVersionCheck;
	public int activeFeeder;
	public DisplayMethod displayMethod;
	public boolean showScanStats;
	public boolean askScanConfirmation;
	public boolean autoStartScan;
	/** UI theme: system, dark or light */
	public String theme;
	/** format of the last seen column: smart or a pattern accepted by DateTimeFormatter */
	public String timeFormat;
	
	public int[] mainWindowSize;
	public int[] mainWindowPosition;
	public boolean isMainWindowMaximized;
	
	public int[] detailsWindowSize;
	
	public enum DisplayMethod {ALL, ALIVE, PORTS}

	GUIConfig(Preferences preferences) {
		this.preferences = preferences;
		load();
	}
	
	private void load() {
		if (!preferences.getBoolean("windowHeightReset4", false)) {
			preferences.remove("windowHeight");
			preferences.putBoolean("windowHeightReset4", true);
		}
		if (!preferences.getBoolean("windowWidthReset", false)) {
			preferences.remove("windowWidth");
			preferences.putBoolean("windowWidthReset", true);
		}
		isFirstRun = preferences.getBoolean("firstRun", true);
		versionCheckEnabled = preferences.getBoolean("versionCheckEnabled", true);
		lastRunVersion = preferences.get("lastRunVersion", "Unknown");
		lastVersionCheck = preferences.getLong("lastVersionCheck", System.currentTimeMillis());
		activeFeeder = preferences.getInt("activeFeeder", 0);
		displayMethod = DisplayMethod.valueOf(preferences.get("displayMethod", DisplayMethod.ALIVE.toString()));
		showScanStats = preferences.getBoolean("showScanStats", true);
		askScanConfirmation = preferences.getBoolean("askScanConfirmation", true);
		autoStartScan = preferences.getBoolean("autoStartScan", false);
		theme = preferences.get("theme", "system");
		timeFormat = preferences.get("timeFormat", "smart");

		isMainWindowMaximized = preferences.getBoolean("windowMaximized", false);
		mainWindowSize = new int[] {preferences.getInt("windowWidth", 760), preferences.getInt("windowHeight", 640)};
		mainWindowPosition = new int[] {preferences.getInt("windowX", 50), preferences.getInt("windowY", 85)};
		detailsWindowSize = new int[] {preferences.getInt("detailsWidth", 400), preferences.getInt("detailsHeight", 300)};
	}

	public void store() {
		preferences.putBoolean("firstRun", isFirstRun);
		preferences.putBoolean("versionCheckEnabled", versionCheckEnabled);
		preferences.put("lastRunVersion", lastRunVersion);
		preferences.putLong("lastVersionCheck", lastVersionCheck);
		preferences.putInt("activeFeeder", activeFeeder);
		preferences.put("displayMethod", displayMethod.toString());
		preferences.putBoolean("showScanStats", showScanStats);
		preferences.putBoolean("askScanConfirmation", askScanConfirmation);
		preferences.putBoolean("autoStartScan", autoStartScan);
		preferences.put("theme", theme);
		preferences.put("timeFormat", timeFormat);

		preferences.putBoolean("windowMaximized", isMainWindowMaximized);
		if (!isMainWindowMaximized) {
			preferences.putInt("windowWidth", mainWindowSize[0]);
			preferences.putInt("windowHeight", mainWindowSize[1]);

			preferences.putInt("windowX", mainWindowPosition[0]);
			preferences.putInt("windowY", mainWindowPosition[1]);
		}
		
		preferences.putInt("detailsWidth", detailsWindowSize[0]);
		preferences.putInt("detailsHeight", detailsWindowSize[1]);
	}

	/**
	 * @return column width corresponding to a fetcher
	 */
	public int getColumnWidth(Fetcher fetcher) {
		var width = preferences.getInt("columnWidth." + fetcher.getId(), 0);
		if (width == 0) {
			// use different default widths
			if (fetcher instanceof IPFetcher || fetcher instanceof HostnameFetcher)
				width = 140;
			else
			if (fetcher instanceof PingFetcher)
				width = 60;
			else
				width = 90;
		}
		return width;
	}
	
	/**
	 * Persist the width of a column corresponding to a fetcher
	 */
	public void setColumnWidth(Fetcher fetcher, int width) {
		preferences.putInt("columnWidth." + fetcher.getId(), width);
	}

	/**
	 * @return the saved visual order of column fetcher ids, or null if none is stored
	 */
	public String[] getColumnOrder() {
		var order = preferences.get("columnOrder", null);
		if (order == null || order.isEmpty()) return null;
		return order.split(",");
	}

	/**
	 * Persist the visual order of column fetcher ids
	 */
	public void setColumnOrder(String[] fetcherIds) {
		preferences.put("columnOrder", String.join(",", fetcherIds));
	}

	/**
	 * @return whether the derived Type column is shown in the results table
	 */
	public boolean isTypeColumnVisible() {
		return preferences.getBoolean("typeColumnVisible", true);
	}

	/**
	 * Persist the visibility of the derived Type column
	 */
	public void setTypeColumnVisible(boolean visible) {
		preferences.putBoolean("typeColumnVisible", visible);
	}

	/**
	 * @return whether the favorites star column is shown in the results table
	 */
	public boolean isStarColumnVisible() {
		return preferences.getBoolean("starColumnVisible", true);
	}

	/**
	 * Persist the visibility of the favorites star column
	 */
	public void setStarColumnVisible(boolean visible) {
		preferences.putBoolean("starColumnVisible", visible);
	}

	public String getFeederData(String feederId) {
		return preferences.get("feederData." + feederId, null);
	}

	public void setFeederData(String feederId, String data) {
		preferences.put("feederData." + feederId, data);
	}
}
