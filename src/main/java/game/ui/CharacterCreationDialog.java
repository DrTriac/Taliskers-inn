package game.ui;

import game.engine.CharacterCreator;
import game.model.CharacterArchetype;
import game.model.CharacterStats;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Spinner;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.Optional;

/**
 * Startup character creation modal allowing the player to choose a Victorian background preset
 * or distribute 60 points across the five fixed D&amp;D 1-20 attributes.
 */
public final class CharacterCreationDialog {

    private CharacterCreationDialog() {
    }

    /** Shows the character creation dialog and returns the selected starting {@link CharacterStats}. */
    public static CharacterStats prompt(String stylesheetUrl) {
        Dialog<CharacterStats> dialog = new Dialog<>();
        dialog.setTitle("Character Creation — London, November 1888");
        dialog.setHeaderText("Assign your investigator's fixed D&D 1-20 attributes (game meters start at balanced averages).");

        if (stylesheetUrl != null) {
            dialog.getDialogPane().getStylesheets().add(stylesheetUrl);
        }
        dialog.getDialogPane().setStyle("-fx-background-color: #f4ead8;");

        ButtonType startType = new ButtonType("Begin Investigation", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(startType, ButtonType.CANCEL);

        ToggleGroup modeGroup = new ToggleGroup();
        VBox content = new VBox(10);
        content.setPadding(new Insets(12));
        content.setPrefWidth(560);

        CharacterArchetype[] archetypes = CharacterArchetype.values();
        RadioButton[] presetRadios = new RadioButton[archetypes.length];

        for (int i = 0; i < archetypes.length; i++) {
            CharacterArchetype a = archetypes[i];
            RadioButton radio = new RadioButton(a.title() + " — " + a.stats().formatCompact());
            radio.setToggleGroup(modeGroup);
            radio.setUserData(a);
            radio.setStyle("-fx-text-fill: #2b1d14; -fx-font-weight: bold;");
            if (i == 0) {
                radio.setSelected(true);
            }
            Label desc = new Label("    " + a.summary() + " (Max HP: " + a.stats().maxHealth() + ")");
            desc.setWrapText(true);
            desc.setStyle("-fx-text-fill: #5f4534; -fx-font-size: 12px;");
            content.getChildren().addAll(radio, desc);
            presetRadios[i] = radio;
        }

        RadioButton customRadio = new RadioButton(
                "Custom 60-Point Allocation (" + CharacterCreator.CUSTOM_MIN_STAT
                        + "-" + CharacterCreator.CUSTOM_MAX_STAT + " per stat)"
        );
        customRadio.setToggleGroup(modeGroup);
        customRadio.setStyle("-fx-text-fill: #2b1d14; -fx-font-weight: bold;");

        Spinner<Integer> strSpin = statSpinner(12);
        Spinner<Integer> dexSpin = statSpinner(12);
        Spinner<Integer> conSpin = statSpinner(12);
        Spinner<Integer> wisSpin = statSpinner(12);
        Spinner<Integer> intSpin = statSpinner(12);

        GridPane customGrid = new GridPane();
        customGrid.setHgap(12);
        customGrid.setVgap(8);
        customGrid.setPadding(new Insets(6, 0, 4, 20));
        addStatRow(customGrid, 0, "Strength", strSpin);
        addStatRow(customGrid, 1, "Dexterity", dexSpin);
        addStatRow(customGrid, 2, "Constitution", conSpin);
        addStatRow(customGrid, 3, "Wisdom", wisSpin);
        addStatRow(customGrid, 4, "Intelligence", intSpin);

        Label poolLabel = new Label();
        poolLabel.setStyle("-fx-font-family: Monospaced; -fx-font-size: 12px;");
        customGrid.add(poolLabel, 0, 5, 2, 1);
        customGrid.setDisable(true);

        content.getChildren().addAll(customRadio, customGrid);
        dialog.getDialogPane().setContent(content);

        Node confirmBtn = dialog.getDialogPane().lookupButton(startType);
        if (confirmBtn instanceof Button b) {
            b.getStyleClass().add("leather-button");
        }

        Runnable refreshValidation = () -> {
            boolean custom = customRadio.isSelected();
            customGrid.setDisable(!custom);
            int total = strSpin.getValue() + dexSpin.getValue() + conSpin.getValue()
                    + wisSpin.getValue() + intSpin.getValue();
            int diff = CharacterCreator.CUSTOM_POINT_BUDGET - total;
            int conHp = Math.max(20, 100 + (conSpin.getValue() - 10) * 5);
            if (!custom) {
                poolLabel.setText("Total: " + total + "/" + CharacterCreator.CUSTOM_POINT_BUDGET + " · Derived Max HP: " + conHp);
                poolLabel.setStyle("-fx-text-fill: #5f4534; -fx-font-family: Monospaced; -fx-font-size: 12px;");
                confirmBtn.setDisable(false);
            } else if (diff == 0) {
                poolLabel.setText("Points balanced (" + total + "/" + CharacterCreator.CUSTOM_POINT_BUDGET + ") · Max HP: " + conHp);
                poolLabel.setStyle("-fx-text-fill: #2e603d; -fx-font-family: Monospaced; -fx-font-weight: bold; -fx-font-size: 12px;");
                confirmBtn.setDisable(false);
            } else {
                String hint = diff > 0 ? (diff + " points remaining") : ((-diff) + " points over budget");
                poolLabel.setText("Total: " + total + "/" + CharacterCreator.CUSTOM_POINT_BUDGET + " (" + hint + ")");
                poolLabel.setStyle("-fx-text-fill: #8f2d26; -fx-font-family: Monospaced; -fx-font-weight: bold; -fx-font-size: 12px;");
                confirmBtn.setDisable(true);
            }
        };

        modeGroup.selectedToggleProperty().addListener((obs, oldV, newV) -> refreshValidation.run());
        for (Spinner<Integer> sp : java.util.List.of(strSpin, dexSpin, conSpin, wisSpin, intSpin)) {
            sp.valueProperty().addListener((obs, o, n) -> refreshValidation.run());
        }
        refreshValidation.run();

        dialog.setResultConverter(button -> {
            if (button != startType) {
                return null;
            }
            if (customRadio.isSelected()) {
                return new CharacterStats(
                        strSpin.getValue(),
                        dexSpin.getValue(),
                        conSpin.getValue(),
                        wisSpin.getValue(),
                        intSpin.getValue()
                );
            }
            Object userData = modeGroup.getSelectedToggle() != null
                    ? modeGroup.getSelectedToggle().getUserData()
                    : null;
            if (userData instanceof CharacterArchetype chosen) {
                return chosen.stats();
            }
            return CharacterStats.DEFAULT_AVERAGE;
        });

        Optional<CharacterStats> result = dialog.showAndWait();
        return result.orElse(CharacterStats.DEFAULT_AVERAGE);
    }

    private static Spinner<Integer> statSpinner(int initial) {
        Spinner<Integer> spinner = new Spinner<>(
                CharacterCreator.CUSTOM_MIN_STAT,
                CharacterCreator.CUSTOM_MAX_STAT,
                initial
        );
        spinner.setPrefWidth(80);
        spinner.setEditable(false);
        return spinner;
    }

    private static void addStatRow(GridPane grid, int row, String label, Spinner<Integer> spinner) {
        Label lbl = new Label(label);
        lbl.setStyle("-fx-text-fill: #2b1d14; -fx-font-size: 12px;");
        grid.add(lbl, 0, row);
        grid.add(new HBox(6, spinner), 1, row);
    }
}
