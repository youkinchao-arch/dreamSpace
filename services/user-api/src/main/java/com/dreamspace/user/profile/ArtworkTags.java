package com.dreamspace.user.profile;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Shared projections for artwork metadata. Only manual tags have system IDs. */
public final class ArtworkTags {
  private ArtworkTags() {}
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final TypeReference<List<Map<String,Object>>> MANUAL = new TypeReference<>() {};
  private static final TypeReference<List<String>> AI = new TypeReference<>() {};

  private static final String SYSTEM = """
      coalesce((select jsonb_agg(jsonb_build_object('id',tag.id,'slug',tag.slug,'name',tag.name)
                order by tt.position,tag.name)
        from generation_task_tags tt join inspiration_tags tag on tag.id=tt.tag_id and tag.status='active'
        where tt.task_id=t.id),'[]'::jsonb)::text as tags_json,
      """;
  private static final String ANALYZED = "j.task_id=t.id and j.status='succeeded'";
  // Match exactly the same analysis in public details, text search and suggestions.
  static final String PUBLIC_ANALYSIS = ANALYZED + " and not t.is_private and i.public_prompt=t.prompt";
  public static final String OWNER_COLUMNS = columns(ANALYZED);
  public static final String PUBLIC_COLUMNS = columns(PUBLIC_ANALYSIS);

  private static String columns(String analysis) {
    return SYSTEM + " (select array_to_json(j.tags)::text from generation_tag_analyses j where "
        + analysis + ") as ai_tags_json ";
  }

  public static List<Map<String,Object>> manual(String raw) {
    try { return raw == null ? List.of() : JSON.readValue(raw, MANUAL); }
    catch (IOException unavailable) { return List.of(); }
  }
  public static List<String> analyzed(String raw) {
    try { return raw == null ? List.of() : JSON.readValue(raw, AI); }
    catch (IOException unavailable) { return List.of(); }
  }
}
