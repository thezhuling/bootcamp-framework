package org.github.bootcamp.producer.api;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.github.bootcamp.producer.message.EventPublisher;
import org.github.bootcamp.producer.message.MessageQueueProducer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author zhuling
 */
@RestController
@RequestMapping("message")
@Slf4j
public class MessageController {
  @Resource private MessageQueueProducer messageQueueProducer;
  @Resource private EventPublisher eventPublisher;

  @Value("${bootcamp.kafka.topic:bootcamp-framework-kafka}")
  private String kafkaTopic;

  @Value("${bootcamp.rocketmq.topic:bootcamp-framework-topic}")
  private String rocketMqTopic;

  @GetMapping("send")
  private ResponseEntity<String> sendMessage() {
    messageQueueProducer.sendMessage();
    return ResponseEntity.ok("success");
  }

  /** Publishes a {@code MessageEvent} to Kafka; the microservice's Kafka listener consumes it. */
  @PostMapping("kafka-send")
  public ResponseEntity<String> kafkaSend(
      @RequestParam("message") String message,
      @RequestParam(value = "key", required = false) String key) {
    return ResponseEntity.ok(
        eventPublisher.sendKafkaRaw(kafkaTopic, key, EventPublisher.json(kafkaTopic, message)));
  }

  /** Publishes the same {@code MessageEvent} to RocketMQ, for the RocketMQ listener. */
  @PostMapping("rocketmq-send")
  public ResponseEntity<String> rocketMqSend(
      @RequestParam("message") String message,
      @RequestParam(value = "key", required = false) String key) {
    return ResponseEntity.ok(
        eventPublisher.sendRocketMqRaw(
            rocketMqTopic, key, EventPublisher.json(rocketMqTopic, message), false));
  }
}
