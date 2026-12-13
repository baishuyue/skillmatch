package com.dgut.skillmatch.ui.component;

import javafx.geometry.Rectangle2D;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

import java.util.Objects;

/** 登录插画和首页横幅。不同纵横比下始终保留人物或海岸线。 */
public final class DepartureArt extends StackPane {
    private static final Image ART = new Image(Objects.requireNonNull(
            DepartureArt.class.getResource("/art/departure.jpg")).toExternalForm());
    private static final class Horizon {
        static final Image IMAGE = new Image(Objects.requireNonNull(
                DepartureArt.class.getResource("/art/horizon.jpg")).toExternalForm());
    }
    private final ImageView art;

    static Image illustration(boolean character) {
        return character ? ART : Horizon.IMAGE;
    }

    public static DepartureArt horizon() {
        return new DepartureArt(Horizon.IMAGE);
    }

    public DepartureArt() {
        this(ART);
    }

    private DepartureArt(Image image) {
        art = new ImageView(image);
        art.setMouseTransparent(true);
        art.setManaged(false);
        getChildren().add(art);
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        Image image = art.getImage();
        double scale = Math.max(getWidth() / image.getWidth(), getHeight() / image.getHeight());
        double width = getWidth() / scale;
        double height = getHeight() / scale;
        double x = image == ART
                ? Math.max(0, Math.min(image.getWidth() - width, image.getWidth() * .405 - width / 2))
                : (image.getWidth() - width) / 2;
        double y = (image.getHeight() - height) * (image == ART ? .5 : .39);
        art.setViewport(new Rectangle2D(x, y, width, height));
        art.setFitWidth(getWidth());
        art.setFitHeight(getHeight());
    }
}
