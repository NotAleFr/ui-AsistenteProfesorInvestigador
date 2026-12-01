package mx.unison.assistant.ui.frame;

import java.awt.*;
import java.sql.SQLException;
import javax.swing.*;

import mx.unison.assistant.model.AlertaItem;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.ui.common.Ui;
import mx.unison.assistant.ui.views.*;

public class MainWindow {
    
    JFrame frame;
    Sidebar sidebar;
    CardLayout cards = new CardLayout();
    JPanel content = new JPanel(cards);
    PlanAcademicoView planView;
    SeguimientoView seguimientoView;
    ReportesView reportesView;
    AlertasPanel alertasPanel;
    JLayeredPane centerLayers = new JLayeredPane() {
        @Override
        public void doLayout() {
            layoutCenterLayers();
        }
    };
    final AppServices services;

    public MainWindow(AppServices services) {
        
        this.services = services;
        frame = new JFrame("Asistente Profesor-Investigador");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        planView = new PlanAcademicoView(services);
        seguimientoView = new SeguimientoView(services);
        reportesView = new ReportesView(services);
        AjustesView ajustesView = new AjustesView(services);

        content.add(planView, Section.ACADEMIC_PLAN.name());
        content.add(seguimientoView, Section.TRACKING.name());
        content.add(reportesView, Section.REPORTS.name());
        content.add(ajustesView, Section.SETTINGS.name());

        sidebar = new Sidebar(this::showSection, this::toggleAlerts);
        refreshAcademicName();
        alertasPanel = new AlertasPanel(
            services,
            () -> toggleAlerts(),
            alertItem -> openAlert(alertItem),
            count -> sidebar.setAlertCount(count)
        );
        alertasPanel.setVisible(false);

        planView.setOnDataChanged(() -> {
            seguimientoView.reload();
            reportesView.reload();
            alertasPanel.refresh();
        });
        // Plan Académico también se recarga para no editar después una copia vieja del registro
        seguimientoView.setOnDataChanged(() -> {
            planView.reload();
            reportesView.reload();
            alertasPanel.refresh();
        });
        ajustesView.setOnDataChanged(() -> {
            refreshAcademicName();
            planView.reload();
            seguimientoView.reload();
            reportesView.reload();
            alertasPanel.refresh();
        });

        // Usamos JLayeredPane para que la bandeja de alertas flote encima de la pantalla actual
        centerLayers.add(content, JLayeredPane.DEFAULT_LAYER);
        centerLayers.add(alertasPanel, JLayeredPane.PALETTE_LAYER);

        frame.add(sidebar, BorderLayout.WEST);
        frame.add(centerLayers, BorderLayout.CENTER);

        frame.setSize(1280, 720);
        frame.setMinimumSize(new Dimension(1024, 640));
        frame.setLocationRelativeTo(null);
    }

    private void refreshAcademicName() {
        try {
            sidebar.setAcademicName(services.auth.getAcademicName());
        } catch (SQLException failure) {
            JOptionPane.showMessageDialog(frame, "No se pudo cargar el nombre de la cuenta local.", "Cuenta local",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void layoutCenterLayers() {
        int width = centerLayers.getWidth();
        int height = centerLayers.getHeight();
        int alertsWidth = UIManager.getInt("Alertas.width");
        content.setBounds(0, 0, width, height);
        content.validate();
        alertasPanel.setBounds(0, 0, alertsWidth, height);
        alertasPanel.validate();
    }

    public void show() {
        frame.setVisible(true);
        layoutCenterLayers();
        SwingUtilities.invokeLater(() -> alertasPanel.showStartupReminders(
            frame,
            evidencia -> {
                showSection(Section.TRACKING);
                seguimientoView.openEvidenceById(evidencia.getIdEvidencia());
            },
            () -> showSection(Section.TRACKING)
        ));
    }

    public void showSection(Section section) {
        cards.show(content, section.name());
        sidebar.selectSection(section);
        if (alertasPanel.isVisible()) {
            alertasPanel.setVisible(false);
            sidebar.setAlertsSelected(false);
        }
    }

    public void toggleAlerts() {
        boolean nextVisible = !alertasPanel.isVisible();
        if (nextVisible) {
            alertasPanel.refresh();
            layoutCenterLayers();
        }
        alertasPanel.setVisible(nextVisible);
        sidebar.setAlertsSelected(nextVisible);
    }

    private void openAlert(AlertaItem alertItem) {
        alertasPanel.setVisible(false);
        sidebar.setAlertsSelected(false);

        if (alertItem.planActivo()) {
            showSection(Section.TRACKING);
            seguimientoView.openEvidenceById(alertItem.idEvidencia());
        } else {
            showSection(Section.ACADEMIC_PLAN);
            planView.selectPlanById(alertItem.idPlanAcademico());
            Ui.info(frame, "Plan borrador", "Esta evidencia pertenece a un plan borrador. Da de alta el plan para darle seguimiento.");
        }
    }

    public JFrame getFrame() {
        return frame;
    }
}
