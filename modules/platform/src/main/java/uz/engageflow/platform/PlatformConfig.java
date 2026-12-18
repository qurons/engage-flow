package uz.engageflow.platform;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uz.engageflow.kernel.PublicIds;

@Configuration(proxyBeanMethods = false)
public class PlatformConfig {

    /** Single injectable clock so tests can use a deterministic time (test strategy section 3). */
    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PublicIds publicIds(Clock clock) {
        return new PublicIds(clock);
    }
}
