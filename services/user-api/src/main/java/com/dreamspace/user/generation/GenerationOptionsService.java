package com.dreamspace.user.generation;

import com.dreamspace.shared.images.GptImage2Parameters;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class GenerationOptionsService {
  private final ImagePricingService pricing;
  private final JdbcTemplate jdbc;
  public GenerationOptionsService() { this.pricing = null; this.jdbc = null; }
  public GenerationOptionsService(ImagePricingService pricing) { this.pricing = pricing; this.jdbc = null; }
  @Autowired public GenerationOptionsService(ImagePricingService pricing, JdbcTemplate jdbc) { this.pricing = pricing; this.jdbc = jdbc; }

  public GenerationOptions getAvailableOptions() {
    var current = pricing == null ? new ImagePricingService.Pricing(1, 1, 1, 1, false, null, null) : pricing.current();
    RouteStatus route = routeStatus();
    return new GenerationOptions(
        GptImage2Parameters.ASPECT_RATIOS,
        GptImage2Parameters.RESOLUTIONS,
        GptImage2Parameters.IMAGE_COUNTS,
        current.points2k(),
        current.pointsByResolution(),
        current.version(),
        8,
        GptImage2Parameters.QUALITIES,
        GptImage2Parameters.OUTPUT_FORMATS,
        GptImage2Parameters.BACKGROUNDS,
        GptImage2Parameters.MAX_REFERENCE_BYTES,
        GptImage2Parameters.MAX_REFERENCE_PIXELS,
        GptImage2Parameters.OUTPUT_FORMATS.stream().filter(v -> !v.equals("png")).toList(),
        route.generationAvailable(),
        route.referenceImageAvailable());
  }

  public RouteStatus routeStatus() {
    if (jdbc == null) return new RouteStatus(false, false);
    List<Map<String, Object>> route = jdbc.queryForList("""
        select e.role,e.protocol,m.provider_model_id,
               (c.status='active' and c.encrypted_secret is not null and c.encrypted_secret<>'') configured,
               coalesce((m.capabilities->>'referenceImage')::boolean,false) reference_image
        from model_endpoints e
        join models m on m.id=e.model_id
        join model_providers p on p.id=m.provider_id
        left join provider_credentials c on c.id=e.credential_id and c.provider_id=p.id
        where e.enabled=true and p.status='active' and m.status='active'
          and e.role in ('primary','backup')
        order by case when e.role='primary' then 0 else 1 end,e.id
        """);
    if (route.isEmpty()) return new RouteStatus(false, false);
    boolean hasPrimary = route.stream().anyMatch(row -> "primary".equals(row.get("role")));
    boolean compatible = hasPrimary && route.stream().allMatch(row ->
        "openai_images".equalsIgnoreCase(String.valueOf(row.get("protocol")))
            && "gpt-image-2".equals(String.valueOf(row.get("provider_model_id")))
            && Boolean.TRUE.equals(row.get("configured")));
    boolean reference = compatible && route.stream().allMatch(row -> Boolean.TRUE.equals(row.get("reference_image")));
    return new RouteStatus(compatible, reference);
  }

  public void requireRoute(boolean referenceRequired) {
    RouteStatus route = routeStatus();
    if (!route.generationAvailable()) throw new ModelUnavailableException();
    if (referenceRequired && !route.referenceImageAvailable()) throw new ReferenceImageUnavailableException();
  }

  public record RouteStatus(boolean generationAvailable, boolean referenceImageAvailable) {}
  public record GenerationOptions(
      List<String> aspectRatios,
      List<String> resolutions,
      List<Integer> imageCounts,
      int pointsPerImage,
      Map<String,Integer> pointsByResolution,
      String pricingVersion,
      int maxImagesPerTask,
      List<String> qualities,
      List<String> outputFormats,
      List<String> backgrounds,
      int maxReferenceBytes,
      long maxReferencePixels,
      List<String> compressionFormats,
      boolean generationAvailable,
      boolean referenceImageAvailable) {}
  public static class ModelUnavailableException extends RuntimeException {}
  public static class ReferenceImageUnavailableException extends RuntimeException {}
}
