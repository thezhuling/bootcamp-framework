package org.github.bootcamp.microservice.consumer;

import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * RocketMQ consumer for {@code MessageEvent} payloads.
 *
 * <p>Failures are rethrown. The listener container turns an exception into {@code RECONSUME_LATER}:
 * the broker redelivers through {@code %RETRY%<group>} after 10 s, 30 s, 1 min, and after the last
 * attempt moves the message to {@code %DLQ%<group>} (one dead-letter queue per consumer group, not
 * per topic). Logging and returning instead counts as consumed, so the message would vanish.
 *
 * <p>{@code maxReconsumeTimes} is set explicitly: left at -1 it means 16 redeliveries spread over
 * hours in concurrent mode, and unlimited redeliveries (the queue never moves on) in orderly mode.
 * RocketMQ has no "do not retry this one" switch, so a value that cannot be parsed is redelivered
 * like any other failure before it reaches the dead-letter queue.
 *
 * <p>Set {@code bootcamp.rocketmq.listener} to something other than {@code standard} to replace this
 * listener (the {@code lab} profile has variants that reproduce the defaults).
 *
 * @author zhuling
 */
@Component
@ConditionalOnProperty(
    name = "bootcamp.rocketmq.listener",
    havingValue = "standard",
    matchIfMissing = true)
@RocketMQMessageListener(
    topic = "${bootcamp.rocketmq.topic:bootcamp-framework-topic}",
    consumerGroup = "${bootcamp.rocketmq.group:bootcamp-framework-consumer}",
    maxReconsumeTimes = 3)
public class BootcampFrameworkConsumer implements RocketMQListener<MessageExt> {

  @Resource private MessageEventHandler handler;

  @Override
  public void onMessage(MessageExt message) {
    handler.consume("rocketmq", source(message), new String(message.getBody(), StandardCharsets.UTF_8));
  }

  /** {@code topic/queue@offset msgId reconsume=n}, for log lines. */
  public static String source(MessageExt m) {
    return m.getTopic()
        + "/"
        + m.getQueueId()
        + "@"
        + m.getQueueOffset()
        + " msgId="
        + m.getMsgId()
        + " reconsume="
        + m.getReconsumeTimes();
  }
}
