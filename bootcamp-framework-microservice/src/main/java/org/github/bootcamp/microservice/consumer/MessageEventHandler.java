package org.github.bootcamp.microservice.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.github.bootcamp.dto.MessageEvent;
import org.springframework.stereotype.Component;

/**
 * The one place both message queues hand a {@link MessageEvent} to, so the Kafka and RocketMQ
 * listeners differ only in how a failure is retried, not in what counts as a failure.
 *
 * <p>Contract for callers: every exception is rethrown. Swallowing it (log and return) tells
 * RocketMQ the message was consumed and tells Kafka to commit past it, so a message that could not
 * be handled disappears without reaching a dead-letter queue. {@link MessageParseException} marks
 * the one failure that retrying cannot fix.
 *
 * @author zhuling
 */
@Slf4j
@Component
public class MessageEventHandler {

  @Resource private ObjectMapper objectMapper;
  @Resource private ConsumeProbe probe;

  /**
   * @param mq which queue delivered it, for the log line
   * @param source where it came from (topic, partition or queue, offset), for the log line
   * @param raw the message value as sent
   */
  public void consume(String mq, String source, String raw) {
    probe.before(mq, source, raw);
    try {
      var event = parse(raw);
      probe.check(event);
      log.info("Received via {} [{}] at {}: {}", mq, event.topic(), event.timestamp(), event.body());
      probe.after(mq, source, raw, null);
    } catch (RuntimeException e) {
      probe.after(mq, source, raw, e);
      throw e;
    }
  }

  private MessageEvent parse(String raw) {
    try {
      var event = objectMapper.readValue(raw, MessageEvent.class);
      if (event.topic() == null) {
        throw new MessageParseException("MessageEvent without a topic: " + raw, null);
      }
      return event;
    } catch (com.fasterxml.jackson.core.JacksonException e) {
      throw new MessageParseException("Not a MessageEvent: " + raw, e);
    }
  }
}
