package com.dreamspace.admin.operations;

import com.dreamspace.shared.operations.ServiceInstanceMetricsCollector;
import org.springframework.stereotype.Component;

/** Compatibility bean for the existing admin snapshot contract; all services use the same collector. */
@Component
public final class InstanceMetricsCollector extends ServiceInstanceMetricsCollector {
  public InstanceMetricsCollector() { super("admin-api"); }
}
