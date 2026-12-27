package ua.alert.backend.config;

import org.springframework.boot.context.event.ApplicationFailedEvent;
import org.springframework.context.ApplicationListener;
import ua.alert.backend.service.AdminAlertEmailService;

/**
 * Fires before the Spring application context is ready when startup fails (e.g. bad .env,
 * port conflict, bean instantiation error) and sends an emergency alert email if configured.
 */
public class StartupFailureEmailListener implements ApplicationListener<ApplicationFailedEvent> {

    @Override
    public void onApplicationEvent(ApplicationFailedEvent event) {
        try {
            AdminAlertEmailService.sendStartupFailureEmailFromEnv(event.getException());
        } catch (Exception ignored) {
            // Never mask the original startup exception.
        }
    }
}
