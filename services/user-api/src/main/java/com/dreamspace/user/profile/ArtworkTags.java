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
  public static final String COLUMNS = SYSTEM + " array_to_json(j.tags)::text as ai_tags_json ";

  public static List<Map<String,Object>> manual(String raw) {
    try { return raw == null ? List.of() : JSON.readValue(raw, MANUAL); }
    catch (IOException unavailable) { return List.of(); }
  }
  public static List<String> analyzed(String raw) {
    try { return raw == null ? List.of() : JSON.readValue(raw, AI); }
    catch (IOException unavailable) { return List.of(); }
  }
}
