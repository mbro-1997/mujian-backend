package com.mujian.backend.simulation;

import com.mujian.backend.infrastructure.map.RouteGateway;
import java.time.Clock;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("test")
public class SimulatedRoutes implements RouteGateway {
  private final Clock clock;

  public SimulatedRoutes(Clock clock) {
    this.clock = clock;
  }

  public Point geocode(String address) {
    int offset = Math.floorMod(address.strip().hashCode(), 90000);
    return new Point("31." + (200000 + offset), "121." + (400000 + offset), "310100", "310101");
  }

  public Route driving(Point from, Point to) {
    int meters =
        from.equals(to) ? 0 : 5000 + Math.floorMod(31 * from.hashCode() + to.hashCode(), 25000);
    return new Route(from, to, meters, clock.instant());
  }
}
