package uz.engageflow.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Worker process: outbox publisher, message dispatch, sweeps and receipt matching
 * ({@code jobs.DeliveryJobs}). It scales
 * independently of the API and only talks HTTP for actuator health/metrics.
 */
@SpringBootApplication(scanBasePackages = "uz.engageflow")
@EnableScheduling
public class EngageFlowWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(EngageFlowWorkerApplication.class, args);
    }
}
