package org.github.bootcamp.microservice.lab;

import jakarta.annotation.Resource;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code lab} profile only: switches for {@link LabConsumeProbe}. Requires a token like every other
 * endpoint.
 *
 * @author zhuling
 */
@RestController
@RequestMapping("lab")
@Profile("lab")
public class LabController {

  @Resource private LabConsumeProbe probe;

  /** Every message fails with a retryable error for the next {@code seconds}. */
  @PostMapping("outage")
  public ResponseEntity<String> outage(@RequestParam("seconds") long seconds) {
    probe.outageFor(seconds * 1000);
    return ResponseEntity.ok("outage " + seconds + "s");
  }

  /** Forget attempt counts and end any outage. */
  @PostMapping("reset")
  public ResponseEntity<String> reset() {
    probe.reset();
    return ResponseEntity.ok("reset");
  }
}
