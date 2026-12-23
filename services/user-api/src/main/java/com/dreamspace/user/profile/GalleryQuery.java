package com.dreamspace.user.profile;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Filters are shared by the count and the page. Only the page uses a cursor. */
public record GalleryQuery(String cursor, int limit, Instant from, Instant to) {
  public GalleryQuery {
    if (limit < 1 || limit > 48) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每页数量须为 1–48");
    if (from != null && to != null && !from.isBefore(to)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "结束时间须晚于开始时间");
    }
  }

  // Column expressions come from the two gallery services, never from request parameters.
  public String dateFilter(String column, List<Object> args) {
    String sql = "";
    if (from != null) { sql += " and " + column + ">=?"; args.add(Timestamp.from(from)); }
    if (to != null) { sql += " and " + column + "<?"; args.add(Timestamp.from(to)); }
    return sql;
  }

  public String page(String timeColumn, String idColumn, List<Object> args) {
    String after = "";
    if (cursor != null && !cursor.isBlank()) {
      try {
        if (cursor.length() > 180) throw new IllegalArgumentException();
        String[] pair = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(",", -1);
        if (pair.length != 2) throw new IllegalArgumentException();
        args.add(Timestamp.from(Instant.parse(pair[0])));
        args.add(UUID.fromString(pair[1]));
        after = " and (" + timeColumn + "," + idColumn + ")<(?,?)";
      } catch (RuntimeException invalid) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "列表分页标记无效");
      }
    }
    args.add(limit + 1);
    return after + " order by " + timeColumn + " desc," + idColumn + " desc limit ?";
  }

  public static String cursorFor(Instant sortTime, UUID id) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(
        (sortTime + "," + id).getBytes(StandardCharsets.UTF_8));
  }
}
