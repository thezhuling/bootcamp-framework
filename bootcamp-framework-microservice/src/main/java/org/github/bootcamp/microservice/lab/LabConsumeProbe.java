package org.github.bootcamp.microservice.lab;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.github.bootcamp.dto.MessageEvent;
import org.github.bootcamp.microservice.consumer.ConsumeProbe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * {@code lab} profile only: records every consume attempt and injects failures, to compare how the
 * two message queues retry.
 *
 * <p>Message bodies the load generator sends look like {@code seq=12;key=k2;kind=biz}. The kind
 * decides what happens:
 *
 * <ul>
 *   <li>{@code biz}: always rejected ({@link BusinessRejectedException});
 *   <li>{@code failtwice}: the first two attempts fail ({@link DownstreamUnavailableException});
 *   <li>anything: fails while a downstream outage is switched on ({@link LabController});
 *   <li>{@code parse}: sent as a bare string rather than JSON, so parsing fails before we get here.
 * </ul>
 *
 * <p>One line per attempt on logger {@code lab}: {@code attempt t=<epoch ms> mq=… seq=… n=…
 * result=ok|fail:<exception> src=…}.
 *
 * @author zhuling
 */
@Component
@Profile("lab")
public class LabConsumeProbe implements ConsumeProbe {

  private static final Logger LAB = LoggerFactory.getLogger("lab");
  private static final Pattern SEQ = Pattern.compile("seq=(\\d+)");
  private static final Pattern KIND = Pattern.compile("kind=(\\w+)");

  private final Map<String, AtomicInteger> attempts = new ConcurrentHashMap<>();
  private final ThreadLocal<Integer> current = new ThreadLocal<>();
  private volatile long outageUntil;

  @Override
  public void before(String mq, String source, String raw) {
    current.set(attempts.computeIfAbsent(mq + "|" + raw, k -> new AtomicInteger()).incrementAndGet());
  }

  @Override
  public void check(MessageEvent event) {
    var kind = find(KIND, event.body());
    int n = current.get() == null ? 1 : current.get();
    if ("biz".equals(kind)) {
      throw new BusinessRejectedException("rejected by business rule: " + event.body());
    }
    if ("failtwice".equals(kind) && n <= 2) {
      throw new DownstreamUnavailableException("injected failure, attempt " + n);
    }
    if (System.currentTimeMillis() < outageUntil) {
      throw new DownstreamUnavailableException("downstream outage");
    }
  }

  @Override
  public void after(String mq, String source, String raw, RuntimeException failure) {
    String result = failure == null ? "ok" : "fail:" + failure.getClass().getSimpleName();
    LAB.info(
        "attempt t={} mq={} seq={} n={} result={} thread={} src={}",
        System.currentTimeMillis(),
        mq,
        find(SEQ, raw),
        current.get(),
        result,
        Thread.currentThread().getName(),
        source);
    current.remove();
  }

  void outageFor(long millis) {
    outageUntil = System.currentTimeMillis() + millis;
    LAB.info("outage t={} until={}", System.currentTimeMillis(), outageUntil);
  }

  void reset() {
    attempts.clear();
    outageUntil = 0;
  }

  private static String find(Pattern p, String s) {
    var m = p.matcher(s == null ? "" : s);
    return m.find() ? m.group(1) : "-";
  }

  /** A business rule rejects the message; retrying will not help. */
  public static class BusinessRejectedException extends RuntimeException {
    BusinessRejectedException(String message) {
      super(message);
    }
  }

  /** The downstream the handler depends on is unavailable; retrying later may help. */
  public static class DownstreamUnavailableException extends RuntimeException {
    DownstreamUnavailableException(String message) {
      super(message);
    }
  }
}
