package uz.engageflow.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Worker process. Phase 2 adds the outbox publisher and channel dispatch here; it scales
 * independently of the API and only talks HTTP for actuator health/metrics.
 */
@SpringBootApplication(scanBasePackages = "uz.engageflow")
@EnableScheduling
public class EngageFlowWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(EngageFlowWorkerApplication.class, args);
    }
}
