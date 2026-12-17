package net.azib.ipscan.gui.fx;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.skin.TableColumnHeader;
import javafx.scene.control.skin.TableHeaderRow;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.shape.Circle;
import javafx.util.Duration;
import net.azib.ipscan.config.*;
import net.azib.ipscan.core.ScanningResult;
import net.azib.ipscan.core.ScanningResult.ResultType;
import net.azib.ipscan.core.ScanningResultList;
import net.azib.ipscan.core.state.ScanningState;
import net.azib.ipscan.core.state.StateMachine;
import net.azib.ipscan.core.state.StateMachine.Transition;
import net.azib.ipscan.core.state.StateTransitionListener;
import net.azib.ipscan.core.ScanningSubject;
import net.azib.ipscan.fetchers.*;

import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JavaFX TableView for scanning results.
 */
public class FXResultTable implements StateTransitionListener {

    private final TableView<ScanningResult> tableView;
    /** the full result list, always kept 1:1 with the model (same order and indices) */
    private final ObservableList<ScanningResult> items = FXCollections.observableArrayList();
    /** the view shown in the table: the full list narrowed by the live filter text */
    private final FilteredList<ScanningResult> filteredItems = new FilteredList<>(items, r -> true);
    private String filterText = "";
    private final ScanningResultList scanningResults;
    private final GUIConfig guiConfig;
    private final FetcherRegistry fetcherRegistry;
    private final StateMachine stateMachine;
    private final DefaultOpenerConfig defaultOpenerConfig;
    private final CommentsConfig commentsConfig;
    private final StarredConfig starredConfig;

    private static final String STAR_ON = "★";
    private static final String STAR_OFF = "☆";
    /** pseudo fetcher id of the favorites star column, used in the persisted column order */
    private static final String STAR_COLUMN_ID = "favorites";

    private List<Fetcher> currentFetchers = new ArrayList<>();
    private Runnable triggerRescan;
    private boolean initialAutoFitPending = true;
    /** the column the column visibility menu was opened on, highlighted in that menu */
    private TableColumnBase<?, ?> columnMenuColumn;
    /** repaints the visible cells from the model a few times per second */
    private final Timeline liveUpdater = new Timeline(
        new KeyFrame(Duration.millis(250), event -> refreshVisibleCells()));
    private final java.util.Set<javafx.scene.control.skin.TableColumnHeader> handledHeaders =
        java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    public FXResultTable(
        GUIConfig guiConfig,
        FetcherRegistry fetcherRegistry,
        ScanningResultList scanningResultList,
        StateMachine stateMachine,
        DefaultOpenerConfig defaultOpenerConfig,
        CommentsConfig commentsConfig,
        StarredConfig starredConfig
    ) {
        this.guiConfig = guiConfig;
        this.fetcherRegistry = fetcherRegistry;
        this.scanningResults = scanningResultList;
        this.stateMachine = stateMachine;
        this.defaultOpenerConfig = defaultOpenerConfig;
        this.commentsConfig = commentsConfig;
        this.starredConfig = starredConfig;

        tableView = new TableView<>();
        tableView.setItems(filteredItems);
        tableView.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
        tableView.setTableMenuButtonVisible(false);

        // header nodes only exist once the skin is installed, so (re)attach the auto-fit
        // handler the first time the table is laid out
        tableView.skinProperty().addListener((obs, old, skin) -> {
            if (skin != null) {
                installAutoFitHandler();
                installHeaderTooltips();
            }
        });

        tableView.getColumns().addListener((ListChangeListener) change -> {
            // JavaFX keeps getColumns() in the visual order, so a user drag that reorders
            // columns fires this listener -> persist the new order (matches SWT saveColumnOrder).
            Platform.runLater(this::saveColumnOrder);
        });
        tableView.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        liveUpdater.setCycleCount(Animation.INDEFINITE);
        liveUpdater.play();
        tableView.getStyleClass().add("table-view");
        tableView.setPlaceholder(new Label(""));

        tableView.sortPolicyProperty().set(t -> {
            var sortOrder = t.getSortOrder();
            if (sortOrder.isEmpty()) return true;
            var col = (TableColumn<ScanningResult, String>) sortOrder.get(0);
            if (isStarColumn(col)) {
                // ascending puts the starred rows first (★ sorts before ☆), ties broken by IP
                boolean ascending = col.getSortType() != TableColumn.SortType.DESCENDING;
                var byStar = Comparator.comparing((ScanningResult r) -> starredConfig.isStarred(r))
                    .thenComparing(r -> String.valueOf(r.getValues().get(0)));
                scanningResults.sort(ascending ? byStar.reversed() : byStar);
                // re-align the view with the model so indices used by goto/find/export/delete match
                syncItems();
                return true;
            }
            var fetcher = (Fetcher) col.getUserData();
            if (fetcher != null) {
                var modelIndex = scanningResults.getFetcherIndex(fetcher.getId());
                if (modelIndex >= 0) {
                    boolean ascending = col.getSortType() != TableColumn.SortType.DESCENDING;
                    scanningResults.sort(modelIndex, ascending);
                    // re-align the view with the model so indices used by goto/find/export/delete match
                    syncItems();
                }
            }
            return true;
        });

        var contextMenu = new ContextMenu();

        var detailsItem = new MenuItem(Labels.getLabel("menu.commands.details").replace("&", ""));
        detailsItem.setOnAction(e -> showDetails());
        contextMenu.getItems().add(detailsItem);

        contextMenu.getItems().add(new SeparatorMenuItem());

        var rescanItem = new MenuItem(Labels.getLabel("menu.commands.rescan").replace("&", ""));
        rescanItem.setOnAction(e -> { if (triggerRescan != null) triggerRescan.run(); });
        contextMenu.getItems().add(rescanItem);

        var deleteItem = new MenuItem(Labels.getLabel("menu.commands.delete").replace("&", ""));
        deleteItem.setOnAction(e -> deleteSelected());
        contextMenu.getItems().add(deleteItem);

        contextMenu.getItems().add(new SeparatorMenuItem());

        var copyItem = new MenuItem(Labels.getLabel("menu.commands.copy").replace("&", ""));
        copyItem.setOnAction(e -> copyIP());
        contextMenu.getItems().add(copyItem);

        var copyDetailsItem = new MenuItem(Labels.getLabel("menu.commands.copyDetails").replace("&", ""));
        copyDetailsItem.setOnAction(e -> copyDetails());
        contextMenu.getItems().add(copyDetailsItem);

        contextMenu.getItems().add(new SeparatorMenuItem());

        // a Menu does not fire an action, so the opener lists are (re)built when the
        // context menu itself is about to open, before the submenus are populated
        var openersItem = new Menu(Labels.getLabel("menu.commands.show").replace("&", ""));
        contextMenu.getItems().add(openersItem);

        var setOpenerItem = new Menu(Labels.getLabel("menu.commands.setOpener").replace("&", ""));
        contextMenu.getItems().add(setOpenerItem);

        var openByItem = new MenuItem(Labels.getLabel("menu.commands.openBy").replace("&", ""));
        openByItem.setOnAction(e -> openByDefaultOpener());
        contextMenu.getItems().add(openByItem);

        contextMenu.getItems().add(new SeparatorMenuItem());

        var editOpenersItem = new MenuItem(Labels.getLabel("menu.commands.open.edit").replace("&", ""));
        editOpenersItem.setOnAction(e -> editOpeners());
        contextMenu.getItems().add(editOpenersItem);

        contextMenu.setOnShowing(e -> {
            var hasSelection = tableView.getSelectionModel().getSelectedItem() != null;
            rebuildOpenersMenu(openersItem);
            rebuildSetOpenerMenu(setOpenerItem);
            detailsItem.setDisable(!hasSelection);
            rescanItem.setDisable(!hasSelection || !stateMachine.inState(ScanningState.IDLE));
            deleteItem.setDisable(!hasSelection || !stateMachine.inState(ScanningState.IDLE));
            copyItem.setDisable(!hasSelection);
            copyDetailsItem.setDisable(!hasSelection);
            openersItem.setDisable(!hasSelection);
            setOpenerItem.setDisable(!hasSelection);
            openByItem.setDisable(!hasSelection);
            var defName = getDefaultOpenerName();
            openByItem.setText((defName != null ? Labels.getLabel("menu.commands.openBy").replace("&", "") + " " + defName : Labels.getLabel("menu.commands.openBy").replace("&", "")));
        });

        tableView.setContextMenu(contextMenu);

        // Right-click anywhere on the column header area shows the column visibility (toggle)
        // menu, while right-clicks on the rows keep the regular row context menu above.
        // Note: JavaFX cannot show a ContextMenu that has no items (onShowing won't even fire),
        // so the menu must be pre-populated here and only refreshed in onShowing.
        var columnVisibilityMenu = new ContextMenu();
        rebuildColumnVisibilityMenu(columnVisibilityMenu);
        columnVisibilityMenu.setOnShowing(e -> rebuildColumnVisibilityMenu(columnVisibilityMenu));
        tableView.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, e -> {
            if (e.isConsumed()) return;
            if (!(e.getTarget() instanceof Node target)) return;
            // walk up from the deepest node under the cursor; if the click happened
            // inside the table header, show the column visibility menu
            TableColumnHeader clickedHeader = null;
            for (var n = target; n != null; n = n.getParent()) {
                if (n instanceof TableColumnHeader header) clickedHeader = header;
                if (n.getStyleClass().contains("column-header-background")) {
                    // remember the column the menu is opened on, so it can be highlighted
                    columnMenuColumn = clickedHeader != null ? clickedHeader.getTableColumn() : null;
                    columnVisibilityMenu.show(tableView, e.getScreenX(), e.getScreenY());
                    e.consume();
                    return;
                }
            }
        });

        tableView.setRowFactory(tv -> {
            var row = new TableRow<ScanningResult>();
            // the highlight is kept in a style class instead of the :hover pseudo class:
            // item updates during a scan re-evaluate the pseudo classes of the row,
            // which made the row under the cursor blink
            row.hoverProperty().addListener((obs, wasHovered, hovered) -> {
                if (hovered) {
                    if (!row.getStyleClass().contains("row-hovered")) row.getStyleClass().add("row-hovered");
                }
                else {
                    row.getStyleClass().remove("row-hovered");
                }
            });
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    var r = row.getItem();
                    var col = getClickedColumn(e.getX());
                    if (col != null) {
                        var fetcher = (Fetcher) col.getUserData();
                        if (fetcher == null) return; // auto-fit button column
                        // double-click on comment/opener columns is handled by inline editor / opener menu
                        if (CommentFetcher.ID.equals(fetcher.getId()) ||
                            OpenerColumnFetcher.ID.equals(fetcher.getId()) ||
                            OpenerLaunchFetcher.ID.equals(fetcher.getId())) return;
                    }
                    showDetails();
                }
            });
            return row;
        });

        tableView.setOnKeyPressed(e -> {
            if (e.isShortcutDown()) {
                switch (e.getCode()) {
                    case C -> {
                        copyIP();
                        e.consume();
                    }
                    case R -> {
                        if (triggerRescan != null && stateMachine.inState(ScanningState.IDLE)) triggerRescan.run();
                        e.consume();
                    }
                    case DIGIT1, NUMPAD1 -> { launchOpenerByIndex(0); e.consume(); }
                    case DIGIT2, NUMPAD2 -> { launchOpenerByIndex(1); e.consume(); }
                    case DIGIT3, NUMPAD3 -> { launchOpenerByIndex(2); e.consume(); }
                    case DIGIT4, NUMPAD4 -> { launchOpenerByIndex(3); e.consume(); }
                    case DIGIT5, NUMPAD5 -> { launchOpenerByIndex(4); e.consume(); }
                    case DIGIT6, NUMPAD6 -> { launchOpenerByIndex(5); e.consume(); }
                    case DIGIT7, NUMPAD7 -> { launchOpenerByIndex(6); e.consume(); }
                    case DIGIT8, NUMPAD8 -> { launchOpenerByIndex(7); e.consume(); }
                    case DIGIT9, NUMPAD9 -> { launchOpenerByIndex(8); e.consume(); }
                    default -> { }
                }
            } else if (e.getCode() == KeyCode.DELETE) {
                deleteSelected();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER) {
                showDetails();
                e.consume();
            }
        });

        stateMachine.addTransitionListener(this);
    }

    private void launchOpenerByIndex(int index) {
        var config = Config.getConfig().forOpeners();
        var it = config.iterator();
        var count = 0;
        while (it.hasNext()) {
            var name = it.next();
            if (name.startsWith("opener.")) continue;
            if (count == index) {
                var opener = config.getOpener(name);
                if (opener == null || opener.execString == null) return;
                var r = tableView.getSelectionModel().getSelectedItem();
                if (r == null) return;
                launchOpener(r, opener, name);
                return;
            }
            count++;
        }
    }

    private TableColumn<ScanningResult, String> getClickedColumn(double x) {
        for (var col : tableView.getColumns()) {
            if (x <= col.getWidth()) return (TableColumn<ScanningResult, String>) col;
            x -= col.getWidth();
        }
        return null;
    }

    private void copyIP() {
        var r = tableView.getSelectionModel().getSelectedItem();
        if (r == null) return;
        var val = r.getValues().isEmpty() ? "" : String.valueOf(r.getValues().get(0));
        var content = new ClipboardContent();
        content.putString(val);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private void copyDetails() {
        var r = tableView.getSelectionModel().getSelectedItem();
        if (r == null) return;
        var content = new ClipboardContent();
        content.putString(r.toString());
        Clipboard.getSystemClipboard().setContent(content);
    }

    private void deleteSelected() {
        if (!stateMachine.inState(ScanningState.IDLE)) return;
        var sel = tableView.getSelectionModel().getSelectedItems();
        if (sel.isEmpty()) return;
        // the table may show a filtered view, so map the selected rows to their
        // indices in the full items list, which match the model indices
        var indices = sel.stream()
            .mapToInt(r -> items.indexOf(r))
            .filter(i -> i >= 0)
            .sorted()
            .toArray();
        if (indices.length == 0) return;
        scanningResults.remove(indices);
        syncItems();
    }

    private void showDetails() {
        var r = tableView.getSelectionModel().getSelectedItem();
        if (r == null) return;
        var stage = tableView.getScene() != null ? (javafx.stage.Stage) tableView.getScene().getWindow() : null;
        new FXDetailsDialog(guiConfig, commentsConfig, scanningResults, this, r).open(stage);
    }

    private void rebuildOpenersMenu(Menu menu) {
        menu.getItems().clear();
        var config = Config.getConfig().forOpeners();
        var it = config.iterator();
        while (it.hasNext()) {
            var name = it.next();
            if (name.startsWith("opener.")) continue;
            var opener = config.getOpener(name);
            if (opener == null) continue;
            var item = new MenuItem(name.replace("&", ""));
            item.setOnAction(e -> launchOpenerForSelected(name));
            menu.getItems().add(item);
        }
    }

    private void rebuildSetOpenerMenu(Menu menu) {
        menu.getItems().clear();
        var config = Config.getConfig().forOpeners();
        var defName = getDefaultOpenerName();
        var it = config.iterator();
        while (it.hasNext()) {
            var name = it.next();
            if (name.startsWith("opener.")) continue;
            var item = new CheckMenuItem(name.replace("&", ""));
            item.setSelected(name.equals(defName));
            item.setOnAction(e -> setDefaultOpener(name));
            menu.getItems().add(item);
        }
    }

    private String getDefaultOpenerName() {
        var r = tableView.getSelectionModel().getSelectedItem();
        if (r == null) return null;
        return defaultOpenerConfig.getOrDefault(r.getAddress().getHostAddress());
    }

    private void setDefaultOpener(String openerName) {
        var sel = tableView.getSelectionModel().getSelectedItems();
        if (sel.isEmpty()) return;
        var selected = new ArrayList<>(sel);
        var openersConfig = Config.getConfig().forOpeners();
        for (var r : selected) {
            defaultOpenerConfig.set(r.getAddress().getHostAddress(), openerName);
            var openerIdx = scanningResults.getFetcherIndex(OpenerColumnFetcher.ID);
            if (openerIdx >= 0) r.setValue(openerIdx, openerName);
        }
        Platform.runLater(() -> {
            for (var r : selected) refreshResult(r);
        });
    }

    private void openByDefaultOpener() {
        var sel = tableView.getSelectionModel().getSelectedItems();
        if (sel.isEmpty()) return;
        var openersConfig = Config.getConfig().forOpeners();
        for (var r : new ArrayList<>(sel)) {
            var name = defaultOpenerConfig.getOrDefault(r.getAddress().getHostAddress());
            if (name == null) continue;
            var opener = openersConfig.getOpener(name);
            if (opener == null || opener.execString == null) continue;
            launchOpener(r, opener, name);
        }
    }

    private void launchOpenerForSelected(String name) {
        var sel = tableView.getSelectionModel().getSelectedItems();
        if (sel.isEmpty()) return;
        var config = Config.getConfig().forOpeners();
        var opener = config.getOpener(name);
        if (opener == null || opener.execString == null) return;
        for (var r : new ArrayList<>(sel)) {
            launchOpener(r, opener, name);
        }
    }

    private void launchOpener(ScanningResult result, OpenersConfig.Opener opener, String name) {
        var isURL = opener.execString.startsWith("http:") || opener.execString.startsWith("https:") ||
                opener.execString.startsWith("ftp:") || opener.execString.startsWith("mailto:") ||
                opener.execString.startsWith("\\\\");
        var cmd = prepareOpenerString(result, opener.execString, !isURL, opener.inTerminal);
        if (cmd == null) return;
        try {
            if (isURL) {
                java.awt.Desktop.getDesktop().browse(new URI(cmd.replace(" ", "%20")));
            } else if (opener.inTerminal) {
                if (net.azib.ipscan.config.Platform.WINDOWS) {
                    launchInTerminalWindows(cmd, opener.workingDir);
                } else if (net.azib.ipscan.config.Platform.LINUX) {
                    var shell = System.getenv("SHELL");
                    if (shell == null) shell = "sh";
                    new ProcessBuilder("x-terminal-emulator", "-e", shell, "-xc", cmd + ";" + shell).start();
                } else {
                    new ProcessBuilder("open", "-a", "Terminal", cmd).start();
                }
            } else {
                if (net.azib.ipscan.config.Platform.LINUX) {
                    new ProcessBuilder("sh", "-c", cmd).directory(opener.workingDir).start();
                } else {
                    new ProcessBuilder(splitCommand(cmd)).directory(opener.workingDir).start();
                }
            }
        } catch (Exception ex) {
            var alert = new Alert(Alert.AlertType.WARNING);
            alert.setTitle(name);
            alert.setHeaderText(null);
            alert.setContentText(Labels.getLabel("exception.UserErrorException.opener.failed") + cmd);
            alert.show();
        }
    }

    /**
     * Launches the command in a Windows terminal through a temporary .cmd file,
     * so that no command line parsing happens on the substituted values.
     */
    private static void launchInTerminalWindows(String execString, java.io.File workingDir) throws java.io.IOException {
        var batFile = java.io.File.createTempFile("launch", ".cmd");
        batFile.deleteOnExit();
        try (var writer = new java.io.FileWriter(batFile)) {
            writer.write("@rem This is a temporary file generated by Angry IP Scanner\n" +
                         "@start cmd /k " + execString);
        }
        new ProcessBuilder("cmd", "/c", batFile.getAbsolutePath()).directory(workingDir).start();
    }

    private String prepareOpenerString(ScanningResult result, String openerString) {
        return prepareOpenerString(result, openerString, false, false);
    }

    private String prepareOpenerString(ScanningResult result, String openerString, boolean sanitize, boolean inTerminal) {
        var pattern = java.util.regex.Pattern.compile("\\$\\{(.+?)\\}");
        var matcher = pattern.matcher(openerString);
        var sb = new StringBuilder(64);
        while (matcher.find()) {
            var fetcherId = matcher.group(1);
            var value = getScannedValue(result, fetcherId);
            if (sanitize) {
                value = net.azib.ipscan.config.Platform.WINDOWS ?
                        sanitizeForWindowsCmd(value) : sanitizeForShell(value);
            }
            matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(value));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /**
     * Sanitizes a value for safe inclusion in a POSIX shell command string.
     * Wraps the value in single quotes, escaping embedded single quotes.
     */
    static String sanitizeForShell(String value) {
        if (value.isEmpty()) return "''";
        var sb = new StringBuilder(value.length() + 2);
        sb.append('\'');
        for (var i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            if (c == '\'') {
                sb.append("'\\''");
            } else {
                sb.append(c);
            }
        }
        sb.append('\'');
        return sb.toString();
    }

    /**
     * Sanitizes a value for inclusion in a Windows batch file / cmd command line.
     * cmd.exe does not treat single quotes as quoting, so wrap the value in
     * double quotes and neutralize characters that are special even inside them.
     */
    static String sanitizeForWindowsCmd(String value) {
        if (value.isEmpty()) return "\"\"";
        var sb = new StringBuilder(value.length() + 2);
        sb.append('"');
        for (var i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            if (c == '%')
                sb.append("%%");
            else if (c != '"' && c != '!' && c != '^' && c != '\r' && c != '\n')
                sb.append(c);
        }
        sb.append('"');
        return sb.toString();
    }

    private String getScannedValue(ScanningResult result, String fetcherId) {
        var fetcherIndex = scanningResults.getFetcherIndex(fetcherId);
        if (fetcherIndex >= 0 && fetcherIndex < result.getValues().size()) {
            var value = result.getValues().get(fetcherIndex);
            if (value != null && !value.toString().isEmpty() && !value.toString().startsWith("[n/")) {
                return value.toString();
            }
        }
        return result.getAddress().getHostAddress();
    }

    static String[] splitCommand(String command) {
        var tokenizer = new java.util.StringTokenizer(command);
        var result = new ArrayList<String>();
        while (tokenizer.hasMoreTokens()) {
            var token = tokenizer.nextToken(" \t");
            try {
                // a token fully wrapped in matching quotes with no embedded whitespace
                // (e.g. a value substituted by an opener, such as 'x' or "x") - unwrap directly
                if (token.length() > 1 && ((token.startsWith("\"") && token.endsWith("\"")) || (token.startsWith("'") && token.endsWith("'")))) {
                    token = token.substring(1, token.length() - 1);
                }
                else if (token.startsWith("\"")) {
                    token = token.substring(1) + tokenizer.nextToken("\"");
                    tokenizer.nextToken(" \t");
                }
                else if (token.startsWith("'")) {
                    token = token.substring(1) + tokenizer.nextToken("'");
                    tokenizer.nextToken(" \t");
                }
            } catch (java.util.NoSuchElementException e) {
                // end of command reached
            }
            result.add(token);
        }
        return result.toArray(new String[0]);
    }

    private void editOpeners() {
        var stage = tableView.getScene() != null ? (javafx.stage.Stage) tableView.getScene().getWindow() : null;
        if (stage == null) return;
        new FXOpenersDialog(stage).show();
    }

    public void setTriggerRescan(Runnable triggerRescan) {
        this.triggerRescan = triggerRescan;
    }

    /**
     * Sets the live filter text and re-filters the displayed rows immediately.
     * Matching is case-insensitive and checks every field of the result (IP,
     * MAC and all fetcher values). Only the table's view is filtered: the model
     * and the full items list stay complete, so clearing the text brings the
     * hidden rows back.
     */
    public void setFilterText(String text) {
        filterText = text == null ? "" : text.trim().toLowerCase();
        filteredItems.setPredicate(this::matchesFilter);
    }

    private boolean matchesFilter(ScanningResult r) {
        if (filterText.isEmpty()) return true;
        if (r.getAddress().getHostAddress().toLowerCase().contains(filterText)) return true;
        if (r.getMac() != null && r.getMac().toLowerCase().contains(filterText)) return true;
        for (var value : r.getValues()) {
            if (value != null && value.toString().toLowerCase().contains(filterText)) return true;
        }
        return false;
    }

    /**
     * @return the index of the result in the full items list, which matches the
     * model index (the table may show a filtered view with different indices)
     */
    public int getModelIndex(ScanningResult result) {
        return items.indexOf(result);
    }

    /**
     * Repaints the row of the given result. Looks the row up by identity, so it
     * stays correct while a filter is active.
     */
    public void refreshResult(ScanningResult result) {
        var idx = items.indexOf(result);
        if (idx >= 0) {
            items.set(idx, result);
        }
    }

    public void rebuildColumns() {
        Platform.runLater(() -> {
            var oldFetchers = new ArrayList<>(currentFetchers);
            tableView.getColumns().clear();
            currentFetchers = new ArrayList<>(fetcherRegistry.getSelectedFetchers());
            // sync model if registry changed via other paths (e.g. preferences) – toggleFetcher already synced, this is idempotent
            if (!scanningResults.getFetchers().equals(currentFetchers)) {
                scanningResults.syncFetchers(currentFetchers);
            }
            // populate newly enabled columns for existing rows (e.g. Comments) – mirrors SWT populateNewFetcher
            var addedFetchers = currentFetchers.stream().filter(f -> !oldFetchers.contains(f)).toList();
            for (var added : addedFetchers) {
                if (stateMachine.inState(ScanningState.IDLE) && scanningResults.getItemCount() > 0) {
                    populateNewFetcher(added);
                }
            }

            var ordered = new ArrayList<>(currentFetchers);
            var savedOrder = guiConfig.getColumnOrder();
            if (savedOrder != null) {
                ordered.clear();
                for (var id : savedOrder) {
                    for (var f : currentFetchers) {
                        if (f.getId().equals(id)) {
                            ordered.add(f);
                            break;
                        }
                    }
                }
                for (var f : currentFetchers) {
                    if (!ordered.contains(f)) ordered.add(f);
                }
            }

            var ipFetcher = currentFetchers.stream()
                .filter(f -> IPFetcher.ID.equals(f.getId()))
                .findFirst().orElse(null);
            if (ipFetcher != null) {
                ordered.remove(ipFetcher);
                ordered.add(0, ipFetcher);
            }

            // fixed leading utility column whose header button auto-sizes all columns
            tableView.getColumns().add(createAutoFitButtonColumn());

            // The favorites star column is a first-class column: reorderable and sortable.
            // Its position is persisted in the column order under STAR_COLUMN_ID. The auto-fit
            // button column is never saved, so the saved index of the star equals the number of
            // fetcher columns preceding it. Default: second column, right after the auto-fit
            // button and before the IP column.
            var starPos = 0;
            if (savedOrder != null) {
                for (var i = 0; i < savedOrder.length; i++) {
                    if (STAR_COLUMN_ID.equals(savedOrder[i])) {
                        starPos = i;
                        break;
                    }
                }
            }
            starPos = Math.max(0, Math.min(starPos, ordered.size()));

            for (var i = 0; i <= ordered.size(); i++) {
                if (i == starPos && guiConfig.isStarColumnVisible()) {
                    tableView.getColumns().add(createStarColumn());
                }
                if (i < ordered.size()) {
                    tableView.getColumns().add(createColumn(ordered.get(i)));
                }
            }
            // derived column, not bound to a fetcher: it combines hostname, ports and vendor.
            // placed after the hostname, so it stays visible without scrolling
            if (guiConfig.isTypeColumnVisible()) {
                var typeColumn = createTypeColumn();
                var hostnameIndex = -1;
                for (var i = 0; i < tableView.getColumns().size(); i++) {
                    if (tableView.getColumns().get(i).getUserData() instanceof Fetcher fetcher
                        && HostnameFetcher.ID.equals(fetcher.getId())) {
                        hostnameIndex = i;
                        break;
                    }
                }
                if (hostnameIndex >= 0) tableView.getColumns().add(hostnameIndex + 1, typeColumn);
                else tableView.getColumns().add(typeColumn);
            }

            syncItems();
            installAutoFitHandler();
            installHeaderTooltips();

            // on the first start auto-size all columns to fit their content
            if (initialAutoFitPending) {
                initialAutoFitPending = false;
                Platform.runLater(this::autoFitColumns);
            }
        });
    }

    /**
     * Column showing the guessed kind of the device (router, IoT, Windows, ...).
     * It is derived from values of other fetchers, therefore it is not a fetcher itself.
     */
    private TableColumn<ScanningResult, String> createTypeColumn() {
        var col = new TableColumn<ScanningResult, String>(Labels.getLabel("column.type"));
        col.setMinWidth(90);
        col.setPrefWidth(130);
        col.setMaxWidth(240);
        col.setSortable(true);
        col.setUserData(null);
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(classify(cd.getValue())));
        col.setComparator(String::compareTo);
        col.setCellFactory(c -> new TypeCell());
        return col;
    }

    private String classify(ScanningResult result) {
        if (result == null || !result.isReady()) return "";
        return DeviceTypes.classify(
            result.getAddress().getHostAddress(),
            valueOf(result, HostnameFetcher.ID),
            valueOf(result, PortsFetcher.ID),
            valueOf(result, MACVendorFetcher.ID));
    }

    private String valueOf(ScanningResult result, String fetcherId) {
        var idx = scanningResults.getFetcherIndex(fetcherId);
        if (idx < 0 || idx >= result.getValues().size()) return "";
        var value = result.getValues().get(idx);
        return value == null ? "" : value.toString();
    }

    static class TypeCell extends ResultCell {
        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            getStyleClass().removeAll("type-cell", "type-router", "type-homeassistant", "type-printer", "type-camera",
                "type-nas", "type-windows", "type-mobile", "type-iot", "type-linux", "type-unknown");
            if (empty || item == null || item.isEmpty()) {
                setText(null);
                return;
            }
            setText(item);
            getStyleClass().add("type-cell");
            getStyleClass().add(DeviceTypes.styleClass(item));
        }
    }

    /**
     * @return true if the column is the favorites star column. Identified by its style
     * class, because its userData is null, just like the auto-fit button column's.
     */
    private static boolean isStarColumn(TableColumnBase<?, ?> col) {
        return col.getStyleClass().contains("star-column");
    }

    /**
     * Column showing a clickable star icon on every row: pale gray outline star
     * when the host is not a favorite, filled glowing star when it is. The state
     * is persisted in StarredConfig (keyed by MAC/IP), so it is restored
     * automatically on rescan and restart.
     *
     * A first-class column like the fetcher columns: reorderable (its position is
     * saved in the column order under {@link #STAR_COLUMN_ID}) and sortable
     * (clicking the header groups the favorites). It has no fetcher and an empty
     * header text, so it stays out of the column visibility menu and is always
     * visible. Fixed width, like the auto-fit button column.
     */
    private TableColumn<ScanningResult, String> createStarColumn() {
        var col = new TableColumn<ScanningResult, String>();
        col.getStyleClass().add("star-column");
        col.setMinWidth(40);
        col.setPrefWidth(40);
        col.setMaxWidth(40);
        col.setResizable(false);
        col.setReorderable(true);
        col.setSortable(true);
        col.setUserData(null);

        var headerStar = new Label(STAR_ON);
        headerStar.setMaxWidth(38);
        headerStar.setMouseTransparent(true); // let clicks reach the header, so sorting works
        col.setGraphic(headerStar);

        col.setCellValueFactory(cd -> {
            var result = cd.getValue();
            if (result == null) return new ReadOnlyObjectWrapper<>("");
            return new ReadOnlyObjectWrapper<>(starredConfig.isStarred(result) ? STAR_ON : STAR_OFF);
        });

        col.setCellFactory(c -> new StarCell());
        return col;
    }

    private TableColumn<ScanningResult, String> createAutoFitButtonColumn() {
        var col = new TableColumn<ScanningResult, String>();
        col.getStyleClass().add("autofit-button");
        col.setMinWidth(46);
        col.setPrefWidth(46);
        col.setMaxWidth(46);
        col.setResizable(false);
        col.setReorderable(false);
        col.setSortable(false);
        col.setUserData(null);

        // use a Label (not a Button), so the click is not swallowed by the header's own
        // press/reorder handling and always reaches our handler
        var label = new Label("<->");
        label.setMaxWidth(44);
        label.setOnMouseClicked(e -> autoFitColumns());
        col.setGraphic(label);

        col.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(null);
                setGraphic(null);
            }
        });
        return col;
    }

    private void saveColumnOrder() {
        try {
            var ids = new ArrayList<>(tableView.getColumns().stream()
                .map(col -> {
                    if (col.getUserData() instanceof Fetcher fetcher) return fetcher.getId();
                    if (isStarColumn(col)) return STAR_COLUMN_ID;
                    return null; // the auto-fit button column is never saved
                })
                .filter(Objects::nonNull)
                .toList());

            // a hidden star column is absent from the table, so keep its last known
            // position from the previous saved order: showing it again must not lose
            // the position the user dragged it to
            if (!guiConfig.isStarColumnVisible()) {
                var previous = guiConfig.getColumnOrder();
                if (previous != null) {
                    var oldIndex = Arrays.asList(previous).indexOf(STAR_COLUMN_ID);
                    if (oldIndex >= 0) {
                        ids.add(Math.min(oldIndex, ids.size()), STAR_COLUMN_ID);
                    }
                }
            }

            guiConfig.setColumnOrder(ids.toArray(new String[0]));
        }
        catch (Exception e) {
            // never let persistence break the UI thread
        }
    }

    /**
     * Attach a double-click handler to every column header so that double-clicking the
     * column separator auto-sizes all columns to fit their content.
     */
    private void installAutoFitHandler() {
        Platform.runLater(() -> {
            try {
                for (var node : tableView.lookupAll(".column-header")) {
                    if (!(node instanceof TableColumnHeader header)) continue;
                    if (!handledHeaders.add(header)) continue;
                    header.addEventHandler(MouseEvent.MOUSE_CLICKED, e -> {
                        // double-click near the right edge of a header = the column separator
                        if (e.getClickCount() == 2 && e.getX() >= header.getWidth() - 10) {
                            autoFitColumns();
                            e.consume();
                        }
                    });
                }
            }
            catch (Exception ignored) {}
        });
    }

    /**
     * Install hover tooltips on every column header showing fetcher.getInfo().
     * Mirrors SWT ResultTable.HeaderTooltipPoller (delay 2000ms, width-capped wrapping).
     */
    private void installHeaderTooltips() {
        Runnable installer = () -> {
            try {
                var headers = tableView.lookupAll(".column-header");
                if (headers.isEmpty()) {
                    // skin not yet laid out – retry shortly
                    var pause = new javafx.animation.PauseTransition(Duration.millis(500));
                    pause.setOnFinished(e -> installHeaderTooltips());
                    pause.play();
                    return;
                }
                for (var node : headers) {
                    if (!(node instanceof TableColumnHeader header)) continue;
                    var col = header.getTableColumn();
                    if (col == null) continue;
                    var data = col.getUserData();
                    if (!(data instanceof Fetcher fetcher)) {
                        // autofit button column has no fetcher -> remove any old tooltip
                        Tooltip.install(header, null);
                        var labelNode = header.lookup(".label");
                        if (labelNode != null) Tooltip.install(labelNode, null);
                        continue;
                    }
                    var info = fetcher.getInfo();
                    if (info == null || info.isEmpty()) {
                        Tooltip.install(header, null);
                        var labelNode = header.lookup(".label");
                        if (labelNode != null) Tooltip.install(labelNode, null);
                        continue;
                    }
                    var tip = new Tooltip(info);
                    tip.setWrapText(true);
                    tip.setMaxWidth(360);
                    tip.setPrefWidth(360);
                    tip.setShowDelay(Duration.millis(2000));
                    tip.setShowDuration(Duration.seconds(10));
                    tip.setHideDelay(Duration.millis(200));
                    // install on both header and its inner label so hover anywhere triggers it
                    Tooltip.install(header, tip);
                    var labelNode = header.lookup(".label");
                    if (labelNode != null) Tooltip.install(labelNode, tip);
                }
            } catch (Exception ignored) {}
        };
        Platform.runLater(installer);
        // second attempt after layout pass – covers case where skin was just created
        var pause = new javafx.animation.PauseTransition(Duration.millis(600));
        pause.setOnFinished(e -> Platform.runLater(installer));
        pause.play();
    }

    private void autoFitColumns() {
        // use the exact algorithm JavaFX applies when the user double-clicks a column
        // separator: it measures real rendered cells (actual font, padding, graphics),
        // which our hand-rolled text measurement could never match reliably.
        try {
            for (var node : tableView.lookupAll(".column-header")) {
                if (!(node instanceof TableColumnHeader header)) continue;
                if (header.getTableColumn() == null || !header.getTableColumn().isResizable()) continue;
                try {
                    var method = TableColumnHeader.class.getDeclaredMethod("resizeColumnToFitContent", int.class);
                    method.setAccessible(true);
                    method.invoke(header, 30);
                }
                catch (ReflectiveOperationException e) {
                    // fall back to the previous manual measurement if the skin internals change
                    autoFitColumnManually((TableColumn<ScanningResult, String>) header.getTableColumn());
                }
            }
        }
        catch (Exception ignored) {}
    }

    private void autoFitColumnManually(TableColumn<ScanningResult, String> col) {
        var fetcher = (Fetcher) col.getUserData();
        if (fetcher == null) return;
        double max = col.getText().length() * 8;
        var idx = scanningResults.getFetcherIndex(fetcher.getId());
        for (var result : items) {
            if (result == null || idx < 0 || idx >= result.getValues().size()) continue;
            var val = result.getValues().get(idx);
            if (val == null) continue;
            var s = val.toString();
            if (s.startsWith("[n/") || s.isEmpty()) continue;
            var tokens = s.split(",");
            double w = 0;
            for (var token : tokens) {
                if (!token.trim().isEmpty()) w += token.trim().length() * 8 + 10;
            }
            if (tokens.length > 1) w += (tokens.length - 1) * 3;
            max = Math.max(max, w + 30);
        }
        col.setPrefWidth(Math.min(Math.max(max, col.getMinWidth()), col.getMaxWidth()));
    }

    private TableColumn<ScanningResult, String> createColumn(Fetcher fetcher) {
        var col = new TableColumn<ScanningResult, String>(fetcher.getFullName());
        var width = guiConfig.getColumnWidth(fetcher);
        if (width > 0) col.setPrefWidth(width);
        col.setMinWidth(50); // columns must not be squeezable down to nothing
        col.setUserData(fetcher);
        col.setSortable(true);

        col.setComparator(getComparatorFor(fetcher));

        if (fetcher.getId().equals(IPFetcher.ID)) {
            col.setPrefWidth(180);
            col.setMaxWidth(300);
            col.setCellFactory(c -> new IPCell());
        } else if (fetcher.getId().equals(HostnameFetcher.ID)) {
            col.setPrefWidth(200);
            col.setMaxWidth(400);
            col.setCellFactory(c -> new DefaultCell());
        } else if (fetcher.getId().contains("ping") || fetcher.getId().contains("Ping") || fetcher instanceof PingFetcher) {
            col.setPrefWidth(90);
            col.setMaxWidth(130);
            col.setCellFactory(c -> new PingCell());
        } else if (fetcher.getId().equals(OpenerLaunchFetcher.ID) || fetcher.getId().equals(OpenerColumnFetcher.ID)) {
            col.setPrefWidth(130);
            col.setMaxWidth(400);
            col.setCellFactory(c -> new OpenerCell());
        } else if (fetcher.getId().equals(LastSeenFetcher.ID)) {
            col.setPrefWidth(120);
            col.setMaxWidth(240);
            col.setCellFactory(c -> new DefaultCell());
        } else if (fetcher.getId().equals("fetcher.comment")) {
            col.setPrefWidth(140);
            col.setMaxWidth(500);
            col.setCellFactory(c -> new CommentCell());
        } else if (fetcher.getId().contains("port") || fetcher.getId().contains("Port")) {
            col.setPrefWidth(160);
            col.setMaxWidth(500);
            col.setCellFactory(c -> new PortCell());
        } else {
            col.setPrefWidth(160);
            col.setMaxWidth(500);
            col.setCellFactory(c -> new DefaultCell());
        }

        col.setCellValueFactory(cd -> {
            var result = cd.getValue();
            if (result == null) return new ReadOnlyObjectWrapper<>("");
            var idx = scanningResults.getFetcherIndex(fetcher.getId());
            if (idx >= 0 && idx < result.getValues().size()) {
                var val = result.getValues().get(idx);
                return new ReadOnlyObjectWrapper<>(val != null ? val.toString() : "");
            }
            return new ReadOnlyObjectWrapper<>("");
        });

        col.widthProperty().addListener((obs, old, val) -> {
            if (val.intValue() > 0) {
                guiConfig.setColumnWidth(fetcher, val.intValue());
            }
        });

        return col;
    }

    public void addOrUpdateResultRow(ScanningResult result) {
        Platform.runLater(() -> {
            if (scanningResults.isRegistered(result)) {
                // the cells pick the new values up from the model by themselves,
                // so no list change and no table refresh is needed here
                scanningResults.update(result);
            } else {
                var idx = items.size();
                scanningResults.registerAtIndex(idx, result);
                items.add(result);
            }
        });
    }

    private void refreshVisibleCells() {
        if (items.isEmpty()) return;
        for (var node : tableView.lookupAll(".table-cell")) {
            if (node instanceof ResultCell cell) cell.refreshFromModel();
        }
    }

    public void removeAll() {
        Platform.runLater(() -> {
            items.clear();
            scanningResults.clear();
        });
    }

    /**
     * Refreshes the displayed results according to the current display method.
     * Always recomputes the whole displayed list from the model, so it is safe to call
     * any time the display method changes. Matches the SWT StatusBar.DisplayModeChangeListener
     * behaviour: ALIVE removes DEAD hosts, PORTS removes hosts without open ports, ALL keeps everything.
     */
    public void filterByDisplayMethod() {
        Platform.runLater(() -> {
            if (guiConfig.displayMethod != GUIConfig.DisplayMethod.ALL) {
                // work on a synchronized snapshot of the model, so a concurrently running
                // scan can neither break the iteration nor shift the removal indices
                var keepAddresses = new java.util.HashSet<InetAddress>();
                for (var r : scanningResults.getResultsSnapshot()) {
                    boolean keep;
                    if (guiConfig.displayMethod == GUIConfig.DisplayMethod.ALIVE) {
                        keep = r.getType().ordinal() >= ResultType.ALIVE.ordinal();
                    } else {
                        keep = r.getType() == ResultType.WITH_PORTS;
                    }
                    if (keep) keepAddresses.add(r.getAddress());
                }
                scanningResults.removeExcept(keepAddresses);
            }
            syncItems();
        });
    }

    private java.util.Comparator<String> getComparatorFor(Fetcher fetcher) {
        var id = fetcher.getId();
        if (id.equals(IPFetcher.ID)) {
            return (a, b) -> {
                if (a.isEmpty() || b.isEmpty()) return a.compareTo(b);
                try {
                    var sa = a.split("[\\s/]");
                    var sb = b.split("[\\s/]");
                    var ipa = sa[sa.length - 1];
                    var ipb = sb[sb.length - 1];
                    var ba = java.net.InetAddress.getByName(ipa).getAddress();
                    var bb = java.net.InetAddress.getByName(ipb).getAddress();
                    long la = ((ba[0] & 0xFFL) << 24) | ((ba[1] & 0xFFL) << 16) | ((ba[2] & 0xFFL) << 8) | (ba[3] & 0xFFL);
                    long lb = ((bb[0] & 0xFFL) << 24) | ((bb[1] & 0xFFL) << 16) | ((bb[2] & 0xFFL) << 8) | (bb[3] & 0xFFL);
                    return Long.compare(la, lb);
                } catch (Exception e) { return a.compareTo(b); }
            };
        }
        if (id.contains("ping") || id.contains("Ping") || fetcher instanceof PingFetcher) {
            return (a, b) -> {
                try {
                    var ia = Integer.parseInt(a.replaceAll("[^0-9]", ""));
                    var ib = Integer.parseInt(b.replaceAll("[^0-9]", ""));
                    return Integer.compare(ia, ib);
                } catch (NumberFormatException e) {
                    return a.compareTo(b);
                }
            };
        }
        if (id.contains("port") || id.contains("Port")) {
            return (a, b) -> {
                try {
                    var ia = Integer.parseInt(a.replaceAll("[^0-9]", ""));
                    var ib = Integer.parseInt(b.replaceAll("[^0-9]", ""));
                    return Integer.compare(ia, ib);
                } catch (NumberFormatException e) {
                    return a.compareTo(b);
                }
            };
        }
        return String::compareTo;
    }

    private void syncItems() {
        // snapshot under the model lock: safe while a scan is concurrently adding results
        items.setAll(scanningResults.getResultsSnapshot());
    }

    /**
     * Rebuilds the items of the column visibility (toggle) menu, so check marks
     * always reflect the current visibility of the columns. The visible columns come
     * first, in their visual order and with the very same labels as their headers,
     * followed by the currently hidden ones. The column the menu was opened on is
     * marked with a style class, so it can be shown in bold.
     */
    private void rebuildColumnVisibilityMenu(ContextMenu menu) {
        menu.getItems().clear();
        var selected = fetcherRegistry.getSelectedFetchers();

        for (var column : tableView.getColumns()) {
            // the favorites star column has an empty header text (its header is a star
            // graphic), so it must be handled before the empty-text skip below
            if (isStarColumn(column)) {
                var starItem = new CheckMenuItem(Labels.getLabel("column.favorites"));
                starItem.setSelected(true);
                starItem.setOnAction(ev -> toggleStarColumn());
                if (column == columnMenuColumn) starItem.getStyleClass().add("column-menu-current");
                menu.getItems().add(starItem);
                continue;
            }

            var label = column.getText();
            if (label == null || label.isEmpty()) continue; // the auto-fit button column

            var item = new CheckMenuItem(label);
            if (column.getUserData() instanceof Fetcher fetcher) {
                item.setSelected(selected.contains(fetcher));
                item.setOnAction(ev -> toggleFetcher(fetcher));
                // the IP column cannot be removed, so it is only listed for completeness
                item.setDisable(IPFetcher.ID.equals(fetcher.getId()));
            }
            else {
                // the derived Type column can be hidden like any other
                item.setSelected(true);
                item.setOnAction(ev -> toggleTypeColumn());
            }
            if (column == columnMenuColumn) item.getStyleClass().add("column-menu-current");
            menu.getItems().add(item);
        }

        for (var fetcher : fetcherRegistry.getRegisteredFetchers()) {
            if (selected.contains(fetcher)) continue;
            if (IPFetcher.ID.equals(fetcher.getId())) continue;

            var item = new CheckMenuItem(fetcher.getFullName());
            item.setOnAction(ev -> toggleFetcher(fetcher));
            menu.getItems().add(item);
        }

        if (!guiConfig.isTypeColumnVisible()) {
            var item = new CheckMenuItem(Labels.getLabel("column.type"));
            item.setOnAction(ev -> toggleTypeColumn());
            menu.getItems().add(item);
        }

        if (!guiConfig.isStarColumnVisible()) {
            var item = new CheckMenuItem(Labels.getLabel("column.favorites"));
            item.setOnAction(ev -> toggleStarColumn());
            menu.getItems().add(item);
        }
    }

    private void toggleFetcher(Fetcher fetcher) {
        var selected = fetcherRegistry.getSelectedFetchers();
        var newSelection = new ArrayList<Fetcher>(selected);
        if (newSelection.contains(fetcher))
            newSelection.remove(fetcher);
        else
            newSelection.add(fetcher);

        var ids = newSelection.stream()
            .map(Fetcher::getId)
            .toArray(String[]::new);
        fetcherRegistry.updateSelectedFetchers(ids);
        scanningResults.syncFetchers(newSelection);
        rebuildColumns();
    }

    private void toggleTypeColumn() {
        guiConfig.setTypeColumnVisible(!guiConfig.isTypeColumnVisible());
        rebuildColumns();
    }

    private void toggleStarColumn() {
        guiConfig.setStarColumnVisible(!guiConfig.isStarColumnVisible());
        rebuildColumns();
    }

    /**
     * Runs the given fetcher for all already-scanned results so its newly added column
     * gets filled with real data. Runs off the UI thread (batched, like SWT version).
     */
    private void populateNewFetcher(Fetcher fetcher) {
        var fetcherId = fetcher.getId();
        int position = scanningResults.getFetcherIndex(fetcherId);
        if (position < 0) return;
        int total = scanningResults.getItemCount();
        if (total == 0) return;
        new Thread(() -> {
            try {
                try { fetcher.init(null); } catch (Exception ignored) {}
                final int batchSize = 100;
                for (int batchStart = 0; batchStart < total; batchStart += batchSize) {
                    int batchEnd = Math.min(batchStart + batchSize, total);
                    for (int i = batchStart; i < batchEnd; i++) {
                        ScanningResult result;
                        try { result = scanningResults.getResult(i); } catch (Exception e) { continue; }
                        if (result == null || !result.isReady()) continue;
                        try {
                            var subject = new ScanningSubject(result.getAddress());
                            if (result.getMac() != null) subject.setParameter(MACFetcher.ID, result.getMac());
                            Object value = fetcher.scan(subject);
                            if (position >= 0 && position < result.getValues().size())
                                result.setValue(position, value);
                        } catch (Exception ignored) {}
                    }
                    final int start = batchStart, end = batchEnd;
                    Platform.runLater(() -> {
                        if (items.size() != scanningResults.getItemCount()) {
                            syncItems();
                        } else {
                            for (int r = start; r < end; r++) {
                                if (r < items.size()) {
                                    // trigger TableView refresh for this row
                                    items.set(r, items.get(r));
                                }
                            }
                        }
                    });
                    try { Thread.sleep(10); } catch (InterruptedException ignored) {}
                }
            } catch (Exception ignored) {}
        }, "FetcherPopulator-" + fetcherId).start();
    }

    public Node getNode() {
        return tableView;
    }

    public TableView<ScanningResult> getTableView() {
        return tableView;
    }

    public ScanningResultList getScanningResults() {
        return scanningResults;
    }

    @Override
    public void transitionTo(ScanningState state, Transition transition) {
    }

    /**
     * Base class of the result cells. It can re-read its value from the model and
     * repaint only itself, without asking the TableView to rebuild whole rows
     * (which made rows blink while a scan updated them).
     */
    abstract static class ResultCell extends TableCell<ScanningResult, String> {
        void refreshFromModel() {
            if (isEmpty() || getTableRow() == null || getTableColumn() == null) return;
            var index = getIndex();
            if (index < 0 || getTableRow().getItem() == null) return;
            var value = getTableColumn().getCellData(index);
            var text = value == null ? null : value.toString();
            if (Objects.equals(text, getItem())) return;
            updateItem(text, false);
        }
    }

    /**
     * Cell rendering the clickable favorite star. A single click toggles the
     * state and persists it immediately; the periodic refreshFromModel() keeps
     * it in sync with StarredConfig afterwards. Clicks are consumed here, so
     * they never reach the row handler (no details dialog on double-click).
     */
    class StarCell extends ResultCell {
        StarCell() {
            getStyleClass().add("star-cell");
            setCursor(javafx.scene.Cursor.HAND);
            setOnMouseClicked(e -> {
                if (isEmpty()) return;
                var row = getTableRow() != null ? getTableRow().getItem() : null;
                if (row == null) return;
                e.consume();
                if (e.getClickCount() > 1) return; // a double-click toggles only once
                toggleStar(row);
            });
        }

        private void toggleStar(ScanningResult result) {
            var newState = !starredConfig.isStarred(result);
            starredConfig.setStarred(result, newState);
            updateItem(newState ? STAR_ON : STAR_OFF, false);
        }

        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            getStyleClass().removeAll("star-on", "star-off");
            if (empty || item == null || item.isEmpty()) {
                setText(null);
                return;
            }
            setText(item);
            getStyleClass().add(STAR_ON.equals(item) ? "star-on" : "star-off");
        }
    }

    static class IPCell extends ResultCell {
        private final HBox box = new HBox(8);
        private final Circle dot = new Circle(4.5);
        private final Label text = new Label();
        private final CopyGlyph copy = new CopyGlyph();

        IPCell() {
            box.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            copy.install(this);
            box.getChildren().addAll(dot, text, copy);
            setText(null);
        }

        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            text.setText(item);
            copy.setValue(item);
            var result = getTableRow() != null ? getTableRow().getItem() : null;
            dot.setFill(javafx.scene.paint.Color.web("#5C7480"));
            if (result != null) {
                switch (result.getType()) {
                    case DEAD -> dot.setFill(javafx.scene.paint.Color.web("#FF4757"));
                    case ALIVE -> dot.setFill(javafx.scene.paint.Color.web("#3CFF9E"));
                    case WITH_PORTS -> dot.setFill(javafx.scene.paint.Color.web("#2FE6D9"));
                }
            }
            styleAsValue(text, item);
            setGraphic(box);
        }
    }

    static class PingCell extends ResultCell {
        private static final String ALIGN_STYLE = "-fx-alignment: center-right;";

        PingCell() { setStyle(ALIGN_STYLE); }

        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
                setStyle(ALIGN_STYLE);
                getStyleClass().removeAll("ping-fast", "ping-moderate", "ping-slow", "cell-dim");
                return;
            }
            setText(item);
            getStyleClass().removeAll("ping-fast", "ping-moderate", "ping-slow", "cell-dim");
            try {
                var clean = item.replaceAll("[^0-9]", "");
                if (!clean.isEmpty()) {
                    var ms = Integer.parseInt(clean);
                    if (ms < 10) { getStyleClass().add("ping-fast"); setStyle(ALIGN_STYLE); }
                    else if (ms < 300) { getStyleClass().add("ping-moderate"); setStyle(ALIGN_STYLE); }
                    else { getStyleClass().add("ping-slow"); setStyle(ALIGN_STYLE); }
                } else {
                    setStyle(ALIGN_STYLE);
                    getStyleClass().add("cell-dim");
                }
            } catch (NumberFormatException e) {
                setStyle(ALIGN_STYLE);
                getStyleClass().add("cell-dim");
            }
        }
    }

    class OpenerCell extends ResultCell {
        OpenerCell() {
            setOnMouseClicked(e -> {
                if (isEmpty() || getItem() == null || getItem().isEmpty()) return;
                var col = getTableColumn();
                if (col != null && OpenerLaunchFetcher.ID.equals(((Fetcher) col.getUserData()).getId())) {
                    launchOpener();
                } else if (e.getClickCount() == 2) {
                    var row = getTableRow() != null ? getTableRow().getItem() : null;
                    if (row != null) {
                        showOpenerMenu(row);
                    }
                }
            });
        }

        private void launchOpener() {
            var row = getTableRow() != null ? getTableRow().getItem() : null;
            if (row == null) return;
            var ip = row.getAddress().getHostAddress();
            var openerName = defaultOpenerConfig.getOrDefault(ip);
            if (openerName == null) return;
            var openersConfig = Config.getConfig().forOpeners();
            var opener = openersConfig.getOpener(openerName);
            if (opener == null || opener.execString == null) return;
            FXResultTable.this.launchOpener(row, opener, openerName);
        }

        private String getHostname(ScanningResult result) {
            var idx = scanningResults.getFetcherIndex(HostnameFetcher.ID);
            if (idx >= 0 && idx < result.getValues().size()) {
                var val = result.getValues().get(idx);
                if (val != null && !val.toString().isEmpty()
                    && !val.toString().startsWith("[n/")) return val.toString();
            }
            return result.getAddress().getHostAddress();
        }

        private void showOpenerMenu(ScanningResult result) {
            var config = Config.getConfig().forOpeners();
            var menu = new ContextMenu();
            var names = config.iterator();
            while (names.hasNext()) {
                var name = names.next();
                if (name.startsWith("opener.")) continue;
                var opener = config.getOpener(name);
                var item = new MenuItem(name.replace("&", ""));
                item.setOnAction(ev -> {
                    menu.hide();
                    var ip = result.getAddress().getHostAddress();
                    defaultOpenerConfig.set(ip, name);
                    var openerIdx = scanningResults.getFetcherIndex(OpenerColumnFetcher.ID);
                    if (openerIdx >= 0) result.setValue(openerIdx, name);
                    var launchIdx = scanningResults.getFetcherIndex(OpenerLaunchFetcher.ID);
                    if (launchIdx >= 0) result.setValue(launchIdx, "▶");
                    var idx = scanningResults.update(result);
                    if (idx >= 0 && idx < items.size()) {
                        items.set(idx, result);
                    }
                });
                menu.getItems().add(item);
            }
            menu.show(this, javafx.geometry.Side.BOTTOM, 0, 0);
        }

        private void showErrorAlert(String msg) {
            var alert = new Alert(Alert.AlertType.WARNING);
            alert.setTitle("Opener");
            alert.setHeaderText(null);
            alert.setContentText(msg);
            alert.show();
        }

        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText("");
                setStyle("");
                return;
            }
            getStyleClass().removeAll("cell-dim", "cell-accent");
            if (item.equals("[n/a]") || item.equals("[n/s]") || item.startsWith("[n/")) {
                setText(item);
                getStyleClass().add("cell-dim");
                return;
            }
            if (item.isEmpty()) {
                setText("");
                return;
            }
            setCursor(javafx.scene.Cursor.HAND);
            getStyleClass().add("cell-accent");
            if (item.equals("▶")) {
                // the launch arrow must stay clearly visible in its own column
                setText(item);
                setStyle("-fx-font-size: 15px;");
                return;
            }
            setText(item);
            setStyle("");
        }
    }

    class CommentCell extends ResultCell {
        private TextField editor;

        CommentCell() {
            setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !isEmpty()) {
                    startEdit();
                }
            });
        }

        @Override
        public void startEdit() {
            super.startEdit();
            if (editor == null) {
                editor = new TextField(getItem());
                editor.setOnAction(e -> commitEdit(editor.getText()));
                editor.focusedProperty().addListener((obs, old, focused) -> {
                    if (!focused) commitEdit(editor.getText());
                });
            } else {
                editor.setText(getItem());
            }
            setText(null);
            setGraphic(editor);
            editor.requestFocus();
        }

        @Override
        public void commitEdit(String newValue) {
            super.commitEdit(newValue);
            setGraphic(null);
            setText(newValue);
            var row = getTableRow() != null ? getTableRow().getItem() : null;
            if (row != null) {
                var commentIdx = scanningResults.getFetcherIndex(CommentFetcher.ID);
                if (commentIdx >= 0 && commentIdx < row.getValues().size()) {
                    row.setValue(commentIdx, newValue);
                    commentsConfig.setComment(row, newValue);
                }
            }
        }

        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
                setStyle("");
                setGraphic(null);
                return;
            }
            if (!isEditing()) {
                setText(item);
                getStyleClass().removeAll("cell-dim", "cell-text");
                getStyleClass().add(isPlaceholder(item) ? "cell-dim" : "cell-text");
            }
        }
    }

    static class DefaultCell extends ResultCell {
        private final HBox box = new HBox(6);
        private final Label text = new Label();
        private final CopyGlyph copy = new CopyGlyph();

        DefaultCell() {
            box.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            copy.install(this);
            box.getChildren().addAll(text, copy);
            setText(null);
        }

        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            text.setText(item);
            copy.setValue(item);
            styleAsValue(text, item);
            setGraphic(box);
        }
    }

    /**
     * @return true if the value is a placeholder rather than real data
     */
    static boolean isPlaceholder(String item) {
        return item.isEmpty() || item.startsWith("[");
    }

    /**
     * Applies the shared text styling of the result cells.
     */
    static void styleAsValue(Label text, String item) {
        text.getStyleClass().removeAll("cell-text", "cell-dim");
        text.getStyleClass().add(isPlaceholder(item) ? "cell-dim" : "cell-text");
    }

    /**
     * A small copy-to-clipboard glyph, visible only while the mouse is over the row.
     */
    static class CopyGlyph extends javafx.scene.layout.StackPane {
        private final javafx.animation.PauseTransition delay =
            new javafx.animation.PauseTransition(javafx.util.Duration.seconds(1));
        private String value = "";

        CopyGlyph() {
            getStyleClass().add("copy-icon");
            for (var i = 0; i < 2; i++) {
                var rect = new javafx.scene.shape.Rectangle(7, 8);
                rect.setArcWidth(2);
                rect.setArcHeight(2);
                rect.getStyleClass().add("copy-shape");
                rect.setTranslateX(i == 0 ? 1.5 : -1.5);
                rect.setTranslateY(i == 0 ? -1.5 : 1.5);
                getChildren().add(rect);
            }
            setPrefSize(16, 16);
            setMinSize(16, 16);
            setMaxSize(16, 16);
            setCursor(javafx.scene.Cursor.HAND);
            setVisible(false);
            setOnMouseClicked(event -> {
                event.consume();
                copyToClipboard(value);
            });
            delay.setOnFinished(event -> {
                if (isCopyable()) setVisible(true);
            });
        }

        /**
         * Reveals the glyph only after the mouse rested on the cell for a second,
         * so it does not flicker while rows are being updated by a scan.
         */
        void install(javafx.scene.Node owner) {
            owner.hoverProperty().addListener((obs, wasHovered, hovered) -> {
                if (hovered && isCopyable()) {
                    delay.playFromStart();
                }
                else {
                    delay.stop();
                    setVisible(false);
                }
            });
        }

        void setValue(String value) {
            this.value = value == null ? "" : value;
            if (!isCopyable()) {
                delay.stop();
                setVisible(false);
            }
        }

        /**
         * There is nothing to copy from empty cells or placeholders.
         */
        private boolean isCopyable() {
            return !isPlaceholder(value);
        }
    }

    static void copyToClipboard(String value) {
        var content = new ClipboardContent();
        content.putString(value);
        Clipboard.getSystemClipboard().setContent(content);
    }

    static class PortCell extends ResultCell {
        private final HBox box = new HBox(4);

        PortCell() {
            box.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            setGraphic(box);
            setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        }

        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null || item.equals("[n/a]") || item.equals("[n/s]") || item.startsWith("[")) {
                box.getChildren().clear();
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(item);
                    setStyle("-fx-text-fill: -fx-dim-2;");
                    setGraphic(null);
                    setContentDisplay(ContentDisplay.TEXT_ONLY);
                }
                return;
            }
            setText(null);
            setStyle("");
            setGraphic(box);
            setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
            box.getChildren().clear();
            var ports = item.split("\s*,\s*");
            for (var port : ports) {
                if (port.trim().isEmpty()) continue;
                var label = new Label(port.trim());
                label.getStyleClass().add("port-chip");
                label.setMaxHeight(22);
                box.getChildren().add(label);
            }
        }
    }
}
