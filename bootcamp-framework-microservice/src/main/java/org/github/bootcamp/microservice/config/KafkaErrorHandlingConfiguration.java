package org.github.bootcamp.microservice.config;

import java.util.HashMap;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.github.bootcamp.microservice.consumer.MessageParseException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.kafka.autoconfigure.KafkaConfigBuilder;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * How a failing Kafka record is retried.
 *
 * <p>Without a {@link CommonErrorHandler} bean, spring-kafka retries a failing record ten times with
 * no pause and then logs it and commits past it: no dead-letter topic, and a downstream outage
 * longer than a few milliseconds loses data. This configuration replaces that with:
 *
 * <ul>
 *   <li>{@link MessageParseException}: not retried, straight to {@code <topic>-dlt};
 *   <li>anything else: {@code bootcamp.kafka.retry.attempts} more tries, {@code
 *       bootcamp.kafka.retry.interval} apart (default 3 x 5 s), then {@code <topic>-dlt}
 *       (spring-kafka 4.x default name; 2.x used {@code <topic>.DLT}). {@code @RetryableTopic} uses
 *       the same name, so both listener modes share one dead-letter topic.
 * </ul>
 *
 * <p>An outage that outlasts the retries (15 s by default) sends records to the dead-letter topic,
 * which then have to be replayed. Raise the retries, or use {@code bootcamp.kafka.listener=retry-topic}
 * if the listener must not stall meanwhile: blocking retries stop the whole listener thread, every
 * partition it reads.
 *
 * <p>Dead letters go to the same partition number as the original when the dead-letter topic has
 * it (otherwise the producer picks one and a WARN is logged), so create {@code <topic>-dlt} up
 * front with the same partition count ({@code init-kafka.sh} does). If it is missing and the broker
 * does not auto-create topics, each dead letter blocks for {@code max.block.ms} and fails. They are sent with
 * their own producer: a long {@code linger.ms} on the application's producer would otherwise be paid
 * once per dead letter, with the consumer not polling meanwhile.
 *
 * <p>{@code bootcamp.kafka.error-handling=framework-default} removes the handler again, to see the
 * spring-kafka default for comparison.
 *
 * @author zhuling
 */
@Configuration
public class KafkaErrorHandlingConfiguration {

  @Configuration
  @ConditionalOnProperty(
      name = "bootcamp.kafka.listener",
      havingValue = "standard",
      matchIfMissing = true)
  static class Blocking implements DisposableBean {

    private DefaultKafkaProducerFactory<String, String> deadLetterProducerFactory;

    @Bean
    @ConditionalOnProperty(
        name = "bootcamp.kafka.error-handling",
        havingValue = "dead-letter",
        matchIfMissing = true)
    CommonErrorHandler kafkaErrorHandler(
        KafkaProperties properties,
        @Value("${bootcamp.kafka.retry.interval:5s}") java.time.Duration interval,
        @Value("${bootcamp.kafka.retry.attempts:3}") long attempts) {
      var producerConfig = new HashMap<>(KafkaConfigBuilder.of(properties).producer().build());
      producerConfig.put(ProducerConfig.LINGER_MS_CONFIG, 5);
      deadLetterProducerFactory = new DefaultKafkaProducerFactory<>(producerConfig);
      var recoverer = new DeadLetterPublishingRecoverer(new KafkaTemplate<>(deadLetterProducerFactory));
      var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(interval.toMillis(), attempts));
      handler.addNotRetryableExceptions(MessageParseException.class);
      return handler;
    }

    @Override
    public void destroy() {
      if (deadLetterProducerFactory != null) {
        deadLetterProducerFactory.destroy();
      }
    }
  }

  /** Infrastructure for {@code KafkaRetryTopicConsumer}. */
  @Configuration
  @EnableKafkaRetryTopic
  @ConditionalOnProperty(name = "bootcamp.kafka.listener", havingValue = "retry-topic")
  static class RetryTopic {

    /** Retry topics need a scheduler; Boot only provides one when scheduling is enabled. */
    @Bean
    ThreadPoolTaskScheduler kafkaRetryTopicScheduler() {
      var scheduler = new ThreadPoolTaskScheduler();
      scheduler.setThreadNamePrefix("kafka-retry-topic-");
      return scheduler;
    }
  }
}
