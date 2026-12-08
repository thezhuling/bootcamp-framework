package org.github.bootcamp.microservice.lab;

import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.ConsumeMode;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.github.bootcamp.microservice.consumer.BootcampFrameworkConsumer;
import org.github.bootcamp.microservice.consumer.MessageEventHandler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * {@code lab} profile only: RocketMQ listeners that reproduce the defaults the standard {@link
 * BootcampFrameworkConsumer} avoids. Pick one with {@code bootcamp.rocketmq.listener}.
 *
 * <ul>
 *   <li>{@code swallow}: logs a failure and returns, as this service did before; the message counts
 *       as consumed and is never retried.
 *   <li>{@code default-retries}: rethrows with {@code maxReconsumeTimes} left at -1 (16 in concurrent
 *       mode).
 *   <li>{@code orderly-default}: orderly mode, {@code maxReconsumeTimes} left at -1 (unlimited in
 *       orderly mode).
 *   <li>{@code orderly}: orderly mode, three redeliveries.
 * </ul>
 *
 * @author zhuling
 */
public final class LabRocketMqConsumers {

  private LabRocketMqConsumers() {}

  private static String body(MessageExt m) {
    return new String(m.getBody(), StandardCharsets.UTF_8);
  }

  @Slf4j
  @Component
  @Profile("lab")
  @ConditionalOnProperty(name = "bootcamp.rocketmq.listener", havingValue = "swallow")
  @RocketMQMessageListener(
      topic = "${bootcamp.rocketmq.topic}",
      consumerGroup = "${bootcamp.rocketmq.group}")
  public static class Swallow implements RocketMQListener<MessageExt> {
    @Resource private MessageEventHandler handler;

    @Override
    public void onMessage(MessageExt m) {
      try {
        handler.consume("rocketmq-swallow", BootcampFrameworkConsumer.source(m), body(m));
      } catch (Exception e) {
        log.warn("Failed to handle message, raw: {}", body(m), e);
      }
    }
  }

  @Component
  @Profile("lab")
  @ConditionalOnProperty(name = "bootcamp.rocketmq.listener", havingValue = "default-retries")
  @RocketMQMessageListener(
      topic = "${bootcamp.rocketmq.topic}",
      consumerGroup = "${bootcamp.rocketmq.group}")
  public static class DefaultRetries implements RocketMQListener<MessageExt> {
    @Resource private MessageEventHandler handler;

    @Override
    public void onMessage(MessageExt m) {
      handler.consume("rocketmq-default", BootcampFrameworkConsumer.source(m), body(m));
    }
  }

  @Component
  @Profile("lab")
  @ConditionalOnProperty(name = "bootcamp.rocketmq.listener", havingValue = "orderly-default")
  @RocketMQMessageListener(
      topic = "${bootcamp.rocketmq.topic}",
      consumerGroup = "${bootcamp.rocketmq.group}",
      consumeMode = ConsumeMode.ORDERLY)
  public static class OrderlyDefault implements RocketMQListener<MessageExt> {
    @Resource private MessageEventHandler handler;

    @Override
    public void onMessage(MessageExt m) {
      handler.consume("rocketmq-orderly-default", BootcampFrameworkConsumer.source(m), body(m));
    }
  }

  @Component
  @Profile("lab")
  @ConditionalOnProperty(name = "bootcamp.rocketmq.listener", havingValue = "orderly")
  @RocketMQMessageListener(
      topic = "${bootcamp.rocketmq.topic}",
      consumerGroup = "${bootcamp.rocketmq.group}",
      consumeMode = ConsumeMode.ORDERLY,
      maxReconsumeTimes = 3)
  public static class Orderly implements RocketMQListener<MessageExt> {
    @Resource private MessageEventHandler handler;

    @Override
    public void onMessage(MessageExt m) {
      handler.consume("rocketmq-orderly", BootcampFrameworkConsumer.source(m), body(m));
    }
  }
}
