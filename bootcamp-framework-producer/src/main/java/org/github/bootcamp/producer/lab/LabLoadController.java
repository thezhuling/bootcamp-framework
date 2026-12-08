package org.github.bootcamp.producer.lab;

import jakarta.annotation.Resource;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.github.bootcamp.producer.message.EventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code lab} profile only: sends a numbered stream of events at a fixed rate, with chosen
 * sequence numbers marked as failing messages, to compare how Kafka and RocketMQ retry them.
 *
 * <p>Body of message {@code seq}: {@code seq=<seq>;key=k<seq % keys>;kind=<kind>}, wrapped in a
 * {@code MessageEvent}, except kind {@code parse}, which is sent as the bare string so the consumer
 * cannot parse it. {@code kinds} is a comma-separated list of {@code seq:kind}. Sequence
 * numbers from {@code hotFrom} to {@code hotTo} share key {@code hot}, to watch ordering within one
 * key.
 *
 * <p>One line per send on logger {@code lab}: {@code send t=<epoch ms> mq=… seq=… key=… kind=… at=…}.
 *
 * @author zhuling
 */
@RestController
@RequestMapping("lab")
@Profile("lab")
public class LabLoadController {

  private static final Logger LAB = LoggerFactory.getLogger("lab");

  @Resource private EventPublisher publisher;

  private final AtomicReference<String> state = new AtomicReference<>("idle");

  @PostMapping("load")
  public ResponseEntity<String> load(
      @RequestParam("mq") String mq,
      @RequestParam("topic") String topic,
      @RequestParam("count") int count,
      @RequestParam(value = "rate", defaultValue = "50") int rate,
      @RequestParam(value = "keys", defaultValue = "20") int keys,
      @RequestParam(value = "kinds", defaultValue = "") String kinds,
      @RequestParam(value = "hotFrom", defaultValue = "-1") long hotFrom,
      @RequestParam(value = "hotTo", defaultValue = "-1") long hotTo,
      @RequestParam(value = "orderly", defaultValue = "false") boolean orderly) {
    if ("running".equals(state.getAndSet("running"))) {
      return ResponseEntity.status(409).body("running");
    }
    Map<Long, String> kindOf = new HashMap<>();
    for (var part : kinds.split(",")) {
      if (part.contains(":")) {
        var kv = part.split(":");
        kindOf.put(Long.parseLong(kv[0].trim()), kv[1].trim());
      }
    }
    Thread.ofVirtual()
        .name("lab-load")
        .start(
            () -> {
              long intervalNanos = 1_000_000_000L / rate;
              long next = System.nanoTime();
              int failed = 0;
              for (long seq = 0; seq < count; seq++) {
                LockSupport.parkNanos(next - System.nanoTime());
                next += intervalNanos;
                String kind = kindOf.getOrDefault(seq, "ok");
                String key = (seq >= hotFrom && seq <= hotTo) ? "hot" : "k" + (seq % keys);
                String body = "seq=" + seq + ";key=" + key + ";kind=" + kind;
                String value = "parse".equals(kind) ? body : EventPublisher.json(topic, body);
                try {
                  String at =
                      "kafka".equals(mq)
                          ? publisher.sendKafkaRaw(topic, key, value)
                          : publisher.sendRocketMqRaw(topic, key, value, orderly);
                  LAB.info(
                      "send t={} mq={} seq={} key={} kind={} at={}",
                      System.currentTimeMillis(), mq, seq, key, kind, at);
                } catch (RuntimeException e) {
                  failed++;
                  LAB.info(
                      "send t={} mq={} seq={} key={} kind={} at=FAILED {}",
                      System.currentTimeMillis(), mq, seq, key, kind, e.toString());
                }
              }
              state.set("done sent=" + count + " failed=" + failed);
            });
    return ResponseEntity.ok("started");
  }

  @GetMapping("load")
  public ResponseEntity<String> status() {
    return ResponseEntity.ok(state.get());
  }
}
