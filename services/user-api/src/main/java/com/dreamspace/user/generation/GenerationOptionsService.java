package com.dreamspace.user.generation;

import com.dreamspace.shared.images.GptImage2Parameters;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.stereotype.Service;

@Service
public class GenerationOptionsService {
  private final ImagePricingService pricing;
  private final ImageQuoteService quotes;
  public GenerationOptionsService() { this.pricing = null; this.quotes = null; }
  public GenerationOptionsService(ImagePricingService pricing) { this.pricing = pricing; this.quotes = null; }
  @Autowired public GenerationOptionsService(ImagePricingService pricing, ImageQuoteService quotes) { this.pricing = pricing; this.quotes = quotes; }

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
    var legacy=quotes==null?null:quotes.legacy(false);
    return new RouteStatus(legacy!=null,legacy!=null && legacy.reference());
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
