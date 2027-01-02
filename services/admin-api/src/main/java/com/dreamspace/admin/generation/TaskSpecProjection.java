package com.dreamspace.admin.generation;

/** Additional columns for task rows outside the generation workspace. No prompts or image keys. */
public final class TaskSpecProjection {
  private TaskSpecProjection() {}

  public static String columns(Boolean generationRead) {
    return Boolean.TRUE.equals(generationRead)
        ? "gt.aspect_ratio,gt.resolution,gt.image_parameters->>'quality' as quality,"
          + "gt.image_parameters->>'outputFormat' as output_format," + accepted("gt")
        : "";
  }

  /** A fixed projection of the acceptance record; price terms contain no route or material IDs. */
  static String accepted(String alias) {
    return """
        %1$s.media_type,%1$s.clip_count,%1$s.duration_seconds,%1$s.video_model_name,
        %1$s.video_publication_id,%1$s.video_publication_version,
        case when %1$s.video_parameters->'materials' is not null then 'materials' else %1$s.video_parameters->>'mode' end video_mode,%1$s.video_parameters->>'unit' video_unit,
        (%1$s.video_parameters->>'points')::int video_unit_points,
        (%1$s.video_parameters->>'promotion')::boolean video_promotion,
        %1$s.image_model_name,%1$s.image_publication_id,%1$s.image_publication_version,
        coalesce(%1$s.reference_count,case when %1$s.reference_object_key is null then 0 else 1 end) as reference_count,
        %1$s.image_parameters->>'size' requested_size,
        %1$s.image_pricing_snapshot->>'mode' image_mode,
        %1$s.image_pricing_snapshot->>'source' image_price_source,
        %1$s.image_pricing_snapshot->>'revision' image_price_revision,
        %1$s.image_pricing_snapshot->>'spec' image_price_spec,
        (%1$s.image_pricing_snapshot->>'points')::int image_unit_points,
        (%1$s.image_pricing_snapshot->>'promotion')::boolean image_promotion,
        """.formatted(alias);
  }
}
