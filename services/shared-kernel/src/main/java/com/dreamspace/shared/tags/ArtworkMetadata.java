package com.dreamspace.shared.tags;

/** Shared read model. The unique asset and task keys keep pagination one row per work. */
public final class ArtworkMetadata {
  private ArtworkMetadata() {}

  // Aliases: i is the publication snapshot, t the task, and j its optional successful analysis.
  public static final String OWNER_JOIN =
      " left join generation_tag_analyses j on j.task_id=t.id and j.status='succeeded' ";
  public static final String PUBLIC_JOIN =
      OWNER_JOIN + " and not t.is_private and i.public_prompt=t.prompt ";

  // Only the displayed title is searchable. Never write inferred text into a publication snapshot.
  // A database with the C locale does not classify ideographic or nonbreaking spaces as whitespace.
  public static final String TITLE =
      "case when i.title ~ '[^[:space:]\u3000\u00a0]' then i.title else coalesce(j.title,'') end";
  public static final String TITLE_COLUMN = TITLE + " as title,";
}
