package org.github.bootcamp.microservice.consumer;

import org.github.bootcamp.dto.MessageEvent;

/**
 * Hook around every consumed message. The default does nothing; the {@code lab} profile replaces
 * it with one that records each attempt and injects failures (see {@code lab.LabConsumeProbe}).
 *
 * @author zhuling
 */
public interface ConsumeProbe {

  /** Called before the value is parsed. */
  default void before(String mq, String source, String raw) {}

  /** Called with the parsed event; throwing here fails the message like a real handler would. */
  default void check(MessageEvent event) {}

  /** Called once the attempt is over; {@code failure} is null when it succeeded. */
  default void after(String mq, String source, String raw, RuntimeException failure) {}
}
