package com.dreamspace.user.weather;

import com.dreamspace.user.weather.LocationForecast.Weather;
import java.util.concurrent.CompletableFuture;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WeatherController {
  private final WeatherService service;

  WeatherController(WeatherService service) { this.service = service; }

  @GetMapping("/api/user/weather/{cityId}")
  CompletableFuture<ResponseEntity<Weather>> current(@PathVariable String cityId) {
    var city = cityId.matches("[1-9][0-9]{0,8}") ? CityIndex.find(Integer.parseInt(cityId)) : null;
    if (city == null) return CompletableFuture.completedFuture(ResponseEntity.notFound().build());
    return service.current(city).handle((report, error) -> report == null
        ? ResponseEntity.status(503).header(HttpHeaders.RETRY_AFTER, "60").build()
        : ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(report));
  }
}
