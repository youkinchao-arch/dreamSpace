package com.dreamspace.user.weather;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LocationForecastTest {
  private final LocationForecast client = new LocationForecast(new ObjectMapper());
  private final long now = Instant.parse("2026-01-01T03:55:00Z").getEpochSecond();
  private static final String MODIFIED = "Thu, 1 Jan 2026 02:00:00 GMT";
  private final HttpHeaders headers = HttpHeaders.of(Map.of("Expires", List.of("Thu, 1 Jan 2026 04:30:00 GMT"),
      "Last-Modified", List.of(MODIFIED)), (name, value) -> true);
  private static final String DATA = """
      {"properties":{"meta":{"updated_at":"2026-01-01T02:00:00Z"},"timeseries":[
      {"time":"2026-01-01T03:00:00Z","data":{"instant":{"details":{"air_temperature":-3.5}},
      "next_1_hours":{"summary":{"symbol_code":"clearsky_night"}}}},
      {"time":"2026-01-01T04:00:00Z","data":{"instant":{"details":{"air_temperature":0}},
      "next_1_hours":{"summary":{"symbol_code":"partlycloudy_day"}}}}]}}
      """;

  @Test void onlyKnownIdsReachTheWeatherService() {
    var service = mock(WeatherService.class);
    var controller = new WeatherController(service);
    for (String id : List.of("-1", "39.9", "0", "000001", "999999999", "1000000000", "上海", "a123")) {
      assertEquals(404, controller.current(id).join().getStatusCode().value());
    }
    verifyNoInteractions(service);
    var city = CityIndex.find(1816670);
    assertNotNull(city);
    assertEquals(3991, city.latitudeE2());
    when(service.current(city)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(null));
    var unavailable = controller.current("1816670").join();
    assertEquals(503, unavailable.getStatusCode().value());
    assertEquals("60", unavailable.getHeaders().getFirst("Retry-After"));
    assertNull(unavailable.getBody());
  }

  @Test void switchesAtHourBoundaryAndRevalidatesOnlyWithSourceMetadata() throws Exception {
    var first = client.parse(200, headers, DATA.getBytes(StandardCharsets.UTF_8), null, now);
    assertEquals("clearsky_night", first.current(now).symbol());
    assertEquals(-3.5, first.current(now).temperature());
    assertEquals(0, first.current(now + 300).temperature());
    assertFalse(first.current(now + 300).stale());
    assertTrue(first.current(now + 2100).stale());
    assertNull(first.current(now + 3900));
    var request = LocationForecast.request(CityIndex.find(1816670), first);
    assertEquals("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=39.91&lon=116.40",
        request.uri().toString());
    assertEquals(MODIFIED, request.headers().firstValue("If-Modified-Since").orElseThrow());
    assertTrue(request.headers().firstValue("User-Agent").orElseThrow().contains("github.com/youkinchao-arch/dreamSpace"));
    assertEquals("gzip", request.headers().firstValue("Accept-Encoding").orElseThrow());
    assertEquals(4, request.headers().map().size());
    var refreshed = client.parse(304, headers, new byte[0], first, now + 2200);
    assertEquals(first.updated(), refreshed.updated());
    assertFalse(refreshed.current(now + 2200).stale());
    assertEquals("partlycloudy_day", refreshed.current(now + 2200).symbol());
  }

  @Test void acceptsCompressedDataWithABoundOnInflatedSize() throws Exception {
    var headers = HttpHeaders.of(Map.of("Content-Encoding", List.of("gzip")), (key, value) -> true);
    assertEquals(-3.5, client.parse(200, headers, compressed(DATA), null, now).current(now).temperature());
    var large = compressed(DATA + " ".repeat(512_000));
    assertThrows(IOException.class, () -> client.parse(200, headers, large, null, now));
  }

  private byte[] compressed(String text) throws IOException {
    var bytes = new java.io.ByteArrayOutputStream();
    try (var stream = new java.util.zip.GZIPOutputStream(bytes)) {
      stream.write(text.getBytes(StandardCharsets.UTF_8));
    }
    return bytes.toByteArray();
  }

  @Test void rejectsBrokenReportsInsteadOfInventingZeroOrSunshine() {
    for (String data : List.of(DATA.replace("-3.5", "null"), DATA.replace("clearsky_night", "<script>"),
        DATA.replace("-3.5", "1000"), DATA.replace("03:00", "02:00"), DATA.replace("2026", "2024"))) {
      assertThrows(IOException.class, () -> client.parse(200, headers, data.getBytes(StandardCharsets.UTF_8), null, now));
    }
    for (int code : List.of(304, 429, 500)) {
      assertThrows(IOException.class, () -> client.parse(code, headers, new byte[0], null, now));
    }
  }
}
