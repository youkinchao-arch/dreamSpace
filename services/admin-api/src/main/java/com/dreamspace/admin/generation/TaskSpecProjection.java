package com.dreamspace.admin.generation;

/** Additional columns for task rows outside the generation workspace. No prompts or image keys. */
public final class TaskSpecProjection {
  private TaskSpecProjection() {}

  public static String columns(Boolean generationRead) {
    return Boolean.TRUE.equals(generationRead)
        ? "gt.aspect_ratio,gt.resolution,gt.image_parameters->>'quality' as quality,"
          + "gt.image_parameters->>'outputFormat' as output_format,"
        : "";
  }
}
