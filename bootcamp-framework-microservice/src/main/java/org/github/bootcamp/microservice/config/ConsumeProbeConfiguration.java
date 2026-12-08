package org.github.bootcamp.microservice.config;

import org.github.bootcamp.microservice.consumer.ConsumeProbe;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Supplies the no-op {@link ConsumeProbe} unless a profile brings its own.
 *
 * @author zhuling
 */
@Configuration
public class ConsumeProbeConfiguration {

  @Bean
  @ConditionalOnMissingBean
  public ConsumeProbe consumeProbe() {
    return new ConsumeProbe() {};
  }
}
