package com.dreamspace.shared.images;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Typed capabilities and price specifications shared by the preview and image runtime. Configuration never contains credentials or prices. */
public final class ModelDraft {
  private ModelDraft() {}

  public record Binding(String template, String provider, Map<String,String> models, List<Choice> choices, String adapter) {}
  public record Preset(String code, int version, String media, String sourceName, Definition definition, int configured,
                       Binding binding, int revision, boolean archived, int onSale) {
    @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public ImageAdapter capability() { return binding==null?ImageAdapter.preset(code,version):ImageAdapter.bound(binding.template(),binding.models().get("image")); }
    @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public com.dreamspace.shared.video.VideoProfile videoCapability() {
      if (binding==null) return com.dreamspace.shared.video.VideoProfile.preset(code,version);
      var template=com.dreamspace.shared.video.VideoProfile.preset(binding.template(),1);
      return template==null?null:template.bound(binding.models(),definition);
    }
    public boolean video() { return media.equals("video"); }
  }
  public record Definition(String displayName, String protocol, String protocolLabel, String candidate, String state,
                    String note, Map<String,List<String>> fields, List<Mode> modes, List<String> dimensions) {}
  public record Mode(String id, String label, String note, Map<String,List<String>> fields,
              Map<String,Limit> inputs, Integer total) {}
  public record Limit(int min, Integer max, Integer seconds) {}

  // The first selected mode and first item in each ordered list are the defaults.
  public record Config(String name, String englishName, String description, String englishDescription,
                int sortOrder, boolean preferred, String provider, String protocol, String modelId,
                Node primary, Node backup, Map<String,List<String>> fields, List<Choice> modes) {}
  public record Node(String url, int timeoutMs, int maxRetries) {}
  public record Choice(String id, Map<String,List<String>> fields, Map<String,Input> inputs, Integer total, Integer totalMb) {}
  public record Input(int min, Integer max, Integer seconds, List<String> formats, Integer fileMb) {}

  public record Price(String spec, String unit, int points, Integer promo) {}
  public record Pricing(List<String> dimensions, List<Price> rows, OffsetDateTime promoStart, OffsetDateTime promoEnd) {}
  public record Selection(String mode, Map<String,String> values, Map<String,Integer> inputs) {}
  public record Quote(String spec, String unit, int points, boolean promotional, int seconds, int count,
               int single, long total) {}

  public record Save(UUID requestId, String presetCode, int presetVersion, int expectedVersion, Config config,
              Pricing pricing, String primaryKey, String backupKey) {
    @Override public String toString() { return "Model draft request " + requestId; }
  }
  public record Preview(UUID id, String presetCode, int presetVersion, int expectedVersion, Config config,
                 Pricing pricing, boolean newPrimary, boolean newBackup, Selection selection) {}
  public record Keys(boolean primary, boolean backup) {}
  public record Assessment(List<String> missing, Integer missingPrices, Integer priceCount, List<String> changes,
                    Quote quote, String selectedSpec, List<String> missingInputs) {}
  public record Document(UUID id, int version, Preset preset, Config config, Keys keys, Pricing pricing) {}
  public record Saved(UUID id, int version) {}
  public record Summary(UUID id, int version, String presetCode, int presetVersion, String name, String modelId,
                 List<String> modes, List<String> modeLabels, Keys keys, boolean backup, List<String> missing, Integer missingPrices,
                 Integer priceCount, Integer startingPoints, String startingUnit, OffsetDateTime updatedAt, Boolean priceConfirmed,
                        List<String> adjustments, boolean publishable) {}
  public record Change(UUID id, int version, String presetCode, String name, String actor, OffsetDateTime createdAt,
                List<String> changes) {}
  public record Page<T>(List<T> items, int total) {}
}
