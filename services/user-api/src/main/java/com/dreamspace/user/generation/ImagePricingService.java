package com.dreamspace.user.generation;

import java.time.OffsetDateTime;
import java.time.Clock;
import com.dreamspace.shared.credits.PricingWindow;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ImagePricingService {
  private final JdbcTemplate jdbc;
  private final Clock clock;
  @Autowired public ImagePricingService(JdbcTemplate jdbc) { this(jdbc,Clock.systemUTC()); }
  public ImagePricingService(JdbcTemplate jdbc,Clock clock) { this.jdbc = jdbc; this.clock=clock; }

  public Pricing current() {
    return read(false);
  }
  /** Called inside task creation's transaction: a concurrent price save waits for acceptance. */
  public Pricing currentForTask() { return read(true); }
  private Pricing read(boolean lock) {
    return jdbc.queryForObject("""
        select standard_2k_points,standard_4k_points,promo_2k_points,promo_4k_points,
               promo_starts_at,promo_ends_at,revision from image_pricing_config where singleton=true
        """+(lock?" for share":""), (rs, row) -> {
          int standard2k = rs.getInt(1), standard4k = rs.getInt(2);
          Integer promo2k = (Integer) rs.getObject(3), promo4k = (Integer) rs.getObject(4);
          OffsetDateTime start = rs.getObject(5, OffsetDateTime.class), end = rs.getObject(6, OffsetDateTime.class);
          boolean active = promo2k != null && promo4k != null && start != null && end != null
              && PricingWindow.active(start,end,clock.instant());
          int cost2k=active?promo2k:standard2k, cost4k=active?promo4k:standard4k;
          return new Pricing(active ? promo2k : standard2k, active ? promo4k : standard4k,
              standard2k, standard4k, active, start, end,rs.getLong(7)+":"+cost2k+":"+cost4k);
        });
  }

  public record Pricing(int points2k, int points4k, int standard2k, int standard4k,
                        boolean promotionActive, OffsetDateTime promotionStartsAt,
                        OffsetDateTime promotionEndsAt,String version) {
    public Pricing(int points2k,int points4k,int standard2k,int standard4k,boolean promotionActive,
        OffsetDateTime promotionStartsAt,OffsetDateTime promotionEndsAt) {
      this(points2k,points4k,standard2k,standard4k,promotionActive,promotionStartsAt,promotionEndsAt,"0:"+points2k+":"+points4k);
    }
    public int pointsFor(String resolution) { return "4K".equals(resolution) ? points4k : points2k; }
    public Map<String,Integer> pointsByResolution() { return Map.of("2K", points2k, "4K", points4k); }
  }
}
