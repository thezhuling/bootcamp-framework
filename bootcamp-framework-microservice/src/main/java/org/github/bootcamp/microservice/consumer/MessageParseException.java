package org.github.bootcamp.microservice.consumer;

/**
 * The message value is not a {@code MessageEvent}. Retrying cannot fix that, so the Kafka error
 * handler sends it to the dead-letter topic on the first failure instead of backing off.
 *
 * @author zhuling
 */
public class MessageParseException extends RuntimeException {

  public MessageParseException(String message, Throwable cause) {
    super(message, cause);
  }
}
