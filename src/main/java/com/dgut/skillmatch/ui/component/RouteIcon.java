package com.dgut.skillmatch.ui.component;

import javafx.scene.layout.StackPane;
import javafx.scene.shape.SVGPath;

/** 原生路径图标，不依赖平台符号字体。 */
public final class RouteIcon extends StackPane {
    public RouteIcon(String route) {
        SVGPath path = new SVGPath();
        path.getStyleClass().add("route-icon");
        path.setContent(switch (route) {
            case "home" -> "M2 9 L10 2 L18 9 V18 H13 V12 H7 V18 H2 Z";
            case "admin-db" -> "M2 5 A8 3 0 1 0 18 5 A8 3 0 1 0 2 5 M2 5 V15 A8 3 0 0 0 18 15 V5 M2 10 A8 3 0 0 0 18 10";
            case "dashboard" -> "M2 18 H18 M4 14 V9 M10 14 V2 M16 14 V6";
            case "profile", "user-admin" -> "M6 6 A4 4 0 1 0 14 6 A4 4 0 1 0 6 6 M2 18 C2 10 18 10 18 18";
            case "skills" -> "M10 1 L18 7 L15 17 H5 L2 7 Z M10 1 V10 L15 17 M10 10 L2 7";
            case "projects" -> "M1 4 H8 L10 6 H19 V17 H1 Z M1 9 H19";
            case "experiences" -> "M2 8 L10 3 L18 8 L10 13 Z M3 12 V15 Q10 20 17 15 V12 M18 8 V13";
            case "certificates" -> "M4 7 A6 6 0 1 0 16 7 A6 6 0 1 0 4 7 M7 13 L6 19 L10 16 L14 19 L13 13";
            case "preference", "interest" -> "M10 18 C-6 8 5 -1 10 6 C15 -1 26 8 10 18 Z";
            case "jobs", "job-admin" -> "M2 6 H18 V17 H2 Z M7 6 V3 H13 V6 M2 10 Q10 13 18 10 M10 10 V13";
            case "applications" -> "M2 4 H18 V18 H2 Z M6 2 V6 M14 2 V6 M6 12 L9 15 L14 10";
            case "job-alerts" -> "M2 15 H18 Q16 13 16 7 A6 6 0 0 0 4 7 Q4 13 2 15 M8 18 H12";
            case "recommendation" -> "M2 10 L18 2 L12 18 L9 12 Z M9 12 L18 2";
            case "competitiveness" -> "M2 15 L7 9 L11 12 L18 4 M12 4 H18 V10";
            case "resume-analysis" -> "M2 8 A6 6 0 1 0 14 8 A6 6 0 1 0 2 8 M13 13 L18 18 M5 8 H11";
            case "resume-export" -> "M10 2 V13 L5 8 M10 13 L15 8 M2 13 V18 H18 V13";
            case "history" -> "M2 3 V8 H7 M2 8 A8 8 0 1 1 3 14 M10 6 V11 L13 13";
            case "path" -> "M2 18 V2 L17 5 L2 11 M9 16 H18";
            case "ai" -> "M9 2 Q9 10 1 10 Q9 10 9 18 Q9 10 17 10 Q9 10 9 2 Z M16 1 V6 M13.5 3.5 H18.5";
            default -> "M3 2 H17 V18 H3 Z M6 7 H14 M6 12 H11";
        });
        setMinSize(19, 19);
        setMaxSize(19, 19);
        setMouseTransparent(true);
        getChildren().add(path);
    }
}
