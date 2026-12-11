package game.ui;

import game.model.CharacterStats;
import game.model.PlayerState;
import game.model.RoomNode;
import game.model.WorldClock;
import game.save.SaveMetadata;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import javafx.stage.Stage;

import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JavaFX desktop window for Victorian RPG (London, 1888):
 * ~80% terminal console with {@code 1888>} input, bottom HP/meters/D&amp;D stats bar,
 * and right-hand Inventory, Map (read-only), and Menu drawers.
 */
public class TaliskersFxApp extends Application {

    private enum DrawerKind {
        NONE, INVENTORY, MAP, MENU
    }

    private final ExecutorService turnExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "taliskers-turn-worker");
        t.setDaemon(true);
        return t;
    });
    private final List<String> commandHistory = new ArrayList<>();
    private int historyIndex = 0;

    private GameSessionController controller;
    private DrawerKind activeDrawer = DrawerKind.NONE;
    private boolean turnInProgress = false;

    // Header & scene sub-header
    private Label clockLabel;
    private Label locationTitleLabel;
    private Label locationMetaLabel;
    private FlowPane npcPillsPane;

    // Terminal feed & prompt
    private ScrollPane terminalScroll;
    private VBox terminalFeed;
    private TextField commandField;
    private Button sendButton;
    private Label filterPill;

    // Right rail & drawers
    private Label bagCountBadge;
    private StackPane drawerBackdrop;
    private Label drawerTitleLabel;
    private VBox drawerBody;

    // Bottom stats & meters bar
    private ProgressBar hpBar;
    private Label hpValueLabel;
    private Label composureValueLabel;
    private Label intoxValueLabel;
    private Label gentlemanValueLabel;
    private Label purseValueLabel;
    private Label strChip;
    private Label dexChip;
    private Label conChip;
    private Label wisChip;
    private Label intChip;

    @Override
    public void start(Stage primaryStage) throws Exception {
        URL cssUrl = TaliskersFxApp.class.getResource("/ui/taliskers.css");
        String stylesheet = cssUrl != null ? cssUrl.toExternalForm() : null;

        CharacterStats chosenStats = CharacterCreationDialog.prompt(stylesheet);
        this.controller = GameSessionController.createDefault(chosenStats);

        BorderPane root = new BorderPane();
        root.setTop(buildTopHeader());
        root.setCenter(buildCenterWithDrawer());
        root.setRight(buildRightRail());
        root.setBottom(buildBottomBar());

        Scene scene = new Scene(root, 1180, 780);
        if (stylesheet != null) {
            scene.getStylesheets().add(stylesheet);
        }

        primaryStage.setTitle("Taliskers-inn — London, November 1888");
        primaryStage.setMinWidth(860);
        primaryStage.setMinHeight(600);
        primaryStage.setScene(scene);
        primaryStage.show();

        appendEntries(controller.buildOpeningEntries());
        syncAllUi();
        Platform.runLater(() -> commandField.requestFocus());
    }

    @Override
    public void stop() {
        turnExecutor.shutdownNow();
    }

    private HBox buildTopHeader() {
        HBox bar = new HBox(12);
        bar.getStyleClass().add("top-header");
        bar.setAlignment(Pos.CENTER_LEFT);

        Label title = new Label("Taliskers-inn — London, November 1888");
        title.getStyleClass().add("top-title");

        Label modeBadge = new Label("[" + controller.getLlmStatusLabel() + "]");
        modeBadge.getStyleClass().add("top-clock");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        clockLabel = new Label();
        clockLabel.getStyleClass().add("top-clock");

        bar.getChildren().addAll(title, modeBadge, spacer, clockLabel);
        return bar;
    }

    private StackPane buildCenterWithDrawer() {
        VBox terminalPane = new VBox();

        // Scene sub-header
        HBox subHeader = new HBox(8);
        subHeader.getStyleClass().add("scene-subheader");
        subHeader.setAlignment(Pos.CENTER_LEFT);

        locationTitleLabel = new Label();
        locationTitleLabel.getStyleClass().add("scene-title");
        locationMetaLabel = new Label();
        locationMetaLabel.getStyleClass().add("scene-meta");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        npcPillsPane = new FlowPane(6, 4);
        npcPillsPane.setAlignment(Pos.CENTER_RIGHT);

        subHeader.getChildren().addAll(locationTitleLabel, locationMetaLabel, spacer, npcPillsPane);

        // Terminal log feed
        terminalFeed = new VBox(10);
        terminalFeed.getStyleClass().add("terminal-feed");
        terminalFeed.setFillWidth(true);

        terminalScroll = new ScrollPane(terminalFeed);
        terminalScroll.getStyleClass().add("terminal-scroll");
        terminalScroll.setFitToWidth(true);
        terminalScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(terminalScroll, Priority.ALWAYS);

        // Auto-scroll when feed height grows
        terminalFeed.heightProperty().addListener((obs, oldH, newH) -> terminalScroll.setVvalue(1.0));

        // 1888> command bar
        HBox commandBar = new HBox(10);
        commandBar.getStyleClass().add("terminal-command-bar");
        commandBar.setAlignment(Pos.CENTER_LEFT);

        Label promptLbl = new Label("1888>");
        promptLbl.getStyleClass().add("prompt-prefix");

        commandField = new TextField();
        commandField.getStyleClass().add("terminal-input");
        commandField.setPromptText("Enter action, direction (north/south/east/west), or /help...");
        HBox.setHgrow(commandField, Priority.ALWAYS);
        commandField.setOnAction(e -> submitCurrentCommand());
        commandField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.UP && !commandHistory.isEmpty()) {
                historyIndex = Math.max(0, historyIndex - 1);
                commandField.setText(commandHistory.get(historyIndex));
                commandField.positionCaret(commandField.getText().length());
                e.consume();
            } else if (e.getCode() == KeyCode.DOWN && !commandHistory.isEmpty()) {
                historyIndex = Math.min(commandHistory.size(), historyIndex + 1);
                commandField.setText(historyIndex < commandHistory.size() ? commandHistory.get(historyIndex) : "");
                commandField.positionCaret(commandField.getText().length());
                e.consume();
            }
        });

        filterPill = new Label();
        filterPill.getStyleClass().add("filter-pill");

        sendButton = new Button("Send");
        sendButton.getStyleClass().add("leather-button");
        sendButton.setOnAction(e -> submitCurrentCommand());

        commandBar.getChildren().addAll(promptLbl, commandField, filterPill, sendButton);

        terminalPane.getChildren().addAll(subHeader, terminalScroll, commandBar);

        // Slide-over drawer overlay (Inventory / Map / Menu)
        drawerBackdrop = buildDrawerOverlay();
        drawerBackdrop.setVisible(false);
        drawerBackdrop.setManaged(false);

        return new StackPane(terminalPane, drawerBackdrop);
    }

    private StackPane buildDrawerOverlay() {
        StackPane backdrop = new StackPane();
        backdrop.getStyleClass().add("drawer-backdrop");
        backdrop.setAlignment(Pos.CENTER_RIGHT);
        backdrop.setOnMouseClicked(e -> {
            if (e.getTarget() == backdrop) {
                closeDrawer();
            }
        });

        VBox panel = new VBox();
        panel.getStyleClass().add("drawer-panel");
        panel.setMaxWidth(430);
        panel.setPrefWidth(430);

        HBox header = new HBox(10);
        header.getStyleClass().add("drawer-header");
        header.setAlignment(Pos.CENTER_LEFT);

        drawerTitleLabel = new Label("Panel");
        drawerTitleLabel.getStyleClass().add("scene-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button closeBtn = new Button("Close");
        closeBtn.getStyleClass().add("secondary-button");
        closeBtn.setOnAction(e -> closeDrawer());

        header.getChildren().addAll(drawerTitleLabel, spacer, closeBtn);

        drawerBody = new VBox(10);
        drawerBody.setPadding(new Insets(14));
        ScrollPane bodyScroll = new ScrollPane(drawerBody);
        bodyScroll.setFitToWidth(true);
        bodyScroll.setStyle("-fx-background: #f4ead8; -fx-background-color: #f4ead8;");
        VBox.setVgrow(bodyScroll, Priority.ALWAYS);

        panel.getChildren().addAll(header, bodyScroll);
        backdrop.getChildren().add(panel);
        return backdrop;
    }

    private VBox buildRightRail() {
        VBox rail = new VBox(10);
        rail.getStyleClass().add("right-rail");
        rail.setPrefWidth(190);
        rail.setMinWidth(175);

        Label heading = new Label("ACTIONS");
        heading.getStyleClass().add("rail-heading");

        bagCountBadge = new Label("0");
        bagCountBadge.setStyle("-fx-background-color: #6e472b; -fx-text-fill: #fbf4e8; "
                + "-fx-background-radius: 10; -fx-padding: 1 7 1 7; -fx-font-size: 11px;");
        Button invBtn = buildRailButton("Inventory", bagCountBadge, () -> toggleDrawer(DrawerKind.INVENTORY));

        Label mapSub = new Label("London");
        mapSub.setStyle("-fx-text-fill: #5f4534; -fx-font-size: 11px;");
        Button mapBtn = buildRailButton("Map", mapSub, () -> toggleDrawer(DrawerKind.MAP));

        Label menuSub = new Label("Save/Load");
        menuSub.setStyle("-fx-text-fill: #5f4534; -fx-font-size: 11px;");
        Button menuBtn = buildRailButton("Menu", menuSub, () -> toggleDrawer(DrawerKind.MENU));

        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);

        Label moveHint = new Label("Move exclusively via the terminal:\nnorth, south, east, west,\n/travel <place>, /teleport <place>");
        moveHint.getStyleClass().add("rail-hint");
        moveHint.setWrapText(true);

        rail.getChildren().addAll(heading, invBtn, mapBtn, menuBtn, spacer, moveHint);
        return rail;
    }

    private Button buildRailButton(String label, Label rightBadge, Runnable action) {
        HBox content = new HBox(8);
        content.setAlignment(Pos.CENTER_LEFT);
        Label title = new Label(label);
        title.setStyle("-fx-text-fill: #2b1d14; -fx-font-weight: bold; -fx-font-size: 13px;");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        content.getChildren().addAll(title, spacer, rightBadge);

        Button btn = new Button();
        btn.setGraphic(content);
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.getStyleClass().add("rail-button");
        btn.setOnAction(e -> action.run());
        return btn;
    }

    private HBox buildBottomBar() {
        HBox bar = new HBox(18);
        bar.getStyleClass().add("bottom-bar");
        bar.setAlignment(Pos.CENTER_LEFT);

        // Left side: Health bar + dynamic meters
        FlowPane metersPane = new FlowPane(14, 6);
        metersPane.setAlignment(Pos.CENTER_LEFT);

        Label hpLbl = new Label("HP");
        hpLbl.setStyle("-fx-text-fill: #2b1d14; -fx-font-weight: bold; -fx-font-size: 12px;");
        hpBar = new ProgressBar(1.0);
        hpBar.getStyleClass().add("hp-bar");
        hpBar.setPrefWidth(100);
        hpBar.setPrefHeight(12);
        hpValueLabel = new Label();
        hpValueLabel.getStyleClass().add("meter-value");
        HBox hpBox = new HBox(6, hpLbl, hpBar, hpValueLabel);
        hpBox.setAlignment(Pos.CENTER_LEFT);

        composureValueLabel = new Label();
        composureValueLabel.getStyleClass().add("meter-value");
        HBox compBox = labeledMeter("Composure", composureValueLabel);

        intoxValueLabel = new Label();
        intoxValueLabel.getStyleClass().add("meter-value");
        HBox intoxBox = labeledMeter("Intox", intoxValueLabel);

        gentlemanValueLabel = new Label();
        gentlemanValueLabel.getStyleClass().add("meter-value");
        HBox gentBox = labeledMeter("Gentleman", gentlemanValueLabel);

        purseValueLabel = new Label();
        purseValueLabel.getStyleClass().add("meter-value");
        HBox purseBox = labeledMeter("Purse", purseValueLabel);

        metersPane.getChildren().addAll(hpBox, compBox, intoxBox, gentBox, purseBox);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        // Right side: Fixed D&D 1-20 attribute chips
        HBox statsBox = new HBox(6);
        statsBox.setAlignment(Pos.CENTER_RIGHT);
        strChip = statChip();
        dexChip = statChip();
        conChip = statChip();
        wisChip = statChip();
        intChip = statChip();
        statsBox.getChildren().addAll(strChip, dexChip, conChip, wisChip, intChip);

        bar.getChildren().addAll(metersPane, spacer, statsBox);
        return bar;
    }

    private static HBox labeledMeter(String title, Label valueLabel) {
        Label lbl = new Label(title);
        lbl.getStyleClass().add("meter-label");
        HBox box = new HBox(5, lbl, valueLabel);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    private static Label statChip() {
        Label chip = new Label();
        chip.getStyleClass().add("stat-chip");
        return chip;
    }

    private void submitCurrentCommand() {
        if (turnInProgress) {
            return;
        }
        String raw = commandField.getText();
        if (raw == null || raw.isBlank()) {
            return;
        }
        commandField.clear();
        commandHistory.add(raw.trim());
        historyIndex = commandHistory.size();
        executeAsync(() -> controller.submitInput(raw));
    }

    private void executeAsync(java.util.concurrent.Callable<GameSessionController.TurnOutcome> action) {
        turnInProgress = true;
        sendButton.setDisable(true);
        commandField.setDisable(true);

        Task<GameSessionController.TurnOutcome> task = new Task<>() {
            @Override
            protected GameSessionController.TurnOutcome call() throws Exception {
                return action.call();
            }
        };

        task.setOnSucceeded(evt -> {
            turnInProgress = false;
            sendButton.setDisable(false);
            commandField.setDisable(false);
            GameSessionController.TurnOutcome outcome = task.getValue();
            appendEntries(outcome.entries());
            syncAllUi();
            if (activeDrawer != DrawerKind.NONE) {
                renderDrawerContent(activeDrawer);
            }
            commandField.requestFocus();
            if (outcome.shouldExit()) {
                Platform.exit();
            }
        });

        task.setOnFailed(evt -> {
            turnInProgress = false;
            sendButton.setDisable(false);
            commandField.setDisable(false);
            Throwable err = task.getException();
            appendEntries(List.of(GameSessionController.TerminalEntry.error(
                    "[Unexpected error: " + (err != null ? err.getMessage() : "unknown") + "]"
            )));
            commandField.requestFocus();
        });

        turnExecutor.submit(task);
    }

    private void appendEntries(List<GameSessionController.TerminalEntry> entries) {
        for (GameSessionController.TerminalEntry entry : entries) {
            switch (entry.kind()) {
                case COMPANION -> {
                    VBox card = new VBox(2);
                    card.getStyleClass().add("dialogue-card");
                    Text speakerText = new Text("[" + entry.speaker() + "]: ");
                    speakerText.setFill(Color.web("#7c4d12"));
                    speakerText.setFont(Font.font("Monospaced", FontWeight.BOLD, 13));
                    Text bodyText = new Text("\"" + entry.text() + "\"");
                    bodyText.setFill(Color.web("#2b1d14"));
                    bodyText.setFont(Font.font("Monospaced", 13));
                    TextFlow flow = new TextFlow(speakerText, bodyText);
                    card.getChildren().add(flow);
                    terminalFeed.getChildren().add(card);
                }
                case COMMAND -> addPlainLine(entry.text(), "#5f4534", false);
                case SYSTEM -> addPlainLine(entry.text(), "#5f4534", false);
                case SUCCESS -> addPlainLine(entry.text(), "#2e603d", true);
                case ERROR -> addPlainLine(entry.text(), "#8f2d26", true);
                case NARRATION -> addPlainLine(entry.text(), "#2b1d14", false);
            }
        }
    }

    private void addPlainLine(String text, String hexColor, boolean bold) {
        Label lbl = new Label(text);
        lbl.setWrapText(true);
        lbl.setMaxWidth(Double.MAX_VALUE);
        lbl.setStyle(String.format(
                Locale.ROOT,
                "-fx-text-fill: %s; -fx-font-family: Monospaced; -fx-font-size: 13px; -fx-font-weight: %s;",
                hexColor, bold ? "bold" : "normal"
        ));
        terminalFeed.getChildren().add(lbl);
    }

    private void syncAllUi() {
        PlayerState player = controller.getPlayer();
        RoomNode room = controller.getCurrentRoom();
        WorldClock clock = controller.getClock();

        clockLabel.setText(clock.formatted() + " · " + formatPeriod(clock.timeOfDay()));
        locationTitleLabel.setText(room.title());
        locationMetaLabel.setText("· " + room.district() + " (" + room.x() + ":" + room.y() + ":" + room.z() + ")");

        npcPillsPane.getChildren().clear();
        List<String> present = controller.getCoLocatedNpcNames();
        for (int i = 0; i < present.size(); i++) {
            Label pill = new Label(present.get(i));
            pill.getStyleClass().add(i == 0 ? "npc-pill-companion" : "npc-pill");
            npcPillsPane.getChildren().add(pill);
        }

        double hpRatio = player.maxHealth() > 0 ? (double) player.health() / player.maxHealth() : 0.0;
        hpBar.setProgress(Math.max(0.0, Math.min(1.0, hpRatio)));
        hpValueLabel.setText(player.health() + "/" + player.maxHealth());
        composureValueLabel.setText(player.composure() + "%");
        intoxValueLabel.setText(player.intoxication() + "% (" + player.intoxicationStateLabel() + ")");
        String gentSummary = player.gentleman() + "% · " + player.gentlemanTierLabel();
        gentlemanValueLabel.setText(gentSummary);
        filterPill.setText("Filter: " + player.gentleman() + "% " + player.gentlemanTierLabel());
        purseValueLabel.setText(player.shillings() + "s");

        CharacterStats stats = player.stats();
        strChip.setText("STR " + stats.strength() + " (" + CharacterStats.formatMod(stats.modifier(CharacterStats.Stat.STRENGTH)) + ")");
        dexChip.setText("DEX " + stats.dexterity() + " (" + CharacterStats.formatMod(stats.modifier(CharacterStats.Stat.DEXTERITY)) + ")");
        conChip.setText("CON " + stats.constitution() + " (" + CharacterStats.formatMod(stats.modifier(CharacterStats.Stat.CONSTITUTION)) + ")");
        wisChip.setText("WIS " + stats.wisdom() + " (" + CharacterStats.formatMod(stats.modifier(CharacterStats.Stat.WISDOM)) + ")");
        intChip.setText("INT " + stats.intelligence() + " (" + CharacterStats.formatMod(stats.modifier(CharacterStats.Stat.INTELLIGENCE)) + ")");

        bagCountBadge.setText(Integer.toString(player.inventory().size()));
    }

    private void toggleDrawer(DrawerKind kind) {
        if (activeDrawer == kind) {
            closeDrawer();
            return;
        }
        activeDrawer = kind;
        renderDrawerContent(kind);
        drawerBackdrop.setVisible(true);
        drawerBackdrop.setManaged(true);
    }

    private void closeDrawer() {
        activeDrawer = DrawerKind.NONE;
        drawerBackdrop.setVisible(false);
        drawerBackdrop.setManaged(false);
        commandField.requestFocus();
    }

    private void renderDrawerContent(DrawerKind kind) {
        drawerBody.getChildren().clear();
        switch (kind) {
            case INVENTORY -> renderInventoryDrawer();
            case MAP -> renderMapDrawer();
            case MENU -> renderMenuDrawer();
            case NONE -> {}
        }
    }

    private void renderInventoryDrawer() {
        drawerTitleLabel.setText("Investigator's Satchel");
        Label hint = new Label("Carried tools grant passive d20 bonuses; consumables update live meters.");
        hint.setWrapText(true);
        hint.getStyleClass().add("scene-meta");
        drawerBody.getChildren().add(hint);

        List<GameSessionController.InventoryEntry> items = controller.getPlayerInventoryItems();
        if (items.isEmpty()) {
            Label empty = new Label("Your satchel is empty.");
            empty.getStyleClass().add("scene-meta");
            drawerBody.getChildren().add(empty);
        } else {
            for (GameSessionController.InventoryEntry item : items) {
                HBox card = new HBox(10);
                card.getStyleClass().add("drawer-card");
                card.setAlignment(Pos.CENTER_LEFT);

                VBox info = new VBox(3);
                HBox.setHgrow(info, Priority.ALWAYS);
                Label nameLbl = new Label(item.name());
                nameLbl.setStyle("-fx-font-weight: bold; -fx-text-fill: #2b1d14; -fx-font-size: 13px;");
                Label bonusLbl = new Label(item.bonusSummary());
                bonusLbl.setWrapText(true);
                bonusLbl.getStyleClass().add("scene-meta");
                Label descLbl = new Label(item.description());
                descLbl.setWrapText(true);
                descLbl.setStyle("-fx-text-fill: #5f4534; -fx-font-size: 11px;");
                info.getChildren().addAll(nameLbl, bonusLbl, descLbl);

                if (item.consumable()) {
                    Button useBtn = new Button("Use");
                    useBtn.getStyleClass().add("leather-button");
                    useBtn.setOnAction(e -> executeAsync(() -> controller.useItem(item.id())));
                    card.getChildren().addAll(info, useBtn);
                } else {
                    Label passive = new Label("Passive");
                    passive.getStyleClass().add("npc-pill");
                    card.getChildren().addAll(info, passive);
                }
                drawerBody.getChildren().add(card);
            }
        }

        VBox kitCard = new VBox(4);
        kitCard.getStyleClass().add("drawer-card");
        Label kitTitle = new Label(controller.getCompanion().name() + "'s Kit (" + controller.getCompanion().archetype() + ")");
        kitTitle.setStyle("-fx-font-weight: bold; -fx-text-fill: #2b1d14; -fx-font-size: 12px;");
        Label kitItems = new Label(String.join(" · ", controller.getCompanionKitNames()));
        kitItems.setWrapText(true);
        kitItems.getStyleClass().add("scene-meta");
        kitCard.getChildren().addAll(kitTitle, kitItems);
        drawerBody.getChildren().add(kitCard);
    }

    private void renderMapDrawer() {
        drawerTitleLabel.setText("London Cartography (Read-Only)");
        Label hint = new Label("Type north, south, east, west, /travel <place>, or /teleport <place> in the terminal to move.");
        hint.setWrapText(true);
        hint.getStyleClass().add("scene-meta");
        drawerBody.getChildren().add(hint);

        List<GameSessionController.MapLocationEntry> locations = controller.getKnownMapLocations();
        Canvas mapCanvas = drawMapCanvas(locations);
        drawerBody.getChildren().add(mapCanvas);

        for (GameSessionController.MapLocationEntry loc : locations) {
            HBox row = new HBox(10);
            row.getStyleClass().add("drawer-card");
            row.setAlignment(Pos.CENTER_LEFT);

            VBox info = new VBox(2);
            HBox.setHgrow(info, Priority.ALWAYS);
            Label title = new Label(loc.title());
            title.setStyle("-fx-font-weight: bold; -fx-text-fill: #2b1d14; -fx-font-size: 13px;");
            Label meta = new Label(loc.district() + " (" + loc.coordinateText() + ")");
            meta.getStyleClass().add("scene-meta");
            info.getChildren().addAll(title, meta);

            Label status = new Label(loc.current() ? "Here" : (loc.visited() ? "Visited" : "Discovered"));
            status.getStyleClass().add(loc.current() ? "npc-pill-companion" : "npc-pill");
            row.getChildren().addAll(info, status);
            drawerBody.getChildren().add(row);
        }
    }

    private Canvas drawMapCanvas(List<GameSessionController.MapLocationEntry> locations) {
        Canvas canvas = new Canvas(380, 180);
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(Color.web("#ebe0cb"));
        g.fillRoundRect(0, 0, canvas.getWidth(), canvas.getHeight(), 10, 10);
        g.setStroke(Color.web("#876342"));
        g.setLineWidth(1.5);
        g.strokeRoundRect(1, 1, canvas.getWidth() - 2, canvas.getHeight() - 2, 10, 10);

        if (locations.isEmpty()) {
            return canvas;
        }

        int minX = locations.stream().mapToInt(GameSessionController.MapLocationEntry::x).min().orElse(0);
        int maxX = locations.stream().mapToInt(GameSessionController.MapLocationEntry::x).max().orElse(0);
        int minY = locations.stream().mapToInt(GameSessionController.MapLocationEntry::y).min().orElse(0);
        int maxY = locations.stream().mapToInt(GameSessionController.MapLocationEntry::y).max().orElse(0);

        double spanX = Math.max(1, maxX - minX);
        double spanY = Math.max(1, maxY - minY);

        for (GameSessionController.MapLocationEntry loc : locations) {
            double px = maxX == minX ? 190 : 45 + ((loc.x() - minX) / spanX) * 260;
            double py = maxY == minY ? 90 : 145 - ((loc.y() - minY) / spanY) * 105;

            g.setFill(Color.web(loc.current() ? "#6e472b" : (loc.visited() ? "#9a6b2f" : "#b88a44")));
            g.fillOval(px - 8, py - 8, 16, 16);
            g.setFill(Color.web("#2b1d14"));
            g.setFont(Font.font("SansSerif", 12));
            g.fillText(loc.title(), Math.min(px + 12, 235), py + 4);
        }
        return canvas;
    }

    private void renderMenuDrawer() {
        drawerTitleLabel.setText("Game Menu");

        Button qsBtn = menuButton("Quick Save (quicksave.sav)", () -> {
            closeDrawer();
            executeAsync(() -> controller.quickSave());
        });
        Button qlBtn = menuButton("Quick Load", () -> {
            closeDrawer();
            executeAsync(() -> controller.quickLoad());
        });

        HBox saveAsRow = new HBox(8);
        TextField slotInput = new TextField();
        slotInput.getStyleClass().add("terminal-input");
        slotInput.setPromptText("Save slot name...");
        HBox.setHgrow(slotInput, Priority.ALWAYS);
        Button saveAsBtn = new Button("Save");
        saveAsBtn.getStyleClass().add("leather-button");
        saveAsBtn.setOnAction(e -> {
            String slot = slotInput.getText();
            if (slot != null && !slot.isBlank()) {
                closeDrawer();
                executeAsync(() -> controller.manualSave(slot.trim()));
            }
        });
        saveAsRow.getChildren().addAll(slotInput, saveAsBtn);

        Button helpBtn = menuButton("Show Terminal Help (/help)", () -> {
            closeDrawer();
            executeAsync(() -> controller.submitInput("/help"));
        });
        Button statsBtn = menuButton("Print Full Sheet (/stats)", () -> {
            closeDrawer();
            executeAsync(() -> controller.submitInput("/stats"));
        });
        Button quitBtn = menuButton("Quit Investigation", () -> Platform.exit());

        drawerBody.getChildren().addAll(qsBtn, qlBtn, saveAsRow, statsBtn, helpBtn, quitBtn);

        List<SaveMetadata> saves = controller.listSavedGames();
        if (!saves.isEmpty()) {
            Label savesHeader = new Label("Saved Slots (Click to Load)");
            savesHeader.getStyleClass().add("rail-heading");
            drawerBody.getChildren().add(savesHeader);

            for (SaveMetadata meta : saves) {
                Button loadBtn = menuButton(
                        meta.slotName() + " — " + meta.inGameTime() + " (" + meta.location() + ")",
                        () -> {
                            closeDrawer();
                            if ("quicksave".equalsIgnoreCase(meta.slotName())) {
                                executeAsync(() -> controller.quickLoad());
                            } else {
                                executeAsync(() -> controller.manualLoad(meta.slotName()));
                            }
                        }
                );
                drawerBody.getChildren().add(loadBtn);
            }
        }

        VBox noteBox = new VBox(4);
        noteBox.getStyleClass().add("drawer-card");
        Label note = new Label("NPC relationships and off-screen lives remain hidden from menus—converse with NPCs in the terminal to learn what they know.");
        note.setWrapText(true);
        note.getStyleClass().add("scene-meta");
        noteBox.getChildren().add(note);
        drawerBody.getChildren().add(noteBox);
    }

    private Button menuButton(String text, Runnable action) {
        Button btn = new Button(text);
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.setAlignment(Pos.CENTER_LEFT);
        btn.getStyleClass().add("secondary-button");
        btn.setOnAction(e -> action.run());
        return btn;
    }

    private static String formatPeriod(WorldClock.TimeOfDay timeOfDay) {
        return switch (timeOfDay) {
            case MORNING -> "Morning";
            case AFTERNOON -> "Afternoon";
            case EVENING -> "Evening";
            case LATE_NIGHT -> "Late Night";
        };
    }

    public static void main(String[] args) {
        launch(args);
    }
}
