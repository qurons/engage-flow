package uz.engageflow.api.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uz.engageflow.kernel.PublicIds;

@Configuration(proxyBeanMethods = false)
public class CoreConfig {

    /** Single injectable clock so tests can use a deterministic time (test strategy section 3). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PublicIds publicIds(Clock clock) {
        return new PublicIds(clock);
    }
}
