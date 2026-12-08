package org.github.bootcamp.microservice.consumer;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.stereotype.Component;

/**
 * Non-blocking alternative to {@link KafkaMessageConsumer}, enabled with {@code
 * bootcamp.kafka.listener=retry-topic}. This is the Kafka counterpart of RocketMQ's retry queue.
 *
 * <p>A failed record is forwarded to {@code <topic>-retry-<delay>} and the main topic keeps moving.
 * The delays (10 s, 30 s, 60 s) mirror RocketMQ's first three delay levels. After four attempts the
 * record lands in {@code <topic>-dlt}; a value that cannot be parsed goes there on the first
 * failure. Trade-off: later records with the same key are processed before the failed one.
 *
 * <p>The retry topics are created on startup ({@code @RetryableTopic} default) with the broker's
 * default partition count.
 *
 * @author zhuling
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "bootcamp.kafka.listener", havingValue = "retry-topic")
public class KafkaRetryTopicConsumer {

  @Resource private MessageEventHandler handler;

  @RetryableTopic(
      attempts = "4",
      backOff = @BackOff(delay = 10_000, multiplier = 3.0, maxDelay = 60_000),
      exclude = MessageParseException.class,
      traversingCauses = "true")
  @KafkaListener(
      id = "bootcamp-kafka-retry-topic",
      topics = "${bootcamp.kafka.topic:bootcamp-framework-kafka}",
      groupId = "${bootcamp.kafka.group:bootcamp-framework-consumer}")
  public void onMessage(ConsumerRecord<String, String> record) {
    handler.consume("kafka-retry-topic", KafkaMessageConsumer.source(record), record.value());
  }

  @DltHandler
  public void onDeadLetter(ConsumerRecord<String, String> record) {
    log.error("Dead-lettered {}: {}", KafkaMessageConsumer.source(record), record.value());
  }
}
