package org.github.bootcamp.producer.message;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.annotation.Resource;
import java.time.Instant;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.github.bootcamp.dto.MessageEvent;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/**
 * Publishes {@link MessageEvent}s to Kafka or RocketMQ in the same JSON shape, so the consumers in
 * the microservice parse both the same way.
 *
 * <p>The value is serialised here (Jackson 2 with the java.time module, ISO timestamps) and sent as
 * a plain string: Kafka uses {@code StringSerializer}. A JSON serializer on the Kafka side would
 * quote an already-serialised string a second time and add a type header the consumer does not
 * need.
 *
 * <p>Both sends wait for the broker's answer. For Kafka the wait needs no timeout of its own: the
 * future always completes within {@code delivery.timeout.ms}. A shorter application-side timeout
 * followed by a resend can write the same record twice, because the first attempt is still in
 * flight.
 *
 * @author zhuling
 */
@Component
public class EventPublisher {

  private static final ObjectMapper MAPPER =
      new ObjectMapper()
          .findAndRegisterModules()
          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

  @Resource private KafkaTemplate<String, String> kafkaTemplate;
  @Resource private RocketMQTemplate rocketMQTemplate;

  public static String json(String topic, String body) {
    try {
      return MAPPER.writeValueAsString(new MessageEvent(topic, body, Instant.now()));
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Sends {@code value} as is and returns {@code partition@offset}. */
  public String sendKafkaRaw(String topic, String key, String value) {
    var result = kafkaTemplate.send(topic, key, value).join();
    return result.getRecordMetadata().partition() + "@" + result.getRecordMetadata().offset();
  }

  /**
   * Sends {@code value} as is and returns {@code queue@offset}. With {@code orderly}, the key picks
   * the queue so messages with the same key stay in order; otherwise queues are taken in turn and
   * an orderly consumer cannot restore the order.
   */
  public String sendRocketMqRaw(String topic, String key, String value, boolean orderly) {
    var message = MessageBuilder.withPayload(value).setHeader(RocketMQHeaders.KEYS, key).build();
    SendResult result =
        orderly
            ? rocketMQTemplate.syncSendOrderly(topic, message, key)
            : rocketMQTemplate.syncSend(topic, message);
    return result.getMessageQueue().getQueueId() + "@" + result.getQueueOffset();
  }
}
