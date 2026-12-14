package com.balansync.mobile;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.*;
import javafx.scene.shape.SVGPath;

/** Same leaf panel for sign-in and registration; stacked on phones, side-by-side on tablets. */
final class MobileAuthLayout extends GridPane {
    private final StackPane brand = new StackPane();
    private final VBox form;
    private boolean wide;
    MobileAuthLayout(VBox form) {
        this.form = form; setMinWidth(0); setHgap(20); setVgap(16);
        brand.setId("mobileBrandPanel"); brand.getStyleClass().add("auth-brand-panel"); brand.setMinWidth(0);
        Pane leaves = new Pane(); leaves.setMouseTransparent(true);
        for (int i = 0; i < 6; i++) {
            SVGPath leaf = new SVGPath(); leaf.setContent("M0,20 C10,0 40,0 70,20 C40,40 10,40 0,20 Z");
            leaf.getStyleClass().add("auth-leaf"); leaf.setRotate(i % 2 == 0 ? -30 : 25);
            leaf.setScaleX(1.4); leaf.setScaleY(1.4);
            leaf.layoutXProperty().bind(brand.widthProperty().multiply(i % 2 == 0 ? .17 : .66));
            leaf.layoutYProperty().bind(brand.heightProperty().multiply(.1 + i / 2 * .32)); leaves.getChildren().add(leaf);
        }
        SVGPath mark = new SVGPath(); mark.setContent("M0,36 C4,10 23,0 50,0 C48,28 28,48 0,36 Z M0,36 L38,9"); mark.getStyleClass().add("auth-mark");
        Label name = label("BalanSync", "auth-brand-title");
        Label subtitle = label("Accounting System", "auth-brand-text");
        Label tagline = label("Keep your books balanced, clear and always in sync.", "auth-brand-text"); tagline.setMaxWidth(280);
        VBox words = new VBox(10, mark, name, subtitle, tagline); words.setAlignment(Pos.CENTER); words.getStyleClass().add("auth-brand-words");
        brand.getChildren().addAll(leaves, words);
        var clip = new javafx.scene.shape.Rectangle(); clip.widthProperty().bind(brand.widthProperty()); clip.heightProperty().bind(brand.heightProperty()); brand.setClip(clip);
        form.setMaxWidth(480); form.setMinWidth(0);
        widthProperty().addListener((o,b,a) -> arrange(a.doubleValue())); arrange(0);
    }
    private void arrange(double width) {
        boolean nextWide = width >= 700;
        if (!getChildren().isEmpty() && wide == nextWide) return;
        wide = nextWide; getChildren().clear(); getColumnConstraints().clear();
        if (wide) {
            ColumnConstraints left = new ColumnConstraints(); left.setPercentWidth(42); left.setMinWidth(0);
            ColumnConstraints right = new ColumnConstraints(); right.setPercentWidth(58); right.setMinWidth(0);
            getColumnConstraints().addAll(left,right); add(brand,0,0); add(form,1,0);
            brand.setMinHeight(460); brand.setMaxHeight(Double.MAX_VALUE);
        } else {
            ColumnConstraints col = new ColumnConstraints(); col.setPercentWidth(100); col.setMinWidth(0); getColumnConstraints().add(col);
            add(brand,0,0); add(form,0,1); brand.setMinHeight(220); brand.setMaxHeight(220);
        }
        setHalignment(form, javafx.geometry.HPos.CENTER); setValignment(form, javafx.geometry.VPos.CENTER);
    }
    private static Label label(String text, String style) {
        Label label = new Label(text); label.setWrapText(true); label.setMinWidth(0); label.setMinHeight(Region.USE_PREF_SIZE);
        label.setTextAlignment(javafx.scene.text.TextAlignment.CENTER); label.getStyleClass().add(style); return label;
    }
}
