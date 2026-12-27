package ua.alert.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import ua.alert.backend.config.StartupFailureEmailListener;

@SpringBootApplication
@EnableScheduling
public class AlertBackendApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(AlertBackendApplication.class);
        app.addListeners(new StartupFailureEmailListener());
        app.run(args);
    }
}
