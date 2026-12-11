package game.ui;

import javafx.application.Application;

/**
 * Classpath-friendly launcher for {@link TaliskersFxApp} so users can start the JavaFX UI
 * directly via {@code java -cp ... game.ui.TaliskersFxLauncher} as well as {@code mvn javafx:run}.
 */
public final class TaliskersFxLauncher {

    private TaliskersFxLauncher() {
    }

    public static void main(String[] args) {
        Application.launch(TaliskersFxApp.class, args);
    }
}
