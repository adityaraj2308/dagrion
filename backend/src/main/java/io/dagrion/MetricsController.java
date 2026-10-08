package io.dagrion;

import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{project}/metrics")
public class MetricsController {
  private final Access access;
  private final MetricsService metrics;

  public MetricsController(Access access, MetricsService metrics) {
    this.access = access;
    this.metrics = metrics;
  }

  @GetMapping
  public Object metrics(@PathVariable UUID project) {
    access.project(project);
    return metrics.collect(project);
  }
}
