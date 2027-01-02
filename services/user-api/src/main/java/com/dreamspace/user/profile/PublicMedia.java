package com.dreamspace.user.profile;

/** The video routes are scoped to a publication: making a work private invalidates both URLs. */
public final class PublicMedia {
  private PublicMedia() {}
  public static final String COLUMNS = """
      a.media_type,t.duration_seconds,case when t.video_parameters->'materials' is not null then 'materials' else t.video_parameters->>'mode' end as video_mode,
      case when a.media_type='video' then '/api/user/inspirations/' || i.id || '/cover'
           else '/api/user/inspirations/' || i.asset_id || '/image' end as image_url,
      case when a.media_type='video' then '/api/user/inspirations/' || i.id || '/video' end as video_url,
      """;
}
