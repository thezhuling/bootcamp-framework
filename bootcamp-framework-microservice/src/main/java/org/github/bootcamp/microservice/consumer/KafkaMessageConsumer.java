package org.github.bootcamp.microservice.consumer;

import jakarta.annotation.Resource;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Kafka consumer for {@code MessageEvent} payloads: one record per call, blocking retries.
 *
 * <p>Failures are rethrown to the container's error handler ({@code KafkaErrorHandlingConfiguration}):
 * the record is retried in place, and while it backs off the listener thread delivers nothing else,
 * from any of the partitions it reads (with the default {@code concurrency} of 1, that is all of
 * them). Order within a key is kept; the price is that one bad record stalls the thread for the
 * whole back-off. Exhausted records go to {@code <topic>-dlt}.
 *
 * <p>{@code bootcamp.kafka.listener=retry-topic} swaps this for {@link KafkaRetryTopicConsumer},
 * which does not stall the partition but lets later records of the same key overtake a failed one.
 *
 * @author zhuling
 */
@Component
@ConditionalOnProperty(
    name = "bootcamp.kafka.listener",
    havingValue = "standard",
    matchIfMissing = true)
public class KafkaMessageConsumer {

  @Resource private MessageEventHandler handler;

  @KafkaListener(
      id = "bootcamp-kafka",
      topics = "${bootcamp.kafka.topic:bootcamp-framework-kafka}",
      groupId = "${bootcamp.kafka.group:bootcamp-framework-consumer}")
  public void onMessage(ConsumerRecord<String, String> record) {
    handler.consume("kafka", source(record), record.value());
  }

  /** {@code topic-partition@offset key=k}, for log lines. */
  public static String source(ConsumerRecord<?, ?> r) {
    return r.topic() + "-" + r.partition() + "@" + r.offset() + " key=" + r.key();
  }
}
