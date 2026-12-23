package com.dreamspace.user.weather;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.GZIPInputStream;
import org.springframework.stereotype.Component;

/** No client headers, search text or device coordinates cross this boundary. */
@Component
class LocationForecast {
  private static final String IDENTIFIER = "DreamSpace/1.0 (https://github.com/youkinchao-arch/dreamSpace)";
  private static final String COMPACT = "https://api.met.no/weatherapi/locationforecast/2.0/compact";
  private static final int MAX_BYTES = 512_000;
  private final ObjectMapper mapper;

  LocationForecast(ObjectMapper mapper) { this.mapper = mapper; }

  private static class Client {
    static final HttpClient INSTANCE = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
        .followRedirects(HttpClient.Redirect.NORMAL).build();
  }

  record Hour(long start, double temperature, String symbol) {}
  record Snapshot(long updated, long expires, String modified, List<Hour> hours) {
    Weather current(long now) {
      for (Hour hour : hours) {
        if (hour.start <= now && now < hour.start + 3600) {
          return new Weather(hour.temperature, hour.symbol, Instant.ofEpochSecond(hour.start),
              Instant.ofEpochSecond(updated), now >= expires);
        }
      }
      return null;
    }
  }
  record Weather(double temperature, String symbol, Instant forecastAt, Instant updatedAt, boolean stale) {}

  static HttpRequest request(CityIndex.City city, Snapshot previous) {
    String query = String.format(Locale.ROOT, "?lat=%.2f&lon=%.2f",
        city.latitudeE2() / 100.0, city.longitudeE2() / 100.0);
    var builder = HttpRequest.newBuilder(URI.create(COMPACT + query)).timeout(Duration.ofSeconds(5))
        .header("User-Agent", IDENTIFIER).header("Accept", "application/json").header("Accept-Encoding", "gzip");
    if (previous != null && !previous.modified.isBlank()) {
      builder.header("If-Modified-Since", previous.modified);
    }
    return builder.GET().build();
  }

  Snapshot load(CityIndex.City city, Snapshot previous, long now) throws IOException, InterruptedException {
    var body = new ByteArrayOutputStream();
    var call = Client.INSTANCE.sendAsync(request(city, previous), HttpResponse.BodyHandlers.ofByteArrayConsumer(
        chunk -> chunk.ifPresent(bytes -> {
          if (bytes.length > MAX_BYTES - body.size()) {
            throw new UncheckedIOException(new IOException("Forecast too large"));
          }
          body.writeBytes(bytes);
        })));
    // Bound the whole download, including a slow body after successful response headers.
    try {
      var response = call.get(5, TimeUnit.SECONDS);
      return parse(response.statusCode(), response.headers(), body.toByteArray(), previous, now);
    } catch (ExecutionException | TimeoutException failure) {
      throw new IOException("Weather unavailable", failure);
    } finally {
      if (!call.isDone()) call.cancel(true);
    }
  }

  static class Throttled extends IOException {}

  Snapshot parse(int status, HttpHeaders headers, byte[] body, Snapshot previous, long now) throws IOException {
    if (status == 403 || status == 429) throw new Throttled();
    long expires = headers.firstValue("Expires").map(value -> {
      try { return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond(); }
      catch (DateTimeParseException ignored) { return 0L; }
    }).orElse(0L);
    if (expires <= now) expires = now + 300;
    if (status == 304 && previous != null && previous.current(now) != null) {
      return new Snapshot(previous.updated, expires, previous.modified, previous.hours);
    }
    if (status != 200 || body.length > MAX_BYTES) throw new IOException("Weather unavailable");
    if ("gzip".equalsIgnoreCase(headers.firstValue("Content-Encoding").orElse(""))) {
      try (var gzip = new GZIPInputStream(new ByteArrayInputStream(body))) {
        body = gzip.readNBytes(MAX_BYTES + 1);
        if (body.length > MAX_BYTES) throw new IOException("Forecast too large");
      }
    }
    var properties = mapper.readTree(body).required("properties");
    long updated = Instant.parse(properties.at("/meta/updated_at").asText()).getEpochSecond();
    if (updated > now + 300 || updated < now - 86400) throw new IOException("Invalid forecast date");
    List<Hour> hours = new ArrayList<>();
    for (var item : properties.required("timeseries")) {
      long start = Instant.parse(item.path("time").asText()).getEpochSecond();
      if (start <= now - 3600 || start > now + 24 * 3600) continue;
      var temperature = item.at("/data/instant/details/air_temperature");
      String symbol = item.at("/data/next_1_hours/summary/symbol_code").asText();
      if (!temperature.isNumber() || !(temperature.doubleValue() >= -100 && temperature.doubleValue() <= 70)
          || !symbol.matches("[a-z]{2,50}(_(day|night|polartwilight))?")) continue;
      hours.add(new Hour(start, temperature.doubleValue(), symbol));
    }
    Snapshot result = new Snapshot(updated, expires, headers.firstValue("Last-Modified").orElse(""), hours);
    if (result.current(now) == null) throw new IOException("Missing current hour");
    return result;
  }
}
