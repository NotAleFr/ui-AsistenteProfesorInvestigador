package mx.unison.assistant.ui.common;

import java.awt.*;
import javax.swing.*;

public class StatusBadge extends JLabel {

    Color pillBackground;
    Color pillBorder;

    public StatusBadge(String text, Color background, Color foreground) {
        super(text);
        this.pillBackground = background;

        setForeground(foreground);
        setOpaque(false);
        setHorizontalAlignment(SwingConstants.CENTER);
        setBorder(BorderFactory.createEmptyBorder(4, 12, 4, 12));
        putClientProperty("FlatLaf.style", "font: semibold, size: 12");
    }

    public static StatusBadge forStatus(String status) {
        if ("Entregado".equalsIgnoreCase(status)) {
            return withThemePalette(status, "Status.delivered");
        }
        if ("Pendiente".equalsIgnoreCase(status)) {
            return withThemePalette(status, "Status.pending");
        }
        return withThemePalette(status, "Status.inProgress");
    }

    public static StatusBadge forFiles(int count) {
        if (count > 0) {
            return withThemePalette("Sí (" + count + ")", "Status.delivered");
        }
        return withThemePalette("Sin archivos", "Status.inProgress");
    }

    private static StatusBadge withThemePalette(String text, String colorKeyPrefix) {
        return new StatusBadge(
            text,
            UIManager.getColor(colorKeyPrefix + ".background"),
            UIManager.getColor(colorKeyPrefix + ".foreground")
        );
    }

    // Cambia texto y colores; lee <prefijo>.background, .foreground y .borderColor (opcional) del tema
    public void showPalette(String text, String colorKeyPrefix) {
        setText(text);
        pillBackground = UIManager.getColor(colorKeyPrefix + ".background");
        pillBorder = UIManager.getColor(colorKeyPrefix + ".borderColor");
        setForeground(UIManager.getColor(colorKeyPrefix + ".foreground"));
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int arc = getHeight();
        if (pillBackground != null) {
            g2.setColor(pillBackground);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
        }
        if (pillBorder != null) {
            g2.setColor(pillBorder);
            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc);
        }
        g2.dispose();
        super.paintComponent(g);
    }
}
