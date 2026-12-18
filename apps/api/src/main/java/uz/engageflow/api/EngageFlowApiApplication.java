package uz.engageflow.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "uz.engageflow")
public class EngageFlowApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(EngageFlowApiApplication.class, args);
    }
}
